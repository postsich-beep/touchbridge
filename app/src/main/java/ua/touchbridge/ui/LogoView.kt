package ua.touchbridge.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * Логотип TouchBridge: буквы T и B — опоры подвесного моста, по тросу бежит «пакет» данных.
 * Тот же рисунок, что и значок приложения, только живой:
 *  · IDLE — пакет неспешно ходит от T к B и обратно;
 *  · SEARCH — два пакета бегут навстречу, трос мерцает (идёт поиск);
 *  · LINKED — трос светится ровно, пакет «дышит» в центре (связь есть);
 *  · OFFLINE — мост серый (нет связи).
 */
class LogoView(ctx: Context) : View(ctx) {
    enum class Mode { IDLE, SEARCH, LINKED, OFFLINE }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; invalidate() }

    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = C.TEXT
    }
    private val cyan = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = C.ACCENT
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val letters = IconDrawable.toPath(SvgPath.parse(
        "M19,37 H47 M33,37 V91 M83,91 V37 H92 a9.5,9.5 0 0 1 0,19 H83 M83,56 H93.5 a17.5,17.5 0 0 1 0,35 H83"))
    private val cable = Path().apply { moveTo(33f, 37f); quadTo(58f, 76f, 83f, 37f) }
    private val measure = PathMeasure(cable, false)
    private val pos = FloatArray(2)
    private val start = SystemClock.uptimeMillis()

    private fun cableY(x: Float): Float { val t = (x - 33f) / 50f; return 37f + 78f * t * (1 - t) }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 120f
        canvas.save()
        canvas.translate((width - 120f * s) / 2f, (height - 120f * s) / 2f)
        canvas.scale(s, s)
        val t = (SystemClock.uptimeMillis() - start) / 1000.0
        val gray = mode == Mode.OFFLINE
        val bridge = if (gray) C.FAINT else C.ACCENT

        // настил и подвесы
        cyan.color = bridge
        cyan.alpha = 255
        cyan.strokeWidth = 4f
        canvas.drawLine(20f, 77f, 100f, 77f, cyan)
        cyan.strokeWidth = 2f
        cyan.alpha = 140
        for (x in floatArrayOf(45.5f, 58f, 70.5f)) canvas.drawLine(x, cableY(x) + 1.5f, x, 77f, cyan)

        // трос: при поиске мерцает
        cyan.strokeWidth = 3f
        cyan.alpha = when (mode) {
            Mode.SEARCH -> (170 + 85 * sin(t * 2 * PI * 1.2)).toInt().coerceIn(60, 255)
            else -> 255
        }
        canvas.drawPath(cable, cyan)

        // буквы
        white.strokeWidth = 8.5f
        white.color = if (gray) C.DIM else C.TEXT
        canvas.drawPath(letters, white)

        // пакет
        val len = measure.length
        dot.color = if (gray) C.DIM else C.TEXT
        when (mode) {
            Mode.IDLE -> drawDot(canvas, len * pingPong(t / 2.6), 3.6f)
            Mode.SEARCH -> {
                val p = (t / 1.1) % 1.0
                drawDot(canvas, len * p.toFloat(), 3.4f)
                drawDot(canvas, len * (1f - p.toFloat()), 3.4f)
            }
            Mode.LINKED -> {
                val r = 3.6f + 1.2f * sin(t * 2 * PI / 1.8).toFloat()
                dot.alpha = 70
                drawDot(canvas, len / 2f, r + 4f)
                dot.alpha = 255
                drawDot(canvas, len / 2f, 3.6f)
            }
            Mode.OFFLINE -> drawDot(canvas, len / 2f, 3.2f)
        }
        canvas.restore()
        if (mode != Mode.OFFLINE && isShown) postInvalidateOnAnimation()
    }

    private fun drawDot(c: Canvas, at: Float, r: Float) {
        measure.getPosTan(at.coerceIn(0f, measure.length), pos, null)
        c.drawCircle(pos[0], pos[1], r, dot)
    }

    /** 0→1→0 с плавным разгоном и торможением. */
    private fun pingPong(x: Double): Float {
        val f = x % 2.0
        val lin = if (f < 1) f else 2 - f
        return (0.5 - 0.5 * kotlin.math.cos(lin * PI)).toFloat()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) invalidate()
    }
}
