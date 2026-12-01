package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Кнопка правого верхнего угла пульта (1.1.11): 👁 «скрыть / показать» и ☀ «тусклый экран». Видна всегда —
 * и в скрытом режиме, где всё остальное исчезает: тогда она рисуется отдельно на чёрном, белым значком
 * в тонком кольце (её должно быть видно на погашенной картинке), раз в минуту чуть сдвигается, чтобы
 * не выжигать экран.
 *
 * Срабатывает только чистое нажатие: палец не увели дальше 12 dp, не дольше 0,7 с и guard() разрешает
 * (в скрытом режиме — не вторым пальцем во время жеста на панели).
 */
class CornerButton(ctx: Context) : View(ctx) {
    var icon = "eye_off"
        set(v) { field = v; invalidate() }
    /** Включено (например, экран уже тусклый) — значок в залитом круге. */
    var on = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var stealth = false
        set(v) { field = v; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    /** Точка «связи нет» (только в скрытом режиме): 0 — связь есть, 1 — переподключаюсь, 2 — нет. */
    var alert = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var guard: () -> Boolean = { true }
    var onPress: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icons = HashMap<String, IconDrawable>()
    private var pressed = false
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L

    override fun onDraw(c: Canvas) {
        val shift = if (stealth) {
            val minute = SystemClock.uptimeMillis() / 60_000L
            floatArrayOf(((minute % 3) - 1) * 1.5f * d, (((minute / 3) % 3) - 1) * 1.5f * d)
        } else floatArrayOf(0f, 0f)
        val cx = width / 2f + shift[0]
        val cy = height / 2f + shift[1]
        // зона нажатия — вся кнопка (88 dp), а рисуем аккуратный круг 52 dp: кнопку видно, но она не «кричит»
        val r = minOf(minOf(width, height) / 2f - 3 * d, if (stealth) Float.MAX_VALUE else 26 * d)
        val a = when { stealth -> 1f; night -> 0.35f; else -> 1f }
        if (on) {
            fill.color = C.TEXT; fill.alpha = (if (stealth) 200 else 255 * a).toInt()
            c.drawCircle(cx, cy, r, fill)
        } else {
            ring.color = C.TEXT; ring.alpha = if (stealth) 150 else ((if (pressed) 110 else 64) * a).toInt()
            c.drawCircle(cx, cy, r, ring)
        }
        if (pressed) { fill.color = C.TEXT; fill.alpha = 40; c.drawCircle(cx, cy, r, fill) }
        val dr = icons.getOrPut(icon) { IconDrawable(context, icon) }
        dr.color = if (on) C.BG else if (stealth) C.TEXT else C.DIM
        dr.alpha = (if (stealth && !on) 215 else 255 * a).toInt()
        val h = if (stealth) r * 0.62f else 14 * d
        dr.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
        dr.draw(c)
        if (stealth && alert != 0) {
            fill.color = if (alert == 1) C.WARN else C.BAD
            fill.alpha = 220
            c.drawCircle(cx + r * 0.72f, cy - r * 0.72f, 3.4f * d, fill)
        }
        if (stealth) postInvalidateDelayed(60_000L)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = true; downX = e.x; downY = e.y; downT = e.eventTime; invalidate() }
            MotionEvent.ACTION_MOVE -> if (pressed && hypot(e.x - downX, e.y - downY) > 12 * d) { pressed = false; invalidate() }
            MotionEvent.ACTION_UP -> {
                val ok = pressed && e.eventTime - downT <= 700 && guard()
                pressed = false; invalidate()
                if (ok) { onPress?.invoke() }
            }
            MotionEvent.ACTION_CANCEL -> { pressed = false; invalidate() }
        }
        return true
    }
}
