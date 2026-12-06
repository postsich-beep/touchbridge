package ua.touchbridge.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import kotlin.math.hypot

/**
 * Знак Too-Touch внутри приложения — без плитки, на тёмном фоне: синий квадрат — телефон (тачскрин),
 * оранжевый — монитор, между ними дуга из белых точек — связь. Тот же рисунок, что и значок приложения.
 *  · SEARCH — ждём подключения: точки бегут по дуге 3 с к монитору и 3 с обратно, по кругу;
 *  · IDLE, LINKED — точки стоят;
 *  · OFFLINE — знак приглушён (Bluetooth выключен, ошибка).
 * Системная настройка «Убрать анимации» (масштаб анимации 0) — точки стоят всегда.
 */
class LogoView(ctx: Context) : View(ctx) {
    enum class Mode { IDLE, SEARCH, LINKED, OFFLINE }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; invalidate() }

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = LogoMark.DOT
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val box = RectF()
    private val a = FloatArray(2)
    private val b = FloatArray(2)
    private val start = SystemClock.uptimeMillis()
    /** Анимации в системе включены (проверяем при показе, а не в каждом кадре). */
    private var motion = true

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 100f
        if (s <= 0f) return
        canvas.save()
        canvas.translate((width - 100f * s) / 2f, (height - 100f * s) / 2f)
        canvas.scale(s, s)
        val off = mode == Mode.OFFLINE
        val run = mode == Mode.SEARCH && motion
        val shift = if (run) LogoMark.shift(SystemClock.uptimeMillis() - start) else 0f

        // дуга из точек: каждая точка — короткий штрих с круглыми концами, как в макете
        dot.color = if (off) C.FAINT else C.TEXT
        LogoMark.forEachDash(shift) { from, to ->
            LogoMark.point(from, a)
            LogoMark.point(to, b)
            if (hypot(b[0] - a[0], b[1] - a[1]) < 0.01f) {
                fill.color = dot.color
                canvas.drawCircle(a[0], a[1], LogoMark.DOT / 2f, fill)
            } else canvas.drawLine(a[0], a[1], b[0], b[1], dot)
        }

        // квадраты: тачскрин и монитор
        val alpha = if (off) 90 else 255
        square(canvas, LogoMark.PHONE_X, BLUE, alpha)
        square(canvas, LogoMark.SCREEN_X, ORANGE, alpha)
        canvas.restore()
        if (run && isShown) postInvalidateOnAnimation()
    }

    private fun square(canvas: Canvas, x: Float, color: Int, alpha: Int) {
        fill.color = color
        fill.alpha = alpha
        box.set(x, LogoMark.SQ_Y, x + LogoMark.SQ, LogoMark.SQ_Y + LogoMark.SQ)
        canvas.drawRoundRect(box, LogoMark.SQ_R, LogoMark.SQ_R, fill)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        motion = animationsOn(context)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) { motion = animationsOn(context); invalidate() }
    }

    companion object {
        const val BLUE = 0xFF2F6BFF.toInt()
        const val ORANGE = 0xFFFF7A3D.toInt()

        /** Системная настройка «Убрать анимации» / масштаб длительности анимации 0 — знак не двигается. */
        fun animationsOn(ctx: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
            else try {
                Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            } catch (_: Exception) { true }
    }
}

/**
 * Геометрия знака в квадрате 100×100 (как в макете и в tools/logo.py), без зависимостей от Android —
 * проверяется тестами. Дуга — кривая (30,50) (38,22) (62,22) (70,50); точки — узор «штрих 0.5, пусто 8»
 * толщиной 3.5 с круглыми концами. Анимация — сдвиг узора вдоль дуги на 34 (четыре шага) за 3 с и обратно.
 */
object LogoMark {
    const val DOT = 3.5f
    const val DASH = 0.5f
    const val STEP = 8.5f
    const val TRAVEL = 34f
    const val HALF_MS = 3000L
    const val SQ = 22f
    const val SQ_R = 4f
    const val SQ_Y = 53f
    const val PHONE_X = 19f
    const val SCREEN_X = 59f

    private const val N = 128
    private val xs = FloatArray(N + 1)
    private val ys = FloatArray(N + 1)
    private val acc = FloatArray(N + 1)

    init {
        for (i in 0..N) {
            val t = i.toFloat() / N
            val u = 1 - t
            xs[i] = u * u * u * 30f + 3 * u * u * t * 38f + 3 * u * t * t * 62f + t * t * t * 70f
            ys[i] = u * u * u * 50f + 3 * u * u * t * 22f + 3 * u * t * t * 22f + t * t * t * 50f
            if (i > 0) acc[i] = acc[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        }
    }

    /** Длина дуги. */
    val length: Float get() = acc[N]

    /** Точка дуги на расстоянии [s] от начала (у синего квадрата) → out[0], out[1]. */
    fun point(s: Float, out: FloatArray) {
        val d = s.coerceIn(0f, acc[N])
        var lo = 0
        var hi = N
        while (hi - lo > 1) {
            val m = (lo + hi) ushr 1
            if (acc[m] <= d) lo = m else hi = m
        }
        val seg = acc[hi] - acc[lo]
        val f = if (seg > 0f) (d - acc[lo]) / seg else 0f
        out[0] = xs[lo] + (xs[hi] - xs[lo]) * f
        out[1] = ys[lo] + (ys[hi] - ys[lo]) * f
    }

    /** Сдвиг узора через [ms] после начала: 0 → 34 за 3 с (к монитору), затем обратно, по кругу. */
    fun shift(ms: Long): Float {
        val period = 2 * HALF_MS
        val t = ((ms % period) + period) % period
        val p = if (t <= HALF_MS) t.toFloat() / HALF_MS else (period - t).toFloat() / HALF_MS
        return TRAVEL * p
    }

    /** Штрихи узора, попавшие на дугу при сдвиге [shift]: начало и конец каждого (как обрезает браузер). */
    inline fun forEachDash(shift: Float, f: (Float, Float) -> Unit) {
        val len = length
        var a = shift % STEP - STEP
        while (a <= len) {
            val lo = maxOf(a, 0f)
            val hi = minOf(a + DASH, len)
            if (hi >= lo) f(lo, hi)
            a += STEP
        }
    }
}
