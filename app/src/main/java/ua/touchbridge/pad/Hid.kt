package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import ua.touchbridge.core.Act
import ua.touchbridge.core.Bt
import ua.touchbridge.core.EventLog
import ua.touchbridge.core.Events
import ua.touchbridge.core.BtName
import ua.touchbridge.core.Prefs

/**
 * Телефон как настоящая Bluetooth-мышь и клавиатура для компьютера, Mac или ТВ — на втором устройстве ничего
 * ставить не нужно. Здесь — отчёты HID и их ровная отправка; сам канал — [HidPort]: Bluetooth LE ([HidLe],
 * основной с 1.3: компьютер находит телефон как мышь «Too-Touch» и потом подключается сам) или
 * классический HID ([HidClassic], для компьютеров и ТВ без Bluetooth LE).
 *
 * Пока открыт экран компьютера, телефон называется в Bluetooth «Too-Touch» (как приложение) — так его
 * легко найти в списке на компьютере; настоящее имя возвращается, когда экран закрыт.
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
class Hid(private val ctx: Context, private val cb: Listener, val le: Boolean) {
    interface Listener {
        fun onHidState(registered: Boolean, host: BluetoothDevice?, connecting: Boolean)
        fun onHidError(msg: String)
        /** Компьютер не принял телефон: сопряжение не прошло или осталось старое. */
        fun onHidRefused(device: BluetoothDevice) {}
    }

    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())

    /**
     * Все отчёты уходят из одного потока по порядку. Движение курсора — через [pace]: не чаще одного
     * отчёта в 8 мс и без пустых отчётов (иначе канал Bluetooth забивается и курсор идёт рывками).
     */
    private val out = Handler(outLooper)
    /** 1.6: запаздывание буфера подстраивается под то, как быстро доходят касания (см. HidPace.delayNow). */
    private val pace = HidPace(TICK_MS, adaptive = true)
    @Volatile private var tickPosted = false
    private val tick = Runnable { onTick() }
    @Volatile private var lastWake = 0L

    private val events = object : HidPort.Events {
        override fun state() { main.post { snapshot(); if (running) cb.onHidState(registered, host, port.connecting != null) } }
        override fun error(msg: String) { main.post { ua.touchbridge.core.Events.log("hid", "error", "what" to msg, "le" to le); if (running) cb.onHidError(msg) } }
        override fun refused(d: BluetoothDevice) { main.post { ua.touchbridge.core.Events.log("hid", "refused", "device" to Bt.deviceName(d), "addr" to EventLog.mac(d.address)); if (running) cb.onHidRefused(d) } }
        override fun stage(ev: ConnectFlow.Ev, d: BluetoothDevice?) { main.post { onStage(ev, d) } }
    }

    /**
     * Этапы подключения (1.7, главный поток): что показывает экран, пока человек ждёт, и строка журнала «stage» с
     * временем от открытия экрана (мс) — по журналу видно, на каком шаге теряются секунды.
     */
    private val flow = ConnectFlow()
    val stage: ConnectFlow.Stage get() = flow.stage
    /** Подсказка, что сделать на компьютере, если этап затянулся ([known] — ждём знакомый компьютер). */
    fun hint(known: Boolean): ConnectFlow.Hint {
        val now = android.os.SystemClock.uptimeMillis()
        val h = flow.hint(now, known)
        if (h != ConnectFlow.Hint.NONE && !flow.stallLogged) {
            flow.stallLogged = true
            Events.log("hid", "stage stalled", "stage" to flow.stage.name.lowercase(), "hint" to h.name.lowercase(), "ms" to flow.elapsed(now), "le" to le)
        }
        return h
    }
    /** Через сколько мс этап будет считаться затянувшимся (−1 — сейчас не ждём). */
    fun stallIn(): Long = flow.stallIn(android.os.SystemClock.uptimeMillis())

    private fun onStage(ev: ConnectFlow.Ev, d: BluetoothDevice?) {
        if (!running) return
        val now = android.os.SystemClock.uptimeMillis()
        val r = flow.on(ev, now)
        if (ev == ConnectFlow.Ev.HOST) moveArmed = true
        if (r.log) Events.log("hid", "stage", "event" to ev.name.lowercase(), "stage" to flow.stage.name.lowercase(), "ms" to flow.elapsed(now),
            "device" to d?.let { Bt.deviceName(it) }, "addr" to d?.let { EventLog.mac(it.address) },
            "link_ms" to (if (ev == ConnectFlow.Ev.INTERVAL && port.intervalMs > 0f) Math.round(port.intervalMs) else null), "le" to le)
        if (r.changed) cb.onHidState(registered, host, port.connecting != null)
    }

    /** Первое движение курсора после подключения ещё не записано (поток отправки читает, главный ставит). */
    @Volatile private var moveArmed = false

    /** Журнал (1.6): состояние канала — только когда оно изменилось (state() зовут часто). */
    private var lastSnap = ""
    private fun snapshot() {
        val h = port.host
        val c = port.connecting
        val snap = "reg=${port.registered} visible=${port.visible} host=${h?.let { Bt.deviceName(it) + " " + EventLog.mac(it.address) } ?: "-"}" +
            " connecting=${c?.let { Bt.deviceName(it) + " " + EventLog.mac(it.address) } ?: "-"}"
        if (snap == lastSnap) return
        lastSnap = snap
        Events.log("hid", "state", "le" to le, "registered" to port.registered, "visible" to port.visible,
            "host" to h?.let { Bt.deviceName(it) }, "host_addr" to h?.let { EventLog.mac(it.address) },
            "connecting" to c?.let { Bt.deviceName(it) }, "link_ms" to (if (port.intervalMs > 0f) Math.round(port.intervalMs) else null))
    }

    private val port: HidPort = if (le) HidLe(ctx, prefs, out, events) else HidClassic(ctx, prefs, events)

    val host: BluetoothDevice? get() = port.host
    val registered: Boolean get() = port.registered
    /** Телефон сейчас виден компьютерам. */
    val visible: Boolean get() = port.visible
    /** Интервал связи LE с компьютером, мс (0 — неизвестен): для строки состояния и подсказок. */
    val linkMs: Float get() = port.intervalMs
    /** Диагностика: отчётов движения за последнюю секунду движения, время ответа и повторы канала. */
    @Volatile var rate = 0
        private set
    val ackMs: Int get() = port.ackMs
    val retries: Int get() = port.retries
    private var rateCount = 0
    private var rateSince = 0L

    /** Счёт отчётов движения по секундам (поток отправки). */
    private fun countReport(now: Long) {
        if (now - rateSince >= 1_000L) { if (rateSince != 0L && now - rateSince < 2_000L) rate = rateCount; rateCount = 0; rateSince = now; logStats(now) }
        rateCount++
    }

    /**
     * Журнал (1.6): раз в 15 с, пока курсор двигают, — отчётов в секунду, буфер, интервал связи, ответ Android
     * и повторы. По этим строкам видно, откуда задержка: связь, телефон или сам буфер.
     */
    private var statsAt = 0L
    private fun logStats(now: Long) {
        if (rate <= 0 || now - statsAt < 15_000L) return
        statsAt = now
        Events.log("hid", "stats", "reports_per_s" to rate, "buffer_ms" to pace.delayNow, "link_ms" to (if (port.intervalMs > 0f) port.intervalMs else null),
            "ack_ms" to (if (port.ackMs >= 0) port.ackMs else null), "retries" to port.retries, "le" to le)
    }

    /** Компьютер подключается (сопряжение, настройка). */
    val connectingTo: BluetoothDevice? get() = port.connecting
    /** Компьютер, выбранный в списке (ждём его); null — любой знакомый. */
    val target: String? get() = port.target
    /** Знакомые компьютеры на связи, мышью которых телефон сейчас не является: адрес → имя. */
    fun nearby(): Map<String, String> = port.nearby()
    /** Выбор в списке «Ваши компьютеры» (главный поток). */
    fun pick(addr: String) {
        Events.log("hid", "pick computer", "addr" to EventLog.mac(addr), "le" to le)
        try { port.pick(addr) } catch (e: Exception) { Events.log("hid", "pick failed", "error" to e.javaClass.simpleName) }
    }

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 28
    @Volatile private var running = false

    /** Bluetooth включили или выключили, пока экран открыт; компьютер сопрягся или забыт; сменилась видимость. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    // на части прошивок (Samsung, MIUI) сразу после включения службы ещё не открываются — пауза
                    BluetoothAdapter.STATE_ON -> if (running) { main.removeCallbacks(restart); main.postDelayed(restart, ON_DELAY_MS) }
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> if (running) { halt(); events.error(HidLe.OFF) }
                }
                // классический способ (1.8): телефон стал видимым или видимость кончилась — строка этапа и кнопка на экране
                BluetoothAdapter.ACTION_SCAN_MODE_CHANGED -> if (running) events.state()
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    @Suppress("DEPRECATION")
                    val d: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
                    val bs = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                    val prev = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1)
                    fun bn(x: Int) = when (x) { BluetoothDevice.BOND_NONE -> "none"; BluetoothDevice.BOND_BONDING -> "bonding"; BluetoothDevice.BOND_BONDED -> "bonded"; else -> x.toString() }
                    Events.log("hid", "bond", "device" to Bt.deviceName(d), "addr" to EventLog.mac(d.address), "from" to bn(prev), "to" to bn(bs))
                    port.bond(d, bs, prev)
                    events.state()
                }
            }
        }
    }
    private var listening = false

    /** Запуск канала после включения Bluetooth — один, даже если Bluetooth быстро выключили и включили дважды. */
    private val restart = Runnable { if (running && Bt.isOn(ctx)) { flow.restart(android.os.SystemClock.uptimeMillis()); BtName.enter(ctx, prefs); port.start(); events.state() } }

    /** [openedAt] — когда открыли экран (uptimeMillis): от него считается время этапов в журнале. */
    fun start(openedAt: Long = android.os.SystemClock.uptimeMillis()) {
        Events.log("hid", "start", "le" to le, "bt_on" to Bt.isOn(ctx), "name" to Bt.myName(ctx),
            "since_open_ms" to (android.os.SystemClock.uptimeMillis() - openedAt))
        flow.start(openedAt)
        moveArmed = false
        if (!supported) { cb.onHidError("Android 9+"); return }
        running = true
        if (!listening) {
            val f = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                if (!le) addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) else ctx.registerReceiver(receiver, f)
            listening = true
        }
        if (!Bt.isOn(ctx)) { cb.onHidError(HidLe.OFF); return }
        BtName.enter(ctx, prefs)
        port.start()
    }

    fun stop() {
        Events.log("hid", "stop", "le" to le, "stage" to flow.stage.name.lowercase())
        running = false
        flow.on(ConnectFlow.Ev.STOP, android.os.SystemClock.uptimeMillis())
        if (listening) { try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}; listening = false }
        halt()
        BtName.leave(ctx, prefs)
    }

    /** Остановить канал (экран закрыт или Bluetooth выключили). */
    private fun halt() {
        main.removeCallbacks(restart)
        synchronized(pace) {
            out.removeCallbacksAndMessages(null)
            tickPosted = false
            pace.reset()
        }
        port.stop()
    }

    /** Подключиться к знакомому компьютеру (классический способ). */
    fun connect(d: BluetoothDevice) {
        Events.log("hid", "connect", "device" to Bt.deviceName(d), "addr" to EventLog.mac(d.address))
        try { port.connect(d) } catch (e: Exception) { Events.log("hid", "connect failed", "error" to e.javaClass.simpleName) }
    }
    fun disconnect() { try { port.disconnect() } catch (_: Exception) {} }

    /** Отчёт в очередь потока отправки (по порядку, сразу). */
    private fun send(id: Int, data: ByteArray) { out.post { sendNow(id, data) } }

    private fun sendNow(id: Int, data: ByteArray) {
        if (port.host == null) return
        try { port.send(id, data) } catch (_: Exception) {}
    }

    /** Отчёт движения ушёл (поток отправки): первое после подключения — в журнал с временем от открытия экрана. */
    private fun moved() {
        if (!moveArmed) return
        moveArmed = false
        main.post { onStage(ConnectFlow.Ev.FIRST_MOVE, port.host) }
    }

    private fun motionReport(m: IntArray) = byteArrayOf(buttons.toByte(), m[0].toByte(), m[1].toByte(), 0, 0)

    /** Запланировать такт отправки, если он ещё не стоит (один на всех — иначе отчёты пошли бы чаще). */
    private fun scheduleTick() {
        val now = android.os.SystemClock.uptimeMillis()
        synchronized(pace) {
            if (tickPosted) return
            tickPosted = true
            due = maxOf(now.toDouble(), pace.lastSend + period())
            out.postAtTime(tick, Math.round(due))
        }
    }

    /** Плановый момент следующего отчёта движения, мс (дробный: шаг LE — 11,25 мс и подобные). */
    private var due = 0.0

    /** Шаг отчётов движения: у LE — интервал связи с компьютером (см. [LinkPace]). */
    private fun period(): Double = LinkPace.period(le, port.intervalMs)

    private fun onTick() {
        val now = android.os.SystemClock.uptimeMillis()
        // канал занят (LE: прошлое уведомление ещё не ушло) — движение копится и уйдёт следующим отчётом
        if (port.host != null && !port.idle()) { out.postAtTime(tick, now + BUSY_RETRY_MS); return }
        var m = synchronized(pace) { pace.take(now) }
        if (m != null) { sendNow(ID_MOUSE, motionReport(m)); countReport(now); moved() }
        // быстрый взмах при редких отчётах: в один отчёт (±127) не влезло — остаток сразу, а не через шаг
        var extra = 0
        while (m != null && extra++ < 3 && synchronized(pace) { pace.saturated }) {
            m = synchronized(pace) { pace.take(now) }
            if (m != null) sendNow(ID_MOUSE, motionReport(m))
        }
        // ещё есть движение (в том числе «на будущее» из буфера) — следующий отчёт ровно через шаг
        synchronized(pace) {
            if (pace.pending) { due = LinkPace.next(due, now, period()); out.postAtTime(tick, Math.round(due)) } else tickPosted = false
        }
    }

    /** Перед кнопкой, колесом или клавишей — сначала всё накопленное движение (клик там, где курсор). */
    private fun flushMotion() {
        val now = android.os.SystemClock.uptimeMillis()
        for (m in synchronized(pace) { pace.drain(now) }) sendNow(ID_MOUSE, motionReport(m))
    }

    /**
     * Палец коснулся тачпада: пустой отчёт «будит» канал Bluetooth, пока палец ещё не сдвинулся (компьютер
     * держит простаивающую мышь в экономном режиме, и первое движение иначе приходит с задержкой и рывком).
     */
    fun wake() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastWake < 300) return
        lastWake = now
        out.post { if (!synchronized(pace) { pace.pending }) sendNow(ID_MOUSE, byteArrayOf(buttons.toByte(), 0, 0, 0, 0)) }
    }

    // ---------------------------------------------------------------- отчёты

    /** Кнопки в последнем отправленном отчёте (меняются только в потоке отправки). */
    private var buttons = 0
    private var remWheel = 0f

    /** Сдвиг курсора (дробный — остаток копится). Уходит со следующим ровным отчётом, см. [pace]. */
    fun mouse(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        synchronized(pace) { pace.add(dx, dy) }
        scheduleTick()
    }

    /** Сдвиг, который палец сделал за время [t0, t1] (часы касаний = uptimeMillis): уйдёт так же плавно. */
    fun mouseSpan(t0: Long, t1: Long, dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val arrived = android.os.SystemClock.uptimeMillis()
        synchronized(pace) { pace.add(t0, t1, dx, dy, arrived) }
        scheduleTick()
    }

    fun setButtons(b: Int) {
        wanted = b
        out.post {
            flushMotion()
            buttons = b
            sendNow(ID_MOUSE, byteArrayOf(b.toByte(), 0, 0, 0, 0))
        }
    }

    fun click(button: Int = 1) { val keep = wanted; setButtons(keep or button); setButtons(keep) }

    /** Колесо: шаг в dp на один «щелчок». */
    fun wheelBy(dy: Float, step: Float = 16f) {
        remWheel += dy / step
        val n = remWheel.toInt()
        if (n != 0) { remWheel -= n; wheel(n, 0) }
    }

    /** Кнопки мыши целиком (1 — левая, 2 — правая, 4 — средняя). */
    fun buttonsMask(b: Int) { if (wanted != b) setButtons(b) }

    /** Кнопки, которые уже заказаны (buttons — уже отправленные, меняются в потоке отправки). */
    @Volatile private var wanted = 0

    /** Прокрутка целыми «щелчками» колеса: wheel > 0 — вверх, pan > 0 — вправо. */
    fun wheel(wheel: Int, pan: Int) {
        if (wheel == 0 && pan == 0) return
        out.post {
            flushMotion()
            sendNow(ID_MOUSE, byteArrayOf(buttons.toByte(), 0, 0, wheel.coerceIn(-127, 127).toByte(), pan.coerceIn(-127, 127).toByte()))
        }
    }

    /** Колесо с зажатым модификатором (Ctrl + колесо — масштаб в Windows и Linux). */
    fun modWheel(mod: Int, steps: Int) {
        send(ID_KEYBOARD, byteArrayOf(mod.toByte(), 0, 0, 0, 0, 0, 0, 0))
        wheel(steps, 0)
        send(ID_KEYBOARD, ByteArray(8))
    }

    /** Сочетание из профиля компьютера: клавиши, мультимедиа или кнопка мыши. */
    fun chord(c: Computer.Chord) {
        when {
            c.mouse != 0 -> click(c.mouse)
            c.consumer != 0 -> consumer(c.consumer)
            else -> key(c.mod, c.key)
        }
    }

    fun consumer(usage: Int) {
        send(ID_CONSUMER, byteArrayOf((usage and 0xff).toByte(), (usage shr 8 and 0xff).toByte()))
        send(ID_CONSUMER, byteArrayOf(0, 0))
    }

    fun key(mod: Int, code: Int) {
        send(ID_KEYBOARD, byteArrayOf(mod.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0))
        send(ID_KEYBOARD, ByteArray(8))
    }

    /** Напечатать текст; вернуть, сколько символов не нашлось на этой раскладке (пропущены). */
    fun type(text: String, layout: String): Int {
        var skipped = 0
        for (c in text) {
            val k = HidKeymap.key(c, layout) ?: run { if (c != '\r') skipped++; null } ?: continue
            key(k.mod, k.code)
        }
        return skipped
    }

    companion object {
        /** Один поток отправки на всё приложение (экран компьютера пересоздаётся — поток остаётся). */
        private val outLooper by lazy {
            // приоритет как у отрисовки: отчёты уходят ровно, даже когда телефон занят другим
            android.os.HandlerThread("hid-out", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }.looper
        }

        /** Не чаще одного отчёта движения за 8 мс (125 в секунду — как у обычной Bluetooth-мыши). */
        const val TICK_MS = 8L
        /** Bluetooth включили — запускать канал через столько мс. */
        private const val ON_DELAY_MS = 800L
        /** Канал занят — проверить снова через столько мс. */
        private const val BUSY_RETRY_MS = 3L
        const val ID_MOUSE = 1
        const val ID_CONSUMER = 2
        const val ID_KEYBOARD = 3

        // мышь (3 кнопки, X/Y, колесо, горизонтальная прокрутка) + мультимедиа-клавиши + клавиатура
        val DESCRIPTOR: ByteArray = intArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, ID_MOUSE, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0x05, 0x0C, 0x0A, 0x38, 0x02, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, 0x81, 0x06,
            0xC0, 0xC0,
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, ID_CONSUMER, 0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
            0x75, 0x10, 0x95, 0x01, 0x81, 0x00, 0xC0,
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, ID_KEYBOARD, 0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x08, 0x81, 0x02, 0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00, 0xC0,
        ).map { it.toByte() }.toByteArray()

        fun consumerUsage(a: Act): Int? = when (a) {
            Act.BACK -> 0x224
            Act.FORWARD -> 0x225
            Act.HOME -> 0x223
            Act.VOL_UP -> 0xE9
            Act.VOL_DOWN -> 0xEA
            Act.MUTE -> 0xE2
            Act.PLAY -> 0xCD
            Act.NEXT_TRACK -> 0xB5
            Act.PREV_TRACK -> 0xB6
            Act.ASSISTANT -> 0x221
            else -> null
        }
    }
}
