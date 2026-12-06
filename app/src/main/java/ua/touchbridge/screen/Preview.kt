package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.view.Display
import java.io.ByteArrayOutputStream

/**
 * «Мини-экран»: раз в секунду снимок экрана уменьшается до ~360 px и отправляется на тач-панель.
 * Снимок не сохраняется и никуда, кроме подключённой панели, не уходит. Android 11+ на стороне экрана.
 * Окна с защитой (банки, пароли) система не отдаёт — тогда картинка просто не обновляется.
 */
class Preview(private val svc: AccessibilityService, private val main: Handler, private val send: (ByteArray, Int, Int) -> Unit) {
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 30 && ua.touchbridge.core.Act.previewAllowed
    private var running = false
    private var busy = false
    var intervalMs = 1000L
    var maxWidth = 360
    var isScreenOn: () -> Boolean = { true }
    var canSend: () -> Boolean = { true }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (!busy && isScreenOn() && canSend()) shoot()
            main.postDelayed(this, intervalMs)
        }
    }

    fun start() {
        if (!supported || running) return
        running = true
        main.post(tick)
    }

    fun stop() {
        running = false
        main.removeCallbacks(tick)
    }

    @TargetApi(30)
    private fun shoot() {
        busy = true
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    Thread {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                            r.hardwareBuffer.close()
                            if (hw != null) {
                                val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle()
                                val w = minOf(maxWidth, soft.width)
                                val h = (soft.height * w / soft.width.toFloat()).toInt().coerceAtLeast(1)
                                val small = Bitmap.createScaledBitmap(soft, w, h, true)
                                if (small !== soft) soft.recycle()
                                val out = ByteArrayOutputStream()
                                small.compress(Bitmap.CompressFormat.JPEG, 55, out)
                                small.recycle()
                                send(out.toByteArray(), w, h)
                            }
                        } catch (_: Throwable) {
                        } finally {
                            busy = false
                        }
                    }.start()
                }

                override fun onFailure(errorCode: Int) { busy = false }
            })
        } catch (_: Throwable) {
            busy = false
        }
    }
}
