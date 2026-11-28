package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.tr
import ua.touchbridge.ui.C
import ua.touchbridge.ui.LogoView
import ua.touchbridge.ui.Ui
import ua.touchbridge.ui.dpi

/**
 * Всё, что служба рисует поверх других приложений:
 *  · курсор (белая стрелка с тёмной обводкой) и кольцо в месте нажатия;
 *  · крупный код сопряжения;
 *  · невидимое окно, которое не даёт экрану гаснуть, пока подключена тач-панель.
 * Окна типа TYPE_ACCESSIBILITY_OVERLAY не требуют разрешения «поверх других окон».
 */
class Overlay(private val svc: AccessibilityService) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = svc.resources.displayMetrics.density
    private var cursor: CursorView? = null
    private var cursorLp: WindowManager.LayoutParams? = null
    private var codeView: View? = null
    private var awake: View? = null
    private var pendingMove = false
    private var cx = 0f
    private var cy = 0f
    var sizeLevel = 1
    var hideAfterMs = 5000L
    var showTouches = true

    private val type: Int
        get() = if (Build.VERSION.SDK_INT >= 22) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY

    private fun baseLp(w: Int, h: Int, extra: Int = 0) = WindowManager.LayoutParams(
        w, h, type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or extra,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private val box: Int get() = (64 * density).toInt()

    /** Поставить курсор в точку (пиксели экрана) и показать его. */
    fun moveCursor(x: Float, y: Float) {
        cx = x; cy = y
        val v = ensureCursor() ?: return
        v.wake()
        if (!pendingMove) {
            pendingMove = true
            Choreographer.getInstance().postFrameCallback {
                pendingMove = false
                val lp = cursorLp ?: return@postFrameCallback
                lp.x = (cx - box / 2f).toInt()
                lp.y = (cy - box / 2f).toInt()
                try { wm.updateViewLayout(cursor, lp) } catch (_: Exception) {}
            }
        }
    }

    /** Кольцо на месте нажатия — видно издалека, что нажатие произошло. */
    fun ripple(long: Boolean = false) {
        if (!showTouches) return
        ensureCursor()?.ripple(long)
    }

    fun hideCursor() { cursor?.sleep() }

    private fun ensureCursor(): CursorView? {
        cursor?.let { return it }
        return try {
            val v = CursorView(svc)
            val lp = baseLp(box, box)
            lp.x = (cx - box / 2f).toInt()
            lp.y = (cy - box / 2f).toInt()
            wm.addView(v, lp)
            cursor = v
            cursorLp = lp
            v
        } catch (_: Exception) { null }
    }

    fun removeCursor() {
        cursor?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        cursor = null
        cursorLp = null
    }

    @SuppressLint("SetTextI18n")
    fun showCode(code: String, padName: String) {
        hideCode()
        try {
            val ctx = svc
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = Ui.rounded(0xF2000000.toInt(), 28f, ctx, C.ACCENT, 2f)
                setPadding(ctx.dpi(28f), ctx.dpi(22f), ctx.dpi(28f), ctx.dpi(24f))
            }
            box.addView(LogoView(ctx).apply { mode = LogoView.Mode.SEARCH }, LinearLayout.LayoutParams(ctx.dpi(84f), ctx.dpi(84f)))
            box.addView(Ui.text(ctx, tr("Код для тач-панели", "Код для тач-панелі", "Code for the touchpad"), 16f, C.DIM).apply { gravity = Gravity.CENTER })
            box.addView(TextView(ctx).apply {
                text = code.toCharArray().joinToString("  ")
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 64f)
                typeface = Ui.bold
                gravity = Gravity.CENTER
                letterSpacing = 0.05f
            })
            box.addView(Ui.text(ctx, padName, 14f, C.DIM).apply { gravity = Gravity.CENTER })
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.CENTER }
            wm.addView(box, lp)
            codeView = box
        } catch (_: Exception) {}
    }

    fun hideCode() {
        codeView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        codeView = null
    }

    /** Окно 1×1 с FLAG_KEEP_SCREEN_ON: экран не гаснет сам, пока подключена панель. */
    fun keepAwake(on: Boolean) {
        if (on && awake == null) {
            try {
                val v = View(svc)
                wm.addView(v, baseLp(1, 1, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON))
                awake = v
            } catch (_: Exception) {}
        } else if (!on && awake != null) {
            try { wm.removeView(awake) } catch (_: Exception) {}
            awake = null
        }
    }

    fun release() {
        removeCursor()
        hideCode()
        keepAwake(false)
    }

    /** Курсор: остриё стрелки — в центре окна 64×64 dp, вокруг место для кольца нажатия. */
    private inner class CursorView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6000000.toInt(); style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE }
        private val arrow = Path()
        private var lastWake = 0L
        private var rippleAt = 0L
        private var rippleLong = false

        fun wake() {
            lastWake = SystemClock.uptimeMillis()
            alpha = 1f
            invalidate()
        }

        fun sleep() { lastWake = 0L; invalidate() }

        fun ripple(long: Boolean) {
            rippleAt = SystemClock.uptimeMillis()
            rippleLong = long
            wake()
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            val idle = now - lastWake
            val a = when {
                lastWake == 0L -> 0f
                idle < hideAfterMs -> 1f
                idle < hideAfterMs + 400 -> 1f - (idle - hideAfterMs) / 400f
                else -> 0f
            }
            val o = width / 2f
            val k = density * when (sizeLevel) { 0 -> 0.8f; 2 -> 1.35f; else -> 1.05f }
            // кольцо нажатия
            val rt = now - rippleAt
            val dur = if (rippleLong) 650L else 380L
            if (rt < dur) {
                val f = rt / dur.toFloat()
                ring.strokeWidth = 2.5f * density
                ring.alpha = ((1 - f) * 230).toInt()
                c.drawCircle(o, o, (6f + 22f * f) * density, ring)
            }
            if (a > 0f) {
                arrow.reset()
                arrow.moveTo(o, o)
                arrow.lineTo(o, o + 17f * k)
                arrow.lineTo(o + 4.2f * k, o + 13.2f * k)
                arrow.lineTo(o + 7.2f * k, o + 19.6f * k)
                arrow.lineTo(o + 9.8f * k, o + 18.4f * k)
                arrow.lineTo(o + 6.9f * k, o + 12.2f * k)
                arrow.lineTo(o + 12.4f * k, o + 12.1f * k)
                arrow.close()
                fill.alpha = (a * 255).toInt()
                edge.alpha = (a * 230).toInt()
                edge.strokeWidth = 1.6f * density
                c.drawPath(arrow, edge)
                c.drawPath(arrow, fill)
            }
            when {
                rt < dur || (lastWake != 0L && idle >= hideAfterMs && idle < hideAfterMs + 450) -> postInvalidateOnAnimation()
                lastWake != 0L && idle < hideAfterMs -> postInvalidateDelayed(hideAfterMs - idle)
            }
        }
    }
}
