package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Prefs
import ua.touchbridge.store.Pro

/**
 * Классический Bluetooth HID (профиль HID Device, Android 9+) — запасной способ (1.3) для компьютеров и ТВ
 * без Bluetooth LE. Компьютер добавляет телефон сам («Добавить устройство»; 1.8: видимость на 5 минут экран просит у Android сам — VisibleAsk), а
 * дальше телефон подключается к нему сам: сразу после сопряжения и каждый раз, когда открыт экран.
 * Не все прошивки разрешают этот профиль: если регистрация не удалась, устройство его не поддерживает.
 *
 * 1.7: кого звать — по списку «Ваши компьютеры» (выбранный; бесплатно — свой; в Pro — последний); выключенный
 * или спящий компьютер телефон зовёт снова несколько раз, пока экран открыт (подключение HID начинает сам телефон —
 * компьютеру ничего нажимать не нужно).
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
class HidClassic(private val ctx: Context, private val prefs: Prefs, private val ev: HidPort.Events) : HidPort {
    private var hid: BluetoothHidDevice? = null
    @Volatile override var host: BluetoothDevice? = null
        private set
    @Volatile override var registered = false
        private set
    @Volatile override var connecting: BluetoothDevice? = null
        private set
    override val visible: Boolean
        get() = try { Bt.adapter(ctx)?.scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE } catch (_: Exception) { false }

    private val main = Handler(Looper.getMainLooper())
    private val watch = ConnWatch(WATCH_MS)
    @Volatile private var stopped = true
    private val hosts = HostsStore.get(ctx)
    /** Компьютер, выбранный человеком в списке (1.7). */
    @Volatile override var target: String? = null
        private set
    /** Тихие попытки позвать знакомый компьютер (он может спать): сколько уже было. */
    private var calls = 0

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            if (reg) ev.stage(ConnectFlow.Ev.ADVERTISING, null)
            if (reg && host == null) {
                // 1.7: кого ждать — по списку компьютеров; нет в списке — тот, к кому Android помнит «кабель»
                val who = callTarget() ?: pluggedDevice
                if (who != null) main.post { if (host == null && connecting == null) { calls = 0; connectTo(who, user = false) } }
            }
            ev.state()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    connecting = null
                    target = null
                    watch.connected()
                    retried.clear()
                    main.removeCallbacks(callAgain)
                    device?.let {
                        prefs.compLastHost = PREFIX + it.address
                        HostsStore.used(ctx, it.address, Bt.deviceName(it), KnownHosts.CLASSIC)
                        ev.stage(ConnectFlow.Ev.LINK_UP, it)
                        ev.stage(ConnectFlow.Ev.HOST, it)
                    }
                }
                // «подключается» здесь — это телефон зовёт компьютер (может, спящий), а не компьютер берёт связь:
                // этап не меняем — экран так и ждёт, а затянется — подскажет разбудить компьютер
                BluetoothProfile.STATE_CONNECTING -> connecting = device
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val wasHost = host != null && host == device
                    if (host == device) host = null
                    if (connecting == device) connecting = null
                    ev.stage(if (wasHost) ConnectFlow.Ev.HOST_LOST else ConnectFlow.Ev.LINK_DOWN, device)
                    if (wasHost) calls = 0
                    // компьютер ушёл или не ответил — звать снова, пока экран открыт (заснул — проснётся)
                    if (device != null && watch.failed(device.address, SystemClock.uptimeMillis())) suspectRefusal(device)
                    else scheduleCall()
                }
            }
            ev.state()
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, ByteArray(HidGatt.reportLength(id.toInt())))
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    override fun start() {
        stopped = false
        val a = Bt.adapter(ctx) ?: run { ev.error("Bluetooth"); return }
        val ok = a.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (stopped) { try { a.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy) } catch (_: Exception) {}; return }
                val h = proxy as BluetoothHidDevice
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(BtNamePlan.NAME, "Too-Touch touchpad", "Too-Touch",
                    BluetoothHidDevice.SUBCLASS1_COMBO, Hid.DESCRIPTOR)
                // QoS как у образцовой Bluetooth-мыши Google (WearMouse): задержка 11,25 мс — компьютер реже
                // усыпляет канал и отчёты идут ровнее; не приняли — регистрируемся без пожеланий
                val qos = BluetoothHidDeviceAppQosSettings(BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                    800, 9, 0, 11250, BluetoothHidDeviceAppQosSettings.MAX)
                val r = try { h.registerApp(sdp, null, qos, ctx.mainExecutor, callback) } catch (_: Exception) { false } ||
                    try { h.registerApp(sdp, null, null, ctx.mainExecutor, callback) } catch (_: Exception) { false }
                if (!r) ev.error("register")
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                registered = false
                host = null
                connecting = null
                ev.state()
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) { ev.error("proxy"); return }
        // прошивка без профиля «HID-устройство»: ответа не будет вовсе — не висеть на «Запускаю…»
        main.postDelayed({ if (!stopped && hid == null) ev.error("proxy") }, 5_000)
    }

    override fun stop() {
        stopped = true
        target = null
        retried.clear()
        main.removeCallbacksAndMessages(null)
        try { hid?.unregisterApp() } catch (_: Exception) {}
        try { Bt.adapter(ctx)?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid) } catch (_: Exception) {}
        hid = null
        host = null
        connecting = null
        registered = false
    }

    override fun connect(d: BluetoothDevice) = connectTo(d, user = true)

    /** Выбор в списке: отпустить нынешний компьютер (если другой) и позвать выбранный. */
    override fun pick(addr: String) {
        if (stopped) return
        val a = addr.uppercase()
        val h = host
        if (h != null && h.address.equals(a, ignoreCase = true)) return
        target = a
        val d = try { Bt.adapter(ctx)?.getRemoteDevice(a) } catch (_: Exception) { null } ?: return
        calls = 0
        main.removeCallbacks(callAgain)
        if (h != null) {
            // профиль держит одного хозяина: сначала отпустить нынешний, потом звать выбранный
            try { hid?.disconnect(h) } catch (_: Exception) {}
            main.postDelayed({ if (!stopped && host == null) connectTo(d, user = true) }, SWITCH_MS)
        } else connectTo(d, user = true)
        ev.state()
    }

    /** Кого звать: выбранный; бесплатно — свой компьютер; в Pro — последний (только этого способа и ещё сопряжённый). */
    private fun callTarget(): BluetoothDevice? {
        val bonded = try { Bt.adapter(ctx)?.bondedDevices?.toList() } catch (_: Exception) { null } ?: return lastHost()
        val want = HostPolicy.waitFor(hosts, KnownHosts.CLASSIC, Pro.unlocked, target, bonded.map { it.address.uppercase() }.toSet())
            ?: return if (hosts.isEmpty()) lastHost() else null
        return bonded.firstOrNull { it.address.equals(want.addr, ignoreCase = true) }
    }

    /**
     * Компьютер не ответил (выключен, спит, Bluetooth на нём выключен) — позвать снова, пока экран открыт:
     * через 4, 6, 8… с, до [CALLS] раз. Подключение начинает телефон, на компьютере ничего нажимать не нужно.
     */
    private fun scheduleCall() {
        if (stopped || host != null || calls >= CALLS) return
        main.removeCallbacks(callAgain)
        main.postDelayed(callAgain, CALL_MS + calls * 2_000L)
    }

    private val callAgain = Runnable {
        if (stopped || host != null || connecting != null || !registered) return@Runnable
        val d = callTarget() ?: return@Runnable
        calls++
        connectTo(d, user = false)
    }

    /**
     * [user] — подключение просил человек (кнопкой) или только что прошло сопряжение: если компьютер его не
     * примет, экран подскажет, что делать. Тихие попытки к последнему компьютеру (он может быть выключен) — нет.
     */
    private fun connectTo(d: BluetoothDevice, user: Boolean) {
        val h = hid ?: return
        if (user) {
            watch.begin(d.address, SystemClock.uptimeMillis())
            main.postDelayed({
                if (host == null && watch.timedOut(d.address, SystemClock.uptimeMillis())) { connecting = null; suspectRefusal(d); ev.state() }
            }, WATCH_MS + 200)
        }
        val ok = try { h.connect(d) } catch (_: Exception) { false }
        if (!ok && user && watch.failed(d.address, SystemClock.uptimeMillis())) suspectRefusal(d)
        if (!ok && !user) scheduleCall()
    }

    /** Кому уже повторили подключение после неудачи. */
    private val retried = HashSet<String>()

    /**
     * Подключение не прошло. Сразу после сопряжения Windows ещё ставит драйвер и подключается сам через
     * несколько секунд — поэтому сначала одна повторная попытка, а подсказку «не принял» показываем, только если
     * и через 8 с после неё никто не подключился.
     */
    private fun suspectRefusal(d: BluetoothDevice) {
        if (stopped) return
        if (retried.add(d.address)) {
            main.postDelayed({ if (!stopped && host == null && connecting == null) connectTo(d, user = true) }, RETRY_MS)
        } else {
            main.postDelayed({ if (!stopped && host == null && connecting == null) { ev.refused(d); ev.state() } }, SETTLE_MS)
        }
    }

    override fun disconnect() { host?.let { try { hid?.disconnect(it) } catch (_: Exception) {} } }

    override fun send(id: Int, data: ByteArray) {
        val h = host ?: return
        try { hid?.sendReport(h, id, data) } catch (_: Exception) {}
    }

    override fun idle(): Boolean = true

    override fun bond(d: BluetoothDevice, state: Int, prev: Int) {
        if (stopped || !registered) return
        when {
            // компьютер только что добавил телефон: обычно он подключается сам, но не всегда — тогда подключаемся мы
            state == BluetoothDevice.BOND_BONDED -> main.postDelayed({
                if (!stopped && host == null && connecting == null) connectTo(d, user = true)
            }, AFTER_BOND_MS)
            // сопряжение не прошло
            state == BluetoothDevice.BOND_NONE && prev == BluetoothDevice.BOND_BONDING -> ev.refused(d)
        }
    }

    /** Последний компьютер этого способа, если он ещё сопряжён (до 1.7 — без списка компьютеров). */
    private fun lastHost(): BluetoothDevice? {
        val last = prefs.compLastHost
        if (!last.startsWith(PREFIX)) return null
        val addr = last.removePrefix(PREFIX)
        return try { Bt.adapter(ctx)?.bondedDevices?.firstOrNull { it.address.equals(addr, ignoreCase = true) } } catch (_: Exception) { null }
    }

    companion object {
        const val PREFIX = "classic:"
        private const val WATCH_MS = 12_000L
        private const val AFTER_BOND_MS = 2_500L
        private const val RETRY_MS = 3_000L
        private const val SETTLE_MS = 8_000L
        /** Тихие повторы: первый через столько мс, дальше на 2 с реже. */
        private const val CALL_MS = 4_000L
        private const val CALLS = 8
        /** Переключение: пауза между «отпустить нынешний» и «позвать выбранный». */
        private const val SWITCH_MS = 700L
    }
}
