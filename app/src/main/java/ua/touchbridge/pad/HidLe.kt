package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Prefs
import ua.touchbridge.store.Pro
import java.util.IdentityHashMap

/**
 * Телефон — Bluetooth LE-мышь и клавиатура (HID over GATT, 1.3), основной способ режима «Компьютер».
 *
 * Как подключается: телефон объявляет себя устройством со службой HID под именем «Too-Touch». На компьютере
 * «Добавить устройство → Bluetooth» показывает его в списке; компьютер подключается, просит сопряжение
 * (подтвердить на обоих экранах), читает описание отчётов и подписывается на них — с этого момента это мышь.
 * Дальше Windows, macOS и Android TV сами переподключают сопряжённую BLE-мышь, как только она снова
 * объявляется, — то есть как только на телефоне открыт экран компьютера. Нажимать ничего не нужно.
 *
 * Службы ([Gatt]) — одни на процесс: открываются при первом открытии экрана и живут, пока жив процесс и
 * включён Bluetooth. Так номера характеристик у компьютера не «съезжают» между открытиями экрана (Windows и
 * macOS их запоминают). Экран закрыли — объявление выключается, связь с компьютером отпускается.
 *
 * Защита: описание отчётов и сами отчёты читаются только по зашифрованному каналу, поэтому компьютер обязан
 * сначала сопрячься (так же ведёт себя любая BLE-мышь).
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
class HidLe(ctx: Context, private val prefs: Prefs, private val out: Handler, private val ev: HidPort.Events) : HidPort {
    private val app: Context = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val q = LeQueue()
    /** «Ваши компьютеры» (1.7): кого ждать, кто бесплатный, кого показать «рядом». */
    private val hosts = HostsStore.get(app)

    @Volatile override var host: BluetoothDevice? = null
        private set
    override val registered: Boolean get() = !stopped && Gatt.ready
    override val intervalMs: Float get() = if (host != null) Gatt.linkMs else 0f
    override val fastAsked: Boolean get() = host != null && fastAsks > 0
    /** Сколько раз просили у компьютера быструю связь (главный поток). */
    @Volatile private var fastAsks = 0
    // диагностика для экрана: когда ушёл последний отчёт, среднее время ответа Android и число повторов
    @Volatile private var sentAt = 0L
    @Volatile private var ackAvg = -1f
    @Volatile private var retryCount = 0
    override val ackMs: Int get() = if (host != null && ackAvg >= 0f) Math.round(ackAvg) else -1
    override val retries: Int get() = retryCount
    @Volatile override var visible = false
        private set
    @Volatile override var connecting: BluetoothDevice? = null
        private set
    /** Компьютер, выбранный человеком в списке (1.7); null — любой знакомый (бесплатно — свой). */
    @Volatile override var target: String? = null
        private set
    /**
     * Знакомые компьютеры на связи, мышью которых телефон сейчас не является (1.7): ждём другой, выбранный, или
     * бесплатно это не «свой» компьютер. Связь держим, чтобы отпустить её, когда подключится нужный.
     */
    private val standby = java.util.concurrent.ConcurrentHashMap<String, BluetoothDevice>()
    /** Сопрягаются прямо сейчас, пока экран открыт (человек добавляет компьютер), — принимаем всегда. */
    private val fresh: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    /** Компьютер, чьё подключение показываем по этапам (адрес заглавными). */
    @Volatile private var candidate: String? = null
    @Volatile private var stopped = true
    @Volatile private var advertising = false
    @Volatile private var withName = true
    private var nameWait = 0
    private var advRetries = 0
    private var openRetried = false
    /** Повтор уже стоит в очереди потока отправки; «всё отпущено» уже отправлено (поток отправки). */
    private var retryPosted = false
    private var releasing = false

    // ------------------------------------------------------------------ запуск и остановка (главный поток)

    override fun start() {
        stopped = false
        nameWait = 0
        advRetries = 0
        withName = true
        out.post { retryPosted = false; releasing = false; q.clear() }
        val a = Bt.adapter(app) ?: run { ev.error("Bluetooth"); return }
        if (!a.isEnabled) { ev.error(OFF); return }
        if (a.bluetoothLeAdvertiser == null) { ev.error(NO_LE); return }
        Gatt.attach(this, app, prefs)
        if (!Gatt.open(app)) { Gatt.close(); onOpenFailed() }
    }

    override fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopAdvertising()
        val h = host
        host = null
        connecting = null
        candidate = null
        target = null
        val held = standby.values.toList()
        standby.clear()
        fresh.clear()
        out.post { q.clear() }
        val mine = Gatt.detach(this)
        // компьютер сразу видит, что мышь ушла; вернётся сам, когда экран снова откроют (связь отпускает только
        // тот экран, который её держал — не старый, остановленный позже нового)
        if (mine) {
            if (h != null) Gatt.drop(h)
            for (d in held) Gatt.letGo(d)
        }
        // Bluetooth выключается — службы больше не годны
        if (!Bt.isOn(app)) Gatt.close()
    }

    /** Службы не открылись: на части прошивок сразу после включения Bluetooth — ещё раз через секунду. */
    internal fun onOpenFailed() {
        if (stopped) return
        if (!openRetried) { openRetried = true; main.postDelayed({ if (!stopped) start() }, 1_000) } else ev.error("gatt")
    }

    /** Службы готовы. */
    internal fun onReady() = main.post {
        if (stopped) return@post
        openRetried = false
        ev.stage(ConnectFlow.Ev.SERVICES, null)
        ev.state()
        // компьютер мог остаться на связи с прошлого раза: подписанный — сразу мышь, остальные — по правилам
        // списка (1.6.65: сопряжённый без подписки становится мышью через 3 с; 1.7: знакомый — сразу)
        val links = Gatt.links().filter { Gatt.reallyLinked(it) && isBonded(it) }
            .sortedByDescending { Gatt.ccc.enabled(it.address, Hid.ID_MOUSE) }
        for (d in links) { if (host != null) break; consider(d) }
        advertise()
    }

    // ------------------------------------------------------------------ объявление «я мышь» (главный поток)

    private val advCb = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            if (stopped || host != null) { stopAdvertising(); return }
            ua.touchbridge.core.Events.log("hid", "advertising", "with_name" to withName, "swift_pair" to Gatt.ccc.isEmpty(), "name_wait_ms" to nameWait * 200)
            visible = true
            ev.stage(ConnectFlow.Ev.ADVERTISING, null)
            ev.state()
        }

        override fun onStartFailure(errorCode: Int) {
            ua.touchbridge.core.Events.log("hid", "advertising failed", "code" to errorCode, "retry" to advRetries)
            advertising = false
            // Android оставляет неудавшийся запуск «занятым»: без этой остановки повтор вернул бы «уже запущено»,
            // и экран показал бы «компьютер видит телефон», хотя в эфире ничего нет
            try { Bt.adapter(app)?.bluetoothLeAdvertiser?.stopAdvertising(this) } catch (_: Exception) {}
            when (errorCode) {
                // имя не влезло в ответ на запрос (длинное настоящее имя, если сменить его не дали) — без имени:
                // компьютер прочитает его после подключения
                ADVERTISE_FAILED_DATA_TOO_LARGE -> if (withName) { withName = false; advertise() } else ev.error("adv $errorCode")
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> ev.error("adv $errorCode")
                // занято другими объявлениями или сбой стека — обычно проходит: ещё три попытки
                else -> if (advRetries++ < 3) main.postDelayed({ advertise() }, 1_500) else ev.error("adv $errorCode")
            }
        }
    }

    /** Телефон уже был мышью какого-то компьютера по LE — тот переподключается по адресу, имя ему не нужно. */
    private val knownLe: Boolean get() = !Gatt.ccc.isEmpty() || hosts.all().any { it.link == KnownHosts.LE }

    private fun advertise() {
        if (stopped || !Gatt.ready || host != null || advertising) return
        val a = Bt.adapter(app) ?: return
        // имя «Too-Touch» Android ставит не мгновенно: объявление берёт текущее имя, подождём до 2 с.
        // 1.6: знакомый компьютер (кто-то уже подписан) переподключается по адресу, имя ему не нужно — не ждём,
        // объявляемся сразу (было: каждое открытие экрана — до 2 с лишнего ожидания); 1.7 — и по списку компьютеров
        if (withName && a.name != BtNamePlan.NAME && nameWait < 10 && !knownLe) {
            nameWait++
            main.postDelayed({ advertise() }, 200)
            return
        }
        val adv = a.bluetoothLeAdvertiser ?: run { ev.error(NO_LE); return }
        // объявились раньше, чем Android сменил имя (знакомый компьютер), — как только имя станет «Too-Touch»,
        // объявиться заново: новый компьютер должен видеть в списке именно «Too-Touch»
        if (withName && a.name != BtNamePlan.NAME) { renameWait = 0; main.removeCallbacks(renameCheck); main.postDelayed(renameCheck, 300) }
        val settings = AdvertiseSettings.Builder()
            // самый частый интервал, какой даёт Android (100 мс) — компьютер слышит телефон быстрее всего
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            // 1.6: мощнее (было MEDIUM) — компьютер чаще слышит объявление и находит телефон быстрее
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // первое сопряжение (ни один компьютер ещё не подписывался) — с маяком Swift Pair: Windows сам предложит
        // подключить «Too-Touch». Имя — в том же пакете, если помещается (Windows читает его только оттуда),
        // иначе — в ответе на активный поиск (его делает окно «Добавить устройство»).
        val swift = Gatt.ccc.isEmpty()
        val nameInData = withName && HidGatt.nameFitsAdv(a.name ?: "", swift)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(nameInData)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(HidGatt.HID_SERVICE))
            .apply { if (swift) addManufacturerData(HidGatt.MS_COMPANY, HidGatt.SWIFT_PAIR) }
            .build()
        val scan = AdvertiseData.Builder().setIncludeDeviceName(withName && !nameInData).build()
        advertising = true
        try { adv.startAdvertising(settings, data, scan, advCb) } catch (_: Exception) { advertising = false; ev.error("adv") }
    }

    private var renameWait = 0
    private val renameCheck: Runnable = object : Runnable {
        override fun run() {
            if (stopped || host != null || !advertising) return
            val name = try { Bt.adapter(app)?.name } catch (_: Exception) { null }
            // 1.7: компьютер как раз подключается — объявление не трогаем, переобъявимся, когда он закончит или уйдёт
            if (name == BtNamePlan.NAME && candidate == null && connecting == null) { stopAdvertising(); advertise(); return }
            if (++renameWait < 20) main.postDelayed(this, 300)
        }
    }

    private fun stopAdvertising() {
        advertising = false
        visible = false
        try { Bt.adapter(app)?.bluetoothLeAdvertiser?.stopAdvertising(advCb) } catch (_: Exception) {}
    }

    /** Объявление заново (контроллер мог сам остановить его при подключении). */
    private fun readvertise() = main.post {
        if (stopped || host != null) return@post
        stopAdvertising()
        main.postDelayed({ advertise() }, 300)
    }

    // ------------------------------------------------------------------ события от служб (потоки Binder)

    /** Устройство подключилось или отключилось. Android сообщает сюда о каждом LE-подключении телефона. */
    internal fun onLink(d: BluetoothDevice, up: Boolean) {
        ua.touchbridge.core.Events.log("hid", if (up) "link up" else "link down", "device" to Bt.deviceName(d), "addr" to ua.touchbridge.core.EventLog.mac(d.address),
            "bonded" to isBonded(d), "subscribed" to Gatt.ccc.enabled(d.address, Hid.ID_MOUSE), "screen_open" to !stopped)
        if (stopped) return
        val a = d.address.uppercase()
        if (up) {
            if (host?.address == d.address) return               // повтор (наше удержание связи)
            if (isBonded(d)) {
                // Mac / iPad / ТВ впервые сопряглись под временным адресом: подписки перенести на постоянный. Только
                // для свежего подключения на наше объявление и только с адреса последнего компьютера — иначе
                // часы или наушники, уже подключённые к телефону, «забрали» бы подписку компьютера
                if (!Gatt.ccc.enabled(d.address, Hid.ID_MOUSE) && visible && !looksLikeGadget(d)) Gatt.adoptOrphan(d.address, prefs.compLastHost.removePrefix(PREFIX))
                // знакомый компьютер: подписан — сразу мышь (Windows после переподключения подписку заново не пишет);
                // без подписки — сразу (он в списке) или через 2–3 с; бесплатно второй компьютер — «рядом» (HostPolicy)
                consider(d)
            } else {
                // незнакомое устройство взяло связь на наше объявление — скорее всего, компьютер, который сейчас добавляют
                if (visible && !looksLikeGadget(d)) { fresh.add(a); linkStage(d) }
                nudgePairingDialog()
            }
            // «подключается» в заголовке не показываем: так сообщают и о часах, и о наушниках — см. joining
        } else {
            standby.remove(a)
            if (host?.address == d.address) {
                host = null; fastAsks = 0; Gatt.slow(); out.post { q.clear() }
                candidate = null
                ev.stage(ConnectFlow.Ev.HOST_LOST, d)
            } else if (candidate == a) { candidate = null; ev.stage(ConnectFlow.Ev.LINK_DOWN, d) }
            if (connecting?.address == d.address) connecting = null
            if (host == null) readvertise()
        }
        ev.state()
    }

    /** Компьютер подписался на отчёт или отписался. */
    internal fun onSubscribed(d: BluetoothDevice, id: Int, on: Boolean) {
        ua.touchbridge.core.Events.log("hid", "subscribe", "report" to id, "on" to on, "addr" to ua.touchbridge.core.EventLog.mac(d.address))
        if (stopped) return
        joining(d)
        if (on && host == null && !standby.containsKey(d.address.uppercase())) ev.stage(ConnectFlow.Ev.SUBSCRIBED, d)
        // подписался на мышь — значит, сопряжение прошло и он готов принимать курсор
        if (id == Hid.ID_MOUSE && on && host == null) consider(d)
    }

    /** Компьютер читает службу мыши (описание отчётов) — он берёт телефон как мышь. */
    internal fun hidRead(d: BluetoothDevice?) {
        joining(d)
        if (d != null && !stopped && host == null && !standby.containsKey(d.address.uppercase())) ev.stage(ConnectFlow.Ev.HID_READ, d)
    }

    /** onNotificationSent: GATT_SUCCESS или «канал перегружен, но отправлено» — ушло; иначе отчёт снова первым. */
    internal fun onSent(status: Int) {
        val ok = status == BluetoothGatt.GATT_SUCCESS || status == BluetoothGatt.GATT_CONNECTION_CONGESTED
        val dt = (SystemClock.uptimeMillis() - sentAt).coerceIn(0L, 1_000L).toFloat()
        ackAvg = if (ackAvg < 0f) dt else ackAvg * 0.9f + dt * 0.1f
        if (!ok) retryCount++
        out.post {
            if (q.done(ok)) giveUp()
            if (ok) releasing = false
            pump()
        }
    }

    /** Устройство взялось за мышь (сопряжение, чтение службы HID) — показать «подключается». */
    internal fun joining(d: BluetoothDevice?) {
        if (d != null) hidReaders.add(d.address.uppercase())
        if (stopped || d == null || host != null || connecting?.address == d.address || standby.containsKey(d.address.uppercase())) return
        connecting = d
        ev.state()
    }

    /** Этап «компьютер взял связь» — один раз на компьютер. */
    private fun linkStage(d: BluetoothDevice) {
        val a = d.address.uppercase()
        if (candidate == a) return
        candidate = a
        ev.stage(ConnectFlow.Ev.LINK_UP, d)
    }

    /**
     * Сопряжённый компьютер на связи (1.7): стать его мышью сейчас, чуть позже или держать «рядом» — по правилам
     * [HostPolicy.decide] (выбранный в списке; бесплатно — свой компьютер; добавленный прямо сейчас — всегда).
     * Часы, наушники и браслеты мышью не становятся: у них нет подписки на мышь, их нет в списке, и они не похожи
     * на компьютер.
     */
    private fun consider(d: BluetoothDevice) {
        if (stopped || host?.address == d.address) return
        val a = d.address.uppercase()
        val sub = Gatt.ccc.enabled(a, Hid.ID_MOUSE)
        val isFresh = a in fresh
        when (HostPolicy.decide(a, sub, isFresh, hosts, Pro.unlocked, target, HostsStore.bonded(app))) {
            HostPolicy.Act.HOST -> { linkStage(d); becomeHost(d) }
            HostPolicy.Act.ADOPT_NOW -> { linkStage(d); adopt(d, "known") }
            HostPolicy.Act.ADOPT_LATER -> {
                if (looksLikeGadget(d)) return
                if (pcLike(d)) linkStage(d)
                adoptLater(d, if (isFresh) ADOPT_FRESH_MS else ADOPT_MS)
            }
            // «рядом» — только то, что уже было мышью этого телефона (подписка, список); чужой ноутбук, у которого с
            // телефоном своя связь (например, «Связь с телефоном» Windows), не трогаем
            HostPolicy.Act.STANDBY -> if (sub || hosts.get(a) != null || hosts.isHidden(a)) standBy(d)
        }
    }

    /**
     * Компьютер на связи, но его мышью не становимся (ждём выбранный; бесплатно — уже есть свой): связь держим,
     * чтобы отпустить её, когда подключится нужный; в списке он — «рядом». Объявление продолжаем.
     */
    private fun standBy(d: BluetoothDevice) {
        val a = d.address.uppercase()
        if (standby.put(a, d) != null) return
        ua.touchbridge.core.Events.log("hid", "standby", "device" to Bt.deviceName(d), "addr" to ua.touchbridge.core.EventLog.mac(a),
            "target" to target?.let { ua.touchbridge.core.EventLog.mac(it) }, "pro" to Pro.unlocked, "listed" to (hosts.get(a) != null))
        Gatt.hold(d)
        // бесплатно второй компьютер — в список (с отметкой Pro): человек видит, что он рядом
        if (hosts.note(a, Bt.deviceName(d), KnownHosts.LE)) HostsStore.save()
        if (host == null) readvertise()
        ev.state()
    }

    private fun becomeHost(d: BluetoothDevice) {
        if (stopped || host?.address == d.address) return
        val a = d.address.uppercase()
        host = d
        connecting = null
        candidate = a
        target = null
        standby.remove(a)
        prefs.compLastHost = PREFIX + d.address
        HostsStore.used(app, d.address, Bt.deviceName(d), KnownHosts.LE)
        out.post { q.clear(); releasing = false }
        ackAvg = -1f; retryCount = 0
        // держим связь и сами: тогда, закрыв экран, мы действительно её отпустим (открыл её компьютер, и без
        // своего «удержания» Android её не разорвёт)
        Gatt.hold(d)
        // один компьютер за раз: пока он подключён, другим телефон не виден
        main.post { if (host != null) stopAdvertising() }
        ev.stage(ConnectFlow.Ev.HOST, d)
        // и просим частую связь — иначе курсор идёт рывками (см. speedUp); 1.7: через 0,1 с (было 0,3)
        fastAsks = 0
        main.postDelayed({ speedUp(d) }, FAST_FIRST_MS)
        // остальные компьютеры «рядом» отпустить: лишняя связь в эфире может сбивать ровный шаг курсора
        main.postDelayed({ letGoStandby(d) }, LET_GO_MS)
        ev.state()
    }

    /** Подключённый остаётся; ждавшие «рядом» отпускаются (вернутся сами, когда телефон снова будет виден). */
    private fun letGoStandby(h: BluetoothDevice) {
        if (stopped || host?.address != h.address || standby.isEmpty()) return
        val held = standby.values.toList()
        standby.clear()
        ua.touchbridge.core.Events.log("hid", "standby released", "count" to held.size)
        for (d in held) Gatt.letGo(d)
        ev.state()
    }

    override fun pick(addr: String) {
        if (stopped) return
        val a = addr.uppercase()
        val h = host
        if (h != null && h.address.equals(a, ignoreCase = true)) return
        target = a
        ua.touchbridge.core.Events.log("hid", "pick", "addr" to ua.touchbridge.core.EventLog.mac(a), "from" to h?.let { ua.touchbridge.core.EventLog.mac(it.address) },
            "nearby" to standby.containsKey(a))
        if (h != null) {
            // прежний компьютер — «рядом»: связь не рвём, вернуться к нему — одно нажатие
            host = null; fastAsks = 0; Gatt.slow(); out.post { q.clear() }
            standby[h.address.uppercase()] = h
            ev.stage(ConnectFlow.Ev.HOST_LOST, h)
        }
        candidate = null
        connecting = null
        // выбранный уже на связи — сразу его мышь; нет — объявляемся и ждём его
        val d = standby.remove(a) ?: Gatt.links().firstOrNull { it.address.equals(a, ignoreCase = true) && Gatt.reallyLinked(it) }
        if (d != null && isBonded(d)) consider(d) else advertise()
        ev.state()
    }

    override fun nearby(): Map<String, String> = standby.values.associate { it.address.uppercase() to Bt.deviceName(it) }

    /**
     * Частая связь с компьютером. Windows по умолчанию опрашивает новое устройство Bluetooth LE редко (раз в
     * 30–50 мс): отчёты мыши приходят пачками, курсор дёргается. Мышь должна сама попросить интервал покороче.
     * У «сервера» Android такой просьбы нет, она есть у «клиента» — поэтому поверх той же связи открываем
     * клиентское подключение и просим CONNECTION_PRIORITY_HIGH (11,25–15 мс). Windows после сопряжения и чтения
     * служб нередко сам меняет параметры — проверяем ещё несколько раз и просим снова, если связь медленная.
     */
    private fun speedUp(d: BluetoothDevice) {
        if (stopped || host?.address != d.address) return
        val ms = Gatt.linkMs
        if (fastAsks > 0 && ms > 0f && ms <= LinkPace.SLOW_MS) return      // уже быстро
        if (fastAsks >= FAST_TRIES) return
        fastAsks++
        Gatt.fast(d)
        main.postDelayed({ speedUp(d) }, if (fastAsks == 1) 2_500L else 5_000L)
    }

    /** Компьютер сменил интервал связи (поток Binder). */
    internal fun onInterval(ms: Float) {
        ua.touchbridge.core.Events.log("hid", "interval", "ms" to ms, "asks" to fastAsks)
        if (stopped) return
        val h = host ?: return
        ev.stage(ConnectFlow.Ev.INTERVAL, h)
        ev.state()
        // компьютер сам вернул медленную связь (например, после простоя) — попросить снова, но не бесконечно
        if (ms > LinkPace.SLOW_MS && fastAsks < FAST_TRIES + 2) main.postDelayed({
            if (!stopped && host?.address == h.address && Gatt.linkMs > LinkPace.SLOW_MS) { fastAsks++; Gatt.fast(h) }
        }, 1_500)
    }

    /**
     * Чтобы запрос сопряжения появился на телефоне окном, а не уведомлением. Android (AOSP) показывает его
     * окном, только если открыты настройки Bluetooth или телефон недавно искал устройства (60 с). Незнакомое
     * устройство начало подключаться — запускаем поиск на 2 с. На Android 12+ с разрешением «Устройства
     * поблизости»; ниже нужен доступ к местоположению — его не просим, там останется уведомление (подсказка на экране).
     */
    private fun nudgePairingDialog() {
        if (Build.VERSION.SDK_INT < 31) return
        if (app.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val a = Bt.adapter(app) ?: return
        try { if (!a.isDiscovering) a.startDiscovery() } catch (_: Exception) { return }
        main.postDelayed({ try { a.cancelDiscovery() } catch (_: Exception) {} }, 2_000)
    }

    override fun bond(d: BluetoothDevice, state: Int, prev: Int) {
        val a = d.address.uppercase()
        if (state == BluetoothDevice.BOND_BONDING && !stopped && Gatt.isLinked(d)) {
            fresh.add(a)
            joining(d)
            ev.stage(ConnectFlow.Ev.BONDING, d)
            return
        }
        // сопряжение прошло (Windows: «Устройство готово к использованию») — компьютер подпишется на мышь сам;
        // не подписался за 2 с — принимаем его (раньше телефон так и показывал «Компьютер не подключён»)
        // (адрес из сообщения о сопряжении — постоянный; связь могла прийти под временным, поэтому спрашиваем и систему)
        if (state == BluetoothDevice.BOND_BONDED && !stopped && (Gatt.isLinked(d) || Gatt.reallyLinked(d))) {
            fresh.add(a)
            ev.stage(ConnectFlow.Ev.BONDED, d)
            if (host == null) adoptLater(d, ADOPT_FRESH_MS)
            return
        }
        if (state != BluetoothDevice.BOND_NONE) return
        // компьютер забыт — забыть и его подписки (при новом сопряжении он подпишется заново) и убрать из списка
        if (Gatt.ccc.forget(d.address)) Gatt.saveCcc()
        if (hosts.forget(a)) HostsStore.save()
        if (!stopped && prev == BluetoothDevice.BOND_BONDING && connecting?.address == d.address) ev.refused(d)
    }

    private fun isBonded(d: BluetoothDevice) = try { d.bondState == BluetoothDevice.BOND_BONDED } catch (_: Exception) { false }
    private fun isLastHost(d: BluetoothDevice) = prefs.compLastHost.equals(PREFIX + d.address, ignoreCase = true)
    /** Кто читал службу мыши (HID) — значит, это компьютер, который берёт телефон как мышь (адреса заглавными). */
    private val hidReaders: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /**
     * То, что похоже на компьютер: сопряглось прямо сейчас, пока экран открыт; читало службу мыши; компьютер по
     * классу; есть в списке; или последний компьютер. Иначе браслет, подключённый к телефону (у LE-браслетов
     * класс часто пустой), стал бы «компьютером».
     */
    private fun pcLike(d: BluetoothDevice): Boolean {
        val a = d.address.uppercase()
        return a in fresh || hidReaders.contains(a) || Bt.isPc(d) || isLastHost(d) || hosts.get(a) != null
    }

    /**
     * Сопряжённый компьютер на связи, но на мышь не подписался: через [delay] считаем его подписанным на все
     * отчёты и делаем мышью этого компьютера. Подписался сам раньше — onSubscribed уже сделал его хозяином, здесь
     * ничего не происходит. Часы, наушники и телефоны не принимаем.
     */
    private fun adoptLater(d: BluetoothDevice, delay: Long) {
        if (looksLikeGadget(d)) return
        main.postDelayed({
            if (!pcLike(d) || stopped || host != null || !(Gatt.isLinked(d) || Gatt.reallyLinked(d)) || !isBonded(d)) return@postDelayed
            val a = d.address.uppercase()
            // за это время мог подписаться сам — тогда решение уже принято в onSubscribed
            if (Gatt.ccc.enabled(a, Hid.ID_MOUSE)) { consider(d); return@postDelayed }
            if (HostPolicy.decide(a, true, a in fresh, hosts, Pro.unlocked, target, HostsStore.bonded(app)) == HostPolicy.Act.STANDBY) {
                // мышью не станем; «рядом» — только если он и правда брал телефон как мышь (читал службу мыши, в списке)
                if (hidReaders.contains(a) || hosts.get(a) != null || hosts.isHidden(a)) standBy(d)
            } else adopt(d, "after ${delay}ms")
        }, delay)
    }

    /** Подписать компьютер на все отчёты самим (Windows не пишет подписку заново) и стать его мышью. */
    private fun adopt(d: BluetoothDevice, why: String) {
        if (stopped || host != null) return
        val had = Gatt.ccc.enabled(d.address, Hid.ID_MOUSE)
        if (!had && Gatt.ccc.setAll(d.address, HidGatt.reportIds(Hid.DESCRIPTOR) + HidGatt.BATTERY_ID)) Gatt.saveCcc()
        ua.touchbridge.core.Events.log("hid", "auto host", "device" to Bt.deviceName(d), "addr" to ua.touchbridge.core.EventLog.mac(d.address),
            "was_subscribed" to had, "why" to why)
        becomeHost(d)
    }

    /** Часы, телефоны, наушники, медицинские приборы — точно не компьютер. */
    private fun looksLikeGadget(d: BluetoothDevice): Boolean {
        val c = try { d.bluetoothClass?.majorDeviceClass } catch (_: Exception) { null } ?: return false
        return c == android.bluetooth.BluetoothClass.Device.Major.WEARABLE || c == android.bluetooth.BluetoothClass.Device.Major.PHONE ||
            c == android.bluetooth.BluetoothClass.Device.Major.HEALTH || c == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO
    }

    // ------------------------------------------------------------------ отчёты (поток отправки)

    override fun connect(d: BluetoothDevice) {}

    override fun disconnect() { host?.let { Gatt.drop(it) } }

    override fun send(id: Int, data: ByteArray) {
        if (host == null) return
        q.push(id, data)
        pump()
    }

    override fun idle(): Boolean {
        if (host == null) return false
        if (q.idle(SystemClock.uptimeMillis())) return true
        // в очереди что-то есть (в том числе отчёт, возвращённый сторожем) — протолкнуть, иначе курсор встал бы
        // до следующего нажатия
        pump()
        return false
    }

    /** Отдать Android следующее уведомление из очереди, если канал свободен. */
    private fun pump() {
        val now = SystemClock.uptimeMillis()
        if (!q.free(now)) return
        val item = q.poll() ?: return
        val h = host
        val s = Gatt.server
        val c = Gatt.report(item.id)
        if (h == null || s == null) { q.clear(); return }
        // компьютер не подписан на этот отчёт — не шлём (по правилам GATT и чтобы не тратить канал)
        if (c == null || !Gatt.ccc.enabled(h.address, item.id)) { pump(); return }
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) s.notifyCharacteristicChanged(h, c, false, item.data) == BluetoothStatusCodes.SUCCESS
            else synchronized(c) {
                @Suppress("DEPRECATION")
                c.value = item.data
                @Suppress("DEPRECATION")
                s.notifyCharacteristicChanged(h, c, false)
            }
        } catch (_: Exception) { false }
        if (ok) { q.sent(item, now); sentAt = now; return }
        retryCount++
        // Android сразу не принял — повторить чуть позже тот же отчёт (порядок важен: нажатие перед отпусканием)
        if (q.failed()) giveUp() else q.pushFront(item)
        if (!retryPosted) { retryPosted = true; out.postDelayed({ retryPosted = false; pump() }, RETRY_MS) }
    }

    /**
     * Канал долго не принимает отчёты: очередь бросаем, но один раз шлём «всё отпущено» (кнопки, клавиши,
     * мультимедиа) — чтобы на компьютере ничего не осталось зажатым.
     */
    private fun giveUp() {
        ua.touchbridge.core.Events.log("hid", "queue gave up", "retries" to retryCount)
        q.clear()
        if (releasing) return
        releasing = true
        for (id in HidGatt.reportIds(Hid.DESCRIPTOR)) q.push(id, ByteArray(HidGatt.reportLength(id)))
    }

    companion object {
        const val PREFIX = "le:"
        const val OFF = "off"
        const val NO_LE = "le"
        private const val RETRY_MS = 4L
        /** Сколько раз подряд просим быструю связь после подключения. */
        private const val FAST_TRIES = 4
        /** Первая просьба о частой связи — через столько мс после подключения (1.6: 300). */
        private const val FAST_FIRST_MS = 100L
        /** Сколько ждём, что сопряжённый, но незнакомый компьютер подпишется на мышь сам. */
        private const val ADOPT_MS = 3_000L
        /** То же для компьютера, который сопрягается прямо сейчас (1.7; было 3 с): Windows подписывается за ~1 с. */
        private const val ADOPT_FRESH_MS = 2_000L
        /** Через столько мс после подключения отпустить компьютеры, ждавшие «рядом». */
        private const val LET_GO_MS = 1_500L
    }
}

