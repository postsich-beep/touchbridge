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

/**
 * Классический Bluetooth HID (профиль HID Device, Android 9+) — запасной способ (1.3) для компьютеров и ТВ
 * без Bluetooth LE. Компьютер добавляет телефон сам («Добавить устройство», телефон видим 2 минуты), а
 * дальше телефон подключается к нему сам: сразу после сопряжения и каждый раз, когда открыт экран.
 * Не все прошивки разрешают этот профиль: если регистрация не удалась, устройство его не поддерживает.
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

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            if (reg && host == null) {
                // Android помнит, к какому компьютеру телефон был «подключён кабелем»; нет — к последнему знакомому
                val target = pluggedDevice ?: lastHost()
                if (target != null) main.post { if (host == null && connecting == null) connectTo(target, user = false) }
            }
            ev.state()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    connecting = null
                    watch.connected()
                    retried.clear()
                    device?.let { prefs.compLastHost = PREFIX + it.address }
                }
                BluetoothProfile.STATE_CONNECTING -> connecting = device
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == device) host = null
                    if (connecting == device) connecting = null
                    if (device != null && watch.failed(device.address, SystemClock.uptimeMillis())) suspectRefusal(device)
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
                val sdp = BluetoothHidDeviceAppSdpSettings(BtNamePlan.NAME, "TouchBridge touchpad", "TouchBridge",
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

    /** Последний компьютер этого способа, если он ещё сопряжён. */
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
    }
}
