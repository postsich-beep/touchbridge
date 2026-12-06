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
 * Знак Too-Touch внутри приложения — без плитки, на тёмном фоне: синяя буква T из квадратиков — телефон
 * (тачскрин), оранжевая — монитор, между ними дуга из белых точек — связь. Тот же рисунок, что и значок приложения.
 *  · SEARCH — ждём подключения: точки бегут по дуге 3 с к монитору и 3 с обратно, по кругу;
 *  · FLOW (1.7) — компьютер уже подключается: точки ровно текут от телефона к монитору, пока не подключится;
 *  · IDLE, LINKED — точки стоят;
 *  · OFFLINE — знак приглушён (Bluetooth выключен, ошибка).
 * Системная настройка «Убрать анимации» (масштаб анимации 0) — точки стоят всегда.
 */
class LogoView(ctx: Context) : View(ctx) {
    enum class Mode { IDLE, SEARCH, FLOW, LINKED, OFFLINE }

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
        val run = (mode == Mode.SEARCH || mode == Mode.FLOW) && motion
        val t = SystemClock.uptimeMillis() - start
        val shift = if (!run) 0f else if (mode == Mode.FLOW) LogoMark.flow(t) else LogoMark.shift(t)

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

        // буквы T из квадратиков: синяя — тачскрин (Too), оранжевая — монитор (Touch)
        val alpha = if (off) 90 else 255
        letter(canvas, LogoMark.PHONE_X, BLUE, alpha)
        letter(canvas, LogoMark.SCREEN_X, ORANGE, alpha)
        canvas.restore()
        if (run && isShown) postInvalidateOnAnimation()
    }

    private fun letter(canvas: Canvas, x: Float, color: Int, alpha: Int) {
        fill.color = color
        fill.alpha = alpha
        val c = LogoMark.CELLS
        var i = 0
        while (i < c.size) {
            val l = x + c[i] * LogoMark.PITCH
            val t = LogoMark.T_Y + c[i + 1] * LogoMark.PITCH
            box.set(l, t, l + LogoMark.CELL, t + LogoMark.CELL)
            canvas.drawRoundRect(box, LogoMark.CELL_R, LogoMark.CELL_R, fill)
            i += 2
        }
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
 * проверяется тестами. Дуга — кривая (29.25,44) (37,18) (63,18) (71.25,44) от середины синей T к середине
 * оранжевой; точки — узор «штрих 0.5, пусто 8» толщиной 3.5 с круглыми концами. Буквы T — из квадратиков
 * 8.5×8.5 с шагом 10: три сверху (верх на y=50) и две под средним. Анимация — сдвиг узора вдоль дуги
 * на 34 (четыре шага) за 3 с и обратно.
 */
object LogoMark {
    const val DOT = 3.5f
    const val DASH = 0.5f
    const val STEP = 8.5f
    const val TRAVEL = 34f
    const val HALF_MS = 3000L
    const val CELL = 8.5f
    const val CELL_R = 2f
    const val PITCH = 10f
    const val T_Y = 50f
    const val PHONE_X = 15f
    const val SCREEN_X = 57f
    /** Клетки буквы T парами (столбец, строка): три сверху и две под средней. */
    val CELLS = intArrayOf(0, 0, 1, 0, 2, 0, 1, 1, 1, 2)

    private const val X0 = 29.25f
    private const val Y0 = 44f
    private const val X1 = 37f
    private const val Y1 = 18f
    private const val X2 = 63f
    private const val Y2 = 18f
    private const val X3 = 71.25f
    private const val Y3 = 44f

    private const val N = 128
    private val xs = FloatArray(N + 1)
    private val ys = FloatArray(N + 1)
    private val acc = FloatArray(N + 1)

    init {
        for (i in 0..N) {
            val t = i.toFloat() / N
            val u = 1 - t
            xs[i] = u * u * u * X0 + 3 * u * u * t * X1 + 3 * u * t * t * X2 + t * t * t * X3
            ys[i] = u * u * u * Y0 + 3 * u * u * t * Y1 + 3 * u * t * t * Y2 + t * t * t * Y3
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

    /** Поток (1.7): узор сдвигается на шаг точек за [FLOW_STEP_MS] — точки ровно текут к монитору, без рывка на повторе. */
    const val FLOW_STEP_MS = 600L

    fun flow(ms: Long): Float {
        val t = ((ms % FLOW_STEP_MS) + FLOW_STEP_MS) % FLOW_STEP_MS
        return STEP * t / FLOW_STEP_MS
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