/**
 * Службы BLE-мыши — одни на процесс (см. [HidLe]). События передаются открытому экрану ([sink]); чтения и
 * подписки обслуживаются и без него (компьютер может подключиться в любой момент, пока службы открыты).
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
internal object Gatt {
    private val lock = Any()
    @Volatile var server: BluetoothGattServer? = null
        private set
    @Volatile var ready = false
        private set
    @Volatile private var sink: HidLe? = null
    @Volatile private var app: Context? = null
    @Volatile private var prefs: Prefs? = null
    private val toAdd = ArrayDeque<BluetoothGattService>()
    private val reports = HashMap<Int, BluetoothGattCharacteristic>()
    /** Неизменные значения характеристик и дескрипторов. */
    private val values = IdentityHashMap<Any, ByteArray>()
    /** Дескриптор подписки → номер отчёта (0 — заряд). */
    private val cccOf = IdentityHashMap<BluetoothGattDescriptor, Int>()
    private val linked = LinkedHashMap<String, BluetoothDevice>()
    /** Подписки компьютеров (сохраняются в настройках). */
    @Volatile var ccc = CccStore()
        private set
    private var cccLoaded = false
    private var listening = false

    fun attach(h: HidLe, ctx: Context, p: Prefs) {
        synchronized(lock) {
            app = ctx.applicationContext
            prefs = p
            if (!cccLoaded) { ccc = CccStore(p.leCcc); cccLoaded = true }
            sink = h
        }
    }

    /** true — этот экран и был подключён к службам. */
    fun detach(h: HidLe): Boolean = synchronized(lock) { if (sink === h) { sink = null; true } else false }

    /** Открыть службы, если ещё не открыты; уже готовы — сразу сообщить экрану. false — не открылись. */
    fun open(ctx: Context): Boolean {
        synchronized(lock) {
            if (server != null) {
                if (ready) sink?.onReady()
                return true
            }
            // уже идущие подключения сервер сообщит заново сразу после открытия — списки чистим до этого
            reports.clear(); values.clear(); cccOf.clear(); linked.clear(); toAdd.clear()
            ready = false
            val bm = ctx.getSystemService(BluetoothManager::class.java)
            val s = try { bm?.openGattServer(ctx.applicationContext, cb) } catch (_: Exception) { null } ?: return false
            server = s
            toAdd.addAll(listOf(deviceInfo(), battery(), hidService()))
            listenAdapter(ctx)
        }
        addNext()
        return true
    }

    /** Закрыть службы (Bluetooth выключают — после включения старые уже не работают). */
    fun close() {
        val s: BluetoothGattServer?
        synchronized(lock) {
            s = server
            server = null
            ready = false
            linked.clear(); toAdd.clear()
            if (listening) { try { app?.unregisterReceiver(adapterOff) } catch (_: Exception) {}; listening = false }
        }
        slow()
        try { s?.close() } catch (_: Exception) {}
    }

    /** Bluetooth выключают, пока экран компьютера закрыт, — службы закрыть, иначе после включения они «мёртвые». */
    private val adapterOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val st = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
            if (st == BluetoothAdapter.STATE_TURNING_OFF || st == BluetoothAdapter.STATE_OFF) close()
        }
    }

    private fun listenAdapter(ctx: Context) {
        if (listening) return
        val f = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= 33) ctx.applicationContext.registerReceiver(adapterOff, f, Context.RECEIVER_EXPORTED)
            else ctx.applicationContext.registerReceiver(adapterOff, f)
            listening = true
        } catch (_: Exception) {}
    }

    fun report(id: Int): BluetoothGattCharacteristic? = synchronized(lock) { reports[id] }
    fun links(): List<BluetoothDevice> = synchronized(lock) { linked.values.toList() }
    fun isLinked(d: BluetoothDevice): Boolean = synchronized(lock) { linked.containsKey(d.address) }

    /** Связь есть на самом деле (список [linked] мог устареть, пока экран был закрыт). */
    fun reallyLinked(d: BluetoothDevice): Boolean = try {
        val bm = app?.getSystemService(BluetoothManager::class.java)
        bm == null || bm.getConnectedDevices(BluetoothProfile.GATT_SERVER).any { it.address == d.address }
    } catch (_: Exception) { isLinked(d) }

    /** Связь с компьютером держим и мы (иначе cancelConnection её не разорвёт: открыл её компьютер). */
    fun hold(d: BluetoothDevice) { try { server?.connect(d, false) } catch (_: Exception) {} }
    fun drop(d: BluetoothDevice) {
        slow()
        try { server?.cancelConnection(d) } catch (_: Exception) {}
    }
    /** Отпустить связь с компьютером, который ждал «рядом» (частая связь подключённого остаётся). */
    fun letGo(d: BluetoothDevice) { try { server?.cancelConnection(d) } catch (_: Exception) {} }

    /** Интервал связи с компьютером, мс (0 — неизвестен). Сообщает система, см. onConnectionUpdated. */
    @Volatile var linkMs = 0f
        private set
    /** Клиентское подключение поверх той же связи — только чтобы попросить частую связь (см. HidLe.speedUp). */
    private var client: BluetoothGatt? = null
    private var clientAddr = ""

    /** Попросить у компьютера частую связь (11,25–15 мс). Можно звать повторно. */
    fun fast(d: BluetoothDevice) {
        val ctx = app ?: return
        val g = synchronized(lock) { if (clientAddr == d.address) client else null }
        if (g != null) { askFast(g); return }
        slow()
        // адрес запоминаем сразу: интервал связи может сообщить и сервер, даже если клиент не откроется
        synchronized(lock) { clientAddr = d.address }
        try {
            // связь уже есть — Android просто привязывает к ней клиента; просьба уйдёт из onConnectionStateChange
            val n = d.connectGatt(ctx, false, clientCb, BluetoothDevice.TRANSPORT_LE)
            synchronized(lock) { if (clientAddr == d.address) client = n }
        } catch (_: Exception) {}
    }

    /** Закрыть клиентское подключение (компьютер отключился или экран закрыт). */
    fun slow() {
        val g = synchronized(lock) { val c = client; client = null; clientAddr = ""; c }
        linkMs = 0f
        if (g != null) { try { g.disconnect() } catch (_: Exception) {}; try { g.close() } catch (_: Exception) {} }
    }

    private fun askFast(g: BluetoothGatt) {
        try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (_: Exception) {}
    }

    private fun linkUpdated(units: Int, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS || units <= 0) return
        val ms = units * 1.25f
        if (ms == linkMs) return
        linkMs = ms
        sink?.onInterval(ms)
    }

    private val clientCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) askFast(gatt)
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val mine = synchronized(lock) { if (client === gatt) { client = null; true } else false }
                if (mine) linkMs = 0f
                try { gatt.close() } catch (_: Exception) {}
            }
        }

        /**
         * Фактический интервал связи (в единицах 1,25 мс). Метод есть в Android с 8-й версии, но в SDK скрыт:
         * объявляем с той же подписью — система вызывает его сама (так делает и библиотека Nordic). Если на
         * какой-то версии Android его не вызовут, интервал останется неизвестным, остальное работает.
         */
        @Suppress("unused")
        fun onConnectionUpdated(gatt: BluetoothGatt?, interval: Int, latency: Int, timeout: Int, status: Int) {
            if (gatt != null && synchronized(lock) { client === gatt }) linkUpdated(interval, status)
        }
    }

    fun saveCcc() { prefs?.leCcc = ccc.format() }

    /**
     * Сопряжённый компьютер подключился, а подписок под его адресом нет: если ровно одна запись осталась от
     * адреса, который больше не сопряжён (временный адрес Mac / iPad / ТВ при первом подключении), — это он.
     */
    fun adoptOrphan(addr: String, lastHost: String): Boolean {
        val ctx = app ?: return false
        val bonded = try { Bt.adapter(ctx)?.bondedDevices?.map { it.address.uppercase() }?.toSet() } catch (_: Exception) { null } ?: return false
        val orphans = ccc.addresses().filter { it !in bonded && it != addr.uppercase() }
        if (orphans.size != 1 || !orphans[0].equals(lastHost, ignoreCase = true) || !ccc.enabled(orphans[0], Hid.ID_MOUSE)) return false
        val moved = ccc.move(orphans[0], addr)
        if (moved) saveCcc()
        return moved
    }

    // ------------------------------------------------------------------ состав служб

    /** Службы добавляются по одной: следующую — только после onServiceAdded предыдущей. */
    private fun addNext() {
        val s: BluetoothGattServer
        val next: BluetoothGattService?
        synchronized(lock) {
            s = server ?: return
            next = toAdd.removeFirstOrNull()
            if (next == null) ready = true
        }
        if (next == null) { sink?.onReady(); return }
        val ok = try { s.addService(next) } catch (_: Exception) { false }
        if (!ok) failed()
    }

    private fun failed() {
        close()
        val h = sink ?: return
        Handler(Looper.getMainLooper()).post { h.onOpenFailed() }
    }

    private fun chr(uuid: java.util.UUID, props: Int, perms: Int, value: ByteArray? = null) =
        BluetoothGattCharacteristic(uuid, props, perms).also { if (value != null) values[it] = value }

    private fun cccd(reportId: Int) = BluetoothGattDescriptor(HidGatt.CCCD,
        BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED).also { cccOf[it] = reportId }

    private fun deviceInfo() = BluetoothGattService(HidGatt.DEVICE_INFO, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(chr(HidGatt.MANUFACTURER, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ,
            BtNamePlan.NAME.toByteArray(Charsets.UTF_8)))
        addCharacteristic(chr(HidGatt.PNP_ID, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ, HidGatt.PNP_ID_VALUE))
    }

    private fun battery() = BluetoothGattService(HidGatt.BATTERY, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        val level = chr(HidGatt.BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ)
        level.addDescriptor(cccd(HidGatt.BATTERY_ID))
        addCharacteristic(level)
    }

    private fun hidService() = BluetoothGattService(HidGatt.HID_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(chr(HidGatt.HID_INFO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            HidGatt.HID_INFO_VALUE))
        addCharacteristic(chr(HidGatt.REPORT_MAP, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            Hid.DESCRIPTOR))
        addCharacteristic(chr(HidGatt.CONTROL_POINT, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED))
        for (id in HidGatt.reportIds(Hid.DESCRIPTOR)) {
            val r = chr(HidGatt.REPORT, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, ByteArray(HidGatt.reportLength(id)))
            r.addDescriptor(cccd(id))
            r.addDescriptor(BluetoothGattDescriptor(HidGatt.REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ).also { values[it] = HidGatt.reportRef(id) })
            reports[id] = r
            addCharacteristic(r)
        }
    }

    private fun batteryPercent(): Int = try {
        (app?.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    } catch (_: Exception) { 100 }

    // ------------------------------------------------------------------ события GATT (потоки Binder)

    private val cb = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (status == BluetoothGatt.GATT_SUCCESS) addNext() else failed()
        }

        override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
            device ?: return
            val up = newState == BluetoothProfile.STATE_CONNECTED
            if (!up && newState != BluetoothProfile.STATE_DISCONNECTED) return
            synchronized(lock) { if (up) linked[device.address] = device else linked.remove(device.address) }
            sink?.onLink(device, up)
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice?, requestId: Int, offset: Int, c: BluetoothGattCharacteristic?) {
            if (c?.service?.uuid == HidGatt.HID_SERVICE) sink?.hidRead(device)
            val v: ByteArray = when {
                c == null -> ByteArray(0)
                c.uuid == HidGatt.BATTERY_LEVEL -> byteArrayOf(batteryPercent().toByte())
                else -> synchronized(lock) { values[c] } ?: ByteArray(0)
            }
            respond(device, requestId, offset, v)
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice?, requestId: Int, offset: Int, d: BluetoothGattDescriptor?) {
            val id = synchronized(lock) { d?.let { cccOf[it] } }
            val v = when {
                d == null -> ByteArray(0)
                id != null -> HidGatt.cccValue(device != null && ccc.enabled(device.address, id))
                else -> synchronized(lock) { values[d] } ?: ByteArray(0)
            }
            respond(device, requestId, offset, v)
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice?, requestId: Int, d: BluetoothGattDescriptor?, preparedWrite: Boolean,
                                              responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            val id = synchronized(lock) { d?.let { cccOf[it] } }
            if (device == null || id == null) {
                if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null)
                return
            }
            val on = HidGatt.notifyOn(value)
            if (ccc.set(device.address, id, on)) saveCcc()
            if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            sink?.onSubscribed(device, id, on)
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice?, requestId: Int, c: BluetoothGattCharacteristic?, preparedWrite: Boolean,
                                                  responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            // HID Control Point (сон / пробуждение компьютера) — принять и ничего не делать
            if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onExecuteWrite(device: BluetoothDevice?, requestId: Int, execute: Boolean) {
            reply(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }

        override fun onNotificationSent(device: BluetoothDevice?, status: Int) {
            sink?.onSent(status)
        }

        /** Интервал связи со стороны сервера — тот же скрытый в SDK вызов, что у клиента (см. clientCb). */
        @Suppress("unused")
        fun onConnectionUpdated(device: BluetoothDevice?, interval: Int, latency: Int, timeout: Int, status: Int) {
            if (device != null && synchronized(lock) { clientAddr } == device.address) linkUpdated(interval, status)
        }
    }

    private fun respond(device: BluetoothDevice?, requestId: Int, offset: Int, v: ByteArray) {
        val part = HidGatt.slice(v, offset)
        if (part == null) reply(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
        else reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part)
    }

    private fun reply(device: BluetoothDevice?, requestId: Int, status: Int, offset: Int, v: ByteArray?) {
        device ?: return
        try { server?.sendResponse(device, requestId, status, offset, v) } catch (_: Exception) {}
    }
}
