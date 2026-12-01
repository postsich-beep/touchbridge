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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.tr
import ua.touchbridge.ui.C
import ua.touchbridge.ui.LogoView
import ua.touchbridge.ui.Ui
import ua.touchbridge.ui.dpi
import kotlin.math.abs
import kotlin.math.exp

/**
 * Всё, что служба рисует поверх других приложений:
 *  · курсор (белая стрелка с тёмной обводкой) и кольцо в месте нажатия;
 *  · «призрак пальца» — полупрозрачный кружок там, где сейчас виртуальный палец (свайпы, прокрутка);
 *  · крупный код сопряжения;
 *  · невидимое окно, которое не даёт экрану гаснуть, пока подключена тач-панель.
 *
 * Плавность. Курсор живёт в одном прозрачном слое на весь экран и двигается свойством translation —
 * это делает графический поток, без обращений к системе на каждый кадр (раньше окно курсора
 * переставлялось через WindowManager, отсюда были рывки). Команды с тач-панели приходят по сети
 * неровно, пачками, поэтому показанная стрелка каждый кадр экрана плавно догоняет настоящую позицию
 * (экспоненциальное сглаживание, по умолчанию ~32 мс). Нажатия идут в настоящую позицию, не в показанную.
 *
 * Окна типа TYPE_ACCESSIBILITY_OVERLAY не требуют разрешения «поверх других окон» и пропускают касания.
 */
