package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import ua.touchbridge.core.Act
import ua.touchbridge.core.Bt
import ua.touchbridge.core.P
import kotlin.math.roundToInt

/**
 * Лаборатория: телефон как настоящая Bluetooth-мышь и клавиатура (профиль HID, Android 9+).
 * Работает с компьютером, ноутбуком, телевизором, планшетом — на втором устройстве ничего ставить не нужно.
 * Не все прошивки разрешают этот профиль: если регистрация не удалась, устройство его не поддерживает.
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
class Hid(private val ctx: Context, private val cb: Listener) {
    interface Listener {
        fun onHidState(registered: Boolean, host: BluetoothDevice?, connecting: Boolean)
        fun onHidError(msg: String)
    }

    private var hid: BluetoothHidDevice? = null
    @Volatile var host: BluetoothDevice? = null
        private set
    @Volatile var registered = false
        private set
    private val main = Handler(Looper.getMainLooper())

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 28

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            if (pluggedDevice != null && reg) hid?.connect(pluggedDevice)
            main.post { cb.onHidState(registered, host, false) }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> host = device
                BluetoothProfile.STATE_DISCONNECTED -> if (host == device) host = null
            }
            main.post { cb.onHidState(registered, host, state == BluetoothProfile.STATE_CONNECTING) }
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, ByteArray(if (id.toInt() == ID_KEYBOARD) 8 else if (id.toInt() == ID_CONSUMER) 2 else 5))
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    fun start() {
        if (!supported) { cb.onHidError("Android 9+"); return }
        val a = Bt.adapter(ctx) ?: run { cb.onHidError("Bluetooth"); return }
        val ok = a.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                val sdp = BluetoothHidDeviceAppSdpSettings("TouchBridge", "TouchBridge touchpad", "TouchBridge",
                    BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR)
                val r = try { hid?.registerApp(sdp, null, null, ctx.mainExecutor, callback) == true } catch (_: Exception) { false }
                if (!r) main.post { cb.onHidError("register") }
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                registered = false
                main.post { cb.onHidState(false, null, false) }
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) cb.onHidError("proxy")
    }

    fun stop() {
        try { hid?.unregisterApp() } catch (_: Exception) {}
        try { Bt.adapter(ctx)?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid) } catch (_: Exception) {}
        hid = null
        host = null
        registered = false
    }

    fun connect(d: BluetoothDevice) { try { hid?.connect(d) } catch (_: Exception) {} }
    fun disconnect() { host?.let { try { hid?.disconnect(it) } catch (_: Exception) {} } }

    private fun send(id: Int, data: ByteArray) {
        val h = host ?: return
        try { hid?.sendReport(h, id, data) } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- отчёты

    private var buttons = 0
    private var remX = 0f
    private var remY = 0f
    private var remWheel = 0f

    fun mouse(dx: Float, dy: Float, wheel: Int = 0, pan: Int = 0) {
        remX += dx
        remY += dy
        var ix = remX.roundToInt()
        var iy = remY.roundToInt()
        remX -= ix
        remY -= iy
        do {
            val sx = ix.coerceIn(-127, 127)
            val sy = iy.coerceIn(-127, 127)
            send(ID_MOUSE, byteArrayOf(buttons.toByte(), sx.toByte(), sy.toByte(), wheel.coerceIn(-127, 127).toByte(), pan.coerceIn(-127, 127).toByte()))
            ix -= sx
            iy -= sy
        } while (ix != 0 || iy != 0)
    }

    fun setButtons(b: Int) { buttons = b; mouse(0f, 0f) }

    fun click(button: Int = 1) { setButtons(button); setButtons(0) }

    /** Колесо: шаг в dp на один «щелчок». */
    fun wheelBy(dy: Float, step: Float = 16f) {
        remWheel += dy / step
        val n = remWheel.toInt()
        if (n != 0) { remWheel -= n; send(ID_MOUSE, byteArrayOf(buttons.toByte(), 0, 0, n.coerceIn(-127, 127).toByte(), 0)) }
    }

    /** Кнопки мыши целиком (1 — левая, 2 — правая, 4 — средняя). */
    fun buttonsMask(b: Int) { if (buttons != b) setButtons(b) }

    /** Прокрутка целыми «щелчками» колеса: wheel > 0 — вверх, pan > 0 — вправо. */
    fun wheel(wheel: Int, pan: Int) {
        if (wheel == 0 && pan == 0) return
        send(ID_MOUSE, byteArrayOf(buttons.toByte(), 0, 0, wheel.coerceIn(-127, 127).toByte(), pan.coerceIn(-127, 127).toByte()))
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

/** Жесты → отчёты HID. */
class HidSink(private val hid: Hid) : Sink {
    override fun move(dx: Float, dy: Float) = hid.mouse(dx, dy)
    override fun click() = hid.click(1)
    override fun longPress() = hid.click(2)
    override fun drag(phase: Int, dx: Float, dy: Float) {
        when (phase) {
            P.PH_DOWN -> hid.setButtons(1)
            P.PH_MOVE -> hid.mouse(dx, dy)
            else -> hid.setButtons(0)
        }
    }
    override fun scroll(phase: Int, dx: Float, dy: Float, at: FloatArray?) { if (phase != P.PH_UP) hid.wheelBy(dy) }
    override fun pinch(scale: Float) {}
    override fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean) {}
    override fun action(a: Act) {
        val u = Hid.consumerUsage(a)
        when {
            u != null -> hid.consumer(u)
            a == Act.CLICK -> hid.click(1)
            a == Act.LONG_PRESS -> hid.click(2)
            a == Act.SWIPE_UP -> hid.wheelBy(-5 * 16f)
            a == Act.SWIPE_DOWN -> hid.wheelBy(5 * 16f)
            a == Act.RECENTS -> hid.key(0x04, 0x2B) // Alt+Tab
        }
    }
}
