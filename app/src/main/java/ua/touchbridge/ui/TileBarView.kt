package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.core.Act
import kotlin.math.abs

/**
 * Верхняя панель плиток («тачбар»): небольшие белые значки с подписями.
 * Набор и порядок настраиваются как плитки в шторке телефона. Если плиток больше, чем помещается, —
 * листаются страницами (свайп по панели влево/вправо). Долгое нажатие — редактор плиток.
 */
class TileBarView(ctx: Context) : View(ctx) {
    var tiles: List<Act> = emptyList()
        set(v) { field = v; page = 0; requestLayout(); invalidate() }
    var rows = 2
        set(v) { field = v.coerceIn(1, 3); requestLayout() }
    var labels = true
        set(v) { field = v; requestLayout() }
    var night = false
        set(v) { field = v; invalidate() }
    var isActive: (Act) -> Boolean = { false }
    var isEnabled: (Act) -> Boolean = { true }
    var iconFor: (Act) -> String = { it.icon }
    var onTap: (Act) -> Unit = {}
    var onLong: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private var page = 0
    private val icons = HashMap<String, IconDrawable>()
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 10.5f * d; textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cell = RectF()
    private var pressed = -1
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var longFired = false
    private val longRunnable = Runnable { longFired = true; pressed = -1; invalidate(); onLong() }

    private val rowH: Float get() = (if (labels) 62f else 50f) * d
    private val cols: Int get() = (width / (66 * d)).toInt().coerceIn(4, 8)
    private val perPage: Int get() = rows * cols
    private val pages: Int get() = if (tiles.isEmpty()) 1 else (tiles.size + perPage - 1) / perPage
    private val dotsH: Float get() = if (pages > 1) 10 * d else 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val c = (w / (66 * d)).toInt().coerceIn(4, 8)
        val pp = rows * c
        val n = if (tiles.isEmpty()) 1 else (tiles.size + pp - 1) / pp
        val usedRows = if (n > 1) rows else ((tiles.size + c - 1) / c).coerceIn(1, rows)
        val h = usedRows * rowH + (if (n > 1) 10 * d else 0f) + 6 * d
        setMeasuredDimension(w, h.toInt())
    }

    private fun icon(name: String) = icons.getOrPut(name) { IconDrawable(context, name) }

    private fun index(x: Float, y: Float): Int {
        val cw = width / cols.toFloat()
        val c = (x / cw).toInt().coerceIn(0, cols - 1)
        val r = ((y - 3 * d) / rowH).toInt()
        if (r < 0 || r >= rows) return -1
        val i = page * perPage + r * cols + c
        return if (i < tiles.size) i else -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downT = e.eventTime; longFired = false
                pressed = index(e.x, e.y)
                postDelayed(longRunnable, 650)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) > 16 * d || abs(e.y - downY) > 16 * d) {
                removeCallbacks(longRunnable)
                if (pressed != -1) { pressed = -1; invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                val dx = e.x - downX
                if (!longFired) {
                    if (abs(dx) > 40 * d && abs(dx) > abs(e.y - downY) && pages > 1) {
                        page = (page + if (dx < 0) 1 else -1).coerceIn(0, pages - 1)
                    } else {
                        val i = index(e.x, e.y)
                        if (i >= 0 && i == pressed && isEnabled(tiles[i])) {
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            onTap(tiles[i])
                        }
                    }
                }
                pressed = -1
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longRunnable); pressed = -1; invalidate() }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cw = width / cols.toFloat()
        val dim = if (night) 0.35f else 1f
        val start = page * perPage
        for (k in 0 until perPage) {
            val i = start + k
            if (i >= tiles.size) break
            val a = tiles[i]
            val r = k / cols
            val col = k % cols
            cell.set(col * cw, 3 * d + r * rowH, (col + 1) * cw, 3 * d + (r + 1) * rowH)
            val cx = cell.centerX()
            val iconY = cell.top + (if (labels) 22f else 25f) * d
            val active = isActive(a)
            val enabled = isEnabled(a)
            val alpha = ((if (enabled) 1f else 0.3f) * dim * 255).toInt()
            // подложка: нажата — серая, включённый переключатель — белая, голос — с голубым кольцом
            if (pressed == i) {
                fill.style = Paint.Style.FILL; fill.color = C.CARD2
                c.drawCircle(cx, iconY, 21 * d, fill)
            }
            if (active) {
                fill.style = Paint.Style.FILL; fill.color = C.TEXT; fill.alpha = alpha
                c.drawCircle(cx, iconY, 19 * d, fill)
            } else if (a == Act.VOICE) {
                fill.style = Paint.Style.STROKE; fill.strokeWidth = 1.6f * d; fill.color = C.ACCENT; fill.alpha = alpha
                c.drawCircle(cx, iconY, 19 * d, fill)
            }
            val ic = icon(iconFor(a))
            ic.color = if (active) C.BG else if (a == Act.VOICE) C.ACCENT else C.TEXT
            ic.background = if (active) C.TEXT else C.BG
            ic.alpha = alpha
            val s = (22 * d).toInt()
            ic.setBounds((cx - s / 2).toInt(), (iconY - s / 2).toInt(), (cx + s / 2).toInt(), (iconY + s / 2).toInt())
            ic.draw(c)
            if (labels) {
                label.alpha = (alpha * 0.8f).toInt()
                val t = TextUtils.ellipsize(a.title, label, cw - 6 * d, TextUtils.TruncateAt.END).toString()
                c.drawText(t, cx, cell.top + 52 * d, label)
            }
        }
        if (pages > 1) {
            val y = height - dotsH / 2 - 2 * d
            val total = (pages - 1) * 12 * d
            for (p in 0 until pages) {
                dot.color = if (p == page) C.TEXT else C.FAINT
                dot.alpha = (255 * dim).toInt()
                c.drawCircle(width / 2f - total / 2 + p * 12 * d, y, 2.6f * d, dot)
            }
        }
    }
}