class Overlay(private val svc: AccessibilityService) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = svc.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private var layer: FrameLayout? = null
    private var cursor: CursorView? = null
    private var finger: FingerView? = null
    private var codeView: View? = null
    private var badgeView: View? = null
    private val hideBadge = Runnable { removeBadge() }
    private var awake: View? = null
    private val origin = IntArray(2)

    // настоящая позиция (куда придут нажатия) и показанная (догоняет плавно)
    private var tx = 0f
    private var ty = 0f
    private var sx = 0f
    private var sy = 0f
    private var fingerTx = 0f
    private var fingerTy = 0f
    private var fingerSx = 0f
    private var fingerSy = 0f
    private var fingerDown = false
    private var running = false
    private var lastFrameNs = 0L

    var sizeLevel = 1
    var hideAfterMs = 5000L
    var showTouches = true
    /** Постоянная сглаживания, мс. 0 — без сглаживания. */
    var smoothMs = 32f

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
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0 // слой на весь экран, включая полосы состояния и навигации
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private val cursorBox: Int get() = (64 * density).toInt()
    private val fingerBox: Int get() = (72 * density).toInt()

    private fun ensureLayer(): Boolean {
        if (layer != null) return true
        return try {
            val root = FrameLayout(svc)
            val f = FingerView(svc)
            val c = CursorView(svc)
            root.addView(f, FrameLayout.LayoutParams(fingerBox, fingerBox))
            root.addView(c, FrameLayout.LayoutParams(cursorBox, cursorBox))
            f.alpha = 0f
            root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.getLocationOnScreen(origin); place() }
            wm.addView(root, baseLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
            layer = root
            cursor = c
            finger = f
            sx = tx; sy = ty
            true
        } catch (_: Exception) { false }
    }

    private val hideLayer = Runnable {
        // пока ничего не показываем, слой убираем совсем: не мешает системе и не тратит батарею
        if (!fingerDown) layer?.visibility = View.GONE
    }

    private fun touchLayer() {
        layer?.let { if (it.visibility != View.VISIBLE) it.visibility = View.VISIBLE }
        main.removeCallbacks(hideLayer)
        main.postDelayed(hideLayer, hideAfterMs + 900)
    }

    private fun place() {
        cursor?.let {
            it.translationX = sx - origin[0] - cursorBox / 2f
            it.translationY = sy - origin[1] - cursorBox / 2f
        }
        finger?.let {
            it.translationX = fingerSx - origin[0] - fingerBox / 2f
            it.translationY = fingerSy - origin[1] - fingerBox / 2f
        }
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val dt = if (lastFrameNs == 0L) 16f else ((now - lastFrameNs) / 1_000_000f).coerceIn(1f, 50f)
            lastFrameNs = now
            val a = if (smoothMs <= 0f) 1f else 1f - exp(-dt / smoothMs)
            sx += (tx - sx) * a
            sy += (ty - sy) * a
            fingerSx += (fingerTx - fingerSx) * a
            fingerSy += (fingerTy - fingerSy) * a
            val settled = abs(tx - sx) < 0.3f && abs(ty - sy) < 0.3f &&
                abs(fingerTx - fingerSx) < 0.3f && abs(fingerTy - fingerSy) < 0.3f
            if (settled) { sx = tx; sy = ty; fingerSx = fingerTx; fingerSy = fingerTy }
            place()
            if (settled) { running = false; lastFrameNs = 0L }
            else Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun animate() {
        if (running) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    /** Поставить курсор в точку (пиксели экрана) и показать его. */
    fun moveCursor(x: Float, y: Float) {
        tx = x; ty = y
        if (!ensureLayer()) return
        touchLayer()
        cursor?.wake()
        animate()
    }

    /** Кольцо на месте нажатия — видно издалека, что нажатие произошло. */
    fun ripple(long: Boolean = false) {
        if (!showTouches || !ensureLayer()) return
        touchLayer()
        cursor?.ripple(long)
    }

    /** «Призрак пальца»: где сейчас виртуальный палец. down=false — палец отпущен. */
    fun finger(x: Float, y: Float, down: Boolean) {
        if (!showTouches || !ensureLayer()) return
        fingerTx = x; fingerTy = y
        val f = finger ?: return
        if (down) {
            if (!fingerDown) { fingerSx = x; fingerSy = y; place() }
            fingerDown = true
            touchLayer()
            f.animate().cancel()
            f.alpha = 1f
            animate()
        } else if (fingerDown) {
            fingerDown = false
            f.animate().alpha(0f).setDuration(220).start()
            touchLayer()
        }
    }

    fun hideCursor() {
        cursor?.sleep()
        finger?.alpha = 0f
        fingerDown = false
    }

    fun removeCursor() {
        main.removeCallbacks(hideLayer)
        layer?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        layer = null
        cursor = null
        finger = null
        running = false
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
                text = Crypto.pretty(code)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 56f)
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

    /** Пульт сменил режим: крупный значок режима на секунду, чтобы было видно с расстояния. */
    fun badge(text: String) {
        removeBadge()
        try {
            val ctx = svc
            val v = TextView(ctx).apply {
                this.text = text
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
                typeface = Ui.bold
                gravity = Gravity.CENTER
                background = Ui.rounded(0xCC000000.toInt(), 26f, ctx, C.ACCENT, 2f)
                setPadding(ctx.dpi(26f), ctx.dpi(10f), ctx.dpi(26f), ctx.dpi(12f))
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = ctx.dpi(96f) }
            wm.addView(v, lp)
            badgeView = v
            main.postDelayed(hideBadge, 1100)
        } catch (_: Exception) {}
    }

    private fun removeBadge() {
        main.removeCallbacks(hideBadge)
        badgeView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        badgeView = null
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
                val lp = WindowManager.LayoutParams(
                    1, 1, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT,
                ).apply { gravity = Gravity.TOP or Gravity.START }
                wm.addView(v, lp)
                awake = v
            } catch (_: Exception) {}
        } else if (!on && awake != null) {
            try { wm.removeView(awake) } catch (_: Exception) {}
            awake = null
        }
    }

    /**
     * «Тусклый экран» (1.1.11): поверх всего — чёрный полупрозрачный слой, а подсветка на минимум, пока он
     * виден (screenBrightness окна). Касания и жесты проходят насквозь. Слой спецвозможностей — доверенный,
     * поэтому Android 12+ не блокирует касания сквозь него.
     */
    private var dimView: View? = null

    val dimmed: Boolean get() = dimView != null

    fun dim(on: Boolean) {
        if (on && dimView == null) {
            try {
                val v = View(svc).apply { setBackgroundColor(Color.BLACK); alpha = 0.72f }
                val lp = baseLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT).apply {
                    screenBrightness = 0.01f
                }
                wm.addView(v, lp)
                dimView = v
            } catch (_: Exception) {}
        } else if (!on && dimView != null) {
            try { wm.removeView(dimView) } catch (_: Exception) {}
            dimView = null
        }
    }

    fun release() {
        removeCursor()
        hideCode()
        removeBadge()
        keepAwake(false)
        dim(false)
    }

    /** Курсор: остриё стрелки — в центре квадрата 64×64 dp, вокруг место для кольца нажатия. */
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
            val was = lastWake
            lastWake = SystemClock.uptimeMillis()
            // перерисовываем, только если курсор был спрятан или гас — само движение перерисовки не требует
            if (was == 0L || lastWake - was > hideAfterMs - 200) invalidate()
        }

        fun sleep() { lastWake = 0L; invalidate() }

        fun ripple(long: Boolean) {
            rippleAt = SystemClock.uptimeMillis()
            rippleLong = long
            lastWake = rippleAt
            invalidate()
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
                // движение не перерисовывает курсор, поэтому проверяем «не пора ли гаснуть» по таймеру
                lastWake != 0L && idle < hideAfterMs -> postInvalidateDelayed(hideAfterMs - idle + 10)
            }
        }
    }

    /** Призрак пальца: мягкий полупрозрачный кружок с кольцом. */
    private inner class FingerView(ctx: Context) : View(ctx) {
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; style = Paint.Style.FILL }
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f * density
        }
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000; style = Paint.Style.STROKE; strokeWidth = 1f * density
        }

        override fun onDraw(c: Canvas) {
            val o = width / 2f
            val r = 20f * density
            c.drawCircle(o, o, r, disc)
            c.drawCircle(o, o, r, rim)
            c.drawCircle(o, o, r + 1.5f * density, shade)
        }
    }
}
