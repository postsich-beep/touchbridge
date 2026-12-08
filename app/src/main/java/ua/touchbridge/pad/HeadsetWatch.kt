package ua.touchbridge.pad

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import ua.touchbridge.core.Events

/**
 * Гарнитура на пульте (1.9, жалоба 08.12 22:18: «нажимаешь громкость на гарнитуре AKG Type-C — практически не
 * реагирует»): вставлена ли проводная или USB-C гарнитура, и запасной путь для её кнопок.
 *
 * Обычно громче/тише гарнитуры приходят пульту нажатием клавиши (PadActivity.dispatchKeyEvent). Но часть
 * прошивок и USB-гарнитур забирает их себе и просто меняет громкость телефона — тогда пульт узнаёт нажатие по
 * смене громкости музыки, сразу возвращает громкость как была и делает шаг ленты. Если нажатие клавишей
 * до пульта дошло (недавно было [keySeen]), громкость не меняется и запасной путь молчит — шаг один.
 *
 * Всё, что приходит, пишется в журнал (`pad / headset`, `pad / vol change`) — по нему видно, какой путь работает.
 */
class HeadsetWatch(
    private val ctx: Context,
    /** Гарнитуру вставили или вынули. */
    private val onPlug: (Boolean) -> Unit,
    /** Шаг по смене громкости: GestureEngine.A_UP (следующее) или A_DOWN. */
    private val onVolumeStep: (Int) -> Unit,
) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val stepper = KeyStepper(300L)

    /** Гарнитура вставлена. */
    var plugged = false
        private set

    /** Запасной путь включён: режим ③/④, связь есть, кнопки гарнитуры листают (решает PadActivity). */
    var enabled = false

    /** «Громче — следующее видео». */
    var swap: Boolean
        get() = stepper.swap
        set(v) { stepper.swap = v }

    /** Когда кнопка громкости последний раз дошла до пульта нажатием (uptime). */
    private var keyAt = 0L
    fun keySeen() { keyAt = SystemClock.uptimeMillis() }

    /** Громкость, которую вернули сами: её же смену не считать нажатием. */
    private var expect = -1
    private var logged = 0
    private var running = false

    private val devices = if (Build.VERSION.SDK_INT >= 23) object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refresh()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refresh()
    } else null

    private val volume = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (isInitialStickyBroadcast) return
            val stream = i.getIntExtra(EXTRA_STREAM, -1)
            val v = i.getIntExtra(EXTRA_VALUE, -1)
            val prev = i.getIntExtra(EXTRA_PREV, -1)
            if (v < 0 || prev < 0 || v == prev) return
            if (stream == AudioManager.STREAM_MUSIC && v == expect) { expect = -1; return }
            val now = SystemClock.uptimeMillis()
            val key = now - keyAt < KEY_MS
            if (logged < LOG_MAX && (plugged || enabled)) {
                logged++
                Events.log("pad", "vol change", "stream" to stream, "from" to prev, "to" to v, "key" to key, "headset" to plugged, "on" to enabled)
            }
            if (!enabled || !plugged || key || stream != AudioManager.STREAM_MUSIC) return
            // кнопку забрала система — вернуть громкость и листать
            expect = prev
            try { am.setStreamVolume(stream, prev, 0) } catch (_: Exception) {}
            val dir = stepper.press(now, if (v < prev) -1 else 1)
            if (dir >= 0) onVolumeStep(dir)
        }
    }

    fun start() {
        if (running) return
        running = true
        try {
            if (Build.VERSION.SDK_INT >= 23) am.registerAudioDeviceCallback(devices, main)
        } catch (_: Exception) {}
        try {
            val f = IntentFilter(VOLUME_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(volume, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(volume, f)
        } catch (_: Exception) {}
        refresh()
    }

    fun stop() {
        if (!running) return
        running = false
        try { if (Build.VERSION.SDK_INT >= 23) am.unregisterAudioDeviceCallback(devices) } catch (_: Exception) {}
        try { ctx.unregisterReceiver(volume) } catch (_: Exception) {}
    }

    private fun refresh() {
        val d = headset(am)
        val p = d != null
        if (p == plugged) return
        plugged = p
        Events.log("pad", "headset", "plugged" to p, "type" to (d?.type ?: -1), "name" to (d?.productName?.toString()?.take(32) ?: ""))
        onPlug(p)
    }

    companion object {
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREV = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        /** Нажатие клавишей дошло до пульта не раньше — смена громкости не от гарнитуры мимо пульта. */
        private const val KEY_MS = 800L
        private const val LOG_MAX = 60

        /** Проводная или USB-C гарнитура (наушники) среди выходов звука. */
        fun headset(am: AudioManager): AudioDeviceInfo? {
            if (Build.VERSION.SDK_INT < 23) return null
            return try {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
                }
            } catch (_: Exception) { null }
        }
    }
}
