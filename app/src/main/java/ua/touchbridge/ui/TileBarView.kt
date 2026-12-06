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
 * Панель плиток: небольшие белые значки с подписями. Таких панелей две — верхняя (редкие действия)
 * и нижняя, под большим пальцем (режимы, навигация, громкость). Набор и порядок настраиваются,
 * как плитки в шторке телефона. В ряду до 6 плиток (на планшете больше); неполный ряд растягивается
 * на всю ширину — кнопки получаются крупнее. Если плиток больше, чем помещается, — листаются
 * страницами (свайп по панели). Долгое нажатие — редактор плиток.
 * compact — один плотный ряд без подписей: строка над зонами в горизонтальном пульте.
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
    var compact = false
        set(v) { if (field != v) { field = v; page = 0; requestLayout(); invalidate() } }
    var isActive: (Act) -> Boolean = { false }
    var isEnabled: (Act) -> Boolean = { true }
    /** Плитка из Pro, а Pro нет: видна приглушённой с меткой «Pro» (нажатие решает экран — окно Pro). */
    var isLocked: (Act) -> Boolean = { false }
    var iconFor: (Act) -> String = { it.icon }
    var onTap: (Act) -> Unit = {}
    var onLong: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private var page = 0
    private val icons = HashMap<String, IconDrawable>()
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 11f * d; textAlign = Paint.Align.CENTER; typeface = Ui.bold }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cell = RectF()
    private val proBadge by lazy { ProBadge(context, C.CARD2) }
    private var pressed = -1
    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    // редактор плиток — по удержанию 1 с (не 0,65): задержал палец на «Назад» — это ещё не редактор
    private val longRunnable = Runnable {
        longFired = true; pressed = -1; invalidate()
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLong()
    }

    private val showLabels: Boolean get() = labels && !compact
    private val rowCount: Int get() = if (compact) 1 else rows
    private val rowH: Float get() = (if (compact) 44f else if (showLabels) 62f else 50f) * d
    private val topPad: Float get() = (if (compact) 1f else 3f) * d
    private val radius: Float get() = (if (compact) 17f else 19f) * d
    private fun colsFor(w: Int): Int = when {
        compact -> (w / (32 * d)).toInt().coerceAtLeast(3)
        w >= 600 * d -> (w / (70 * d)).toInt().coerceIn(6, 10)
        else -> 6
    }
    private val cols: Int get() = colsFor(width)
    private val perPage: Int get() = rowCount * cols
    private val pages: Int get() = if (tiles.isEmpty()) 1 else (tiles.size + perPage - 1) / perPage
    private val dotsH: Float get() = if (pages > 1) 10 * d else 0f

    /** Сколько плиток на текущей странице. */
    private fun onPage(): Int = (tiles.size - page * perPage).coerceIn(0, perPage)

    /** Сколько плиток в ряду r текущей страницы. */
    private fun inRow(r: Int): Int = (onPage() - r * cols).coerceIn(0, cols)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val c = colsFor(w)
        val pp = rowCount * c
        val n = if (tiles.isEmpty()) 1 else (tiles.size + pp - 1) / pp
        val usedRows = if (n > 1) rowCount else ((tiles.size + c - 1) / c).coerceIn(1, rowCount)
        val h = usedRows * rowH + (if (n > 1) 10 * d else 0f) + (if (compact) 2 * d else 6 * d)
        setMeasuredDimension(w, h.toInt())
    }

    private fun icon(name: String) = icons.getOrPut(name) { IconDrawable(context, name) }

    private fun index(x: Float, y: Float): Int {
        val r = ((y - topPad) / rowH).toInt()
        if (y < topPad || r < 0 || r >= rowCount) return -1
        val n = inRow(r)
        if (n == 0) return -1
        val c = (x / (width / n.toFloat())).toInt().coerceIn(0, n - 1)
        return page * perPage + r * cols + c
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; longFired = false
                pressed = index(e.x, e.y)
                postDelayed(longRunnable, 1000)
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

    /** Плитки-режимы рисуются кружками: выбранный — залит белым, остальные — тонким контуром. */
    private fun isMode(a: Act) = a == Act.TIKTOK || a == Act.SPEED

    override fun onDraw(c: Canvas) {
        val dim = if (night) 0.35f else 1f
        val start = page * perPage
        val count = onPage()
        for (k in 0 until count) {
            val i = start + k
            val a = tiles[i]
            val r = k / cols
            val col = k % cols
            val cw = width / inRow(r).toFloat()
            cell.set(col * cw, topPad + r * rowH, (col + 1) * cw, topPad + (r + 1) * rowH)
            val cx = cell.centerX()
            // в плотной строке на узком телефоне кружки сжимаются, чтобы не касаться соседей
            val rr = minOf(radius, cw / 2 - 1.5f * d)
            val iconY = if (compact) cell.centerY() else cell.top + (if (showLabels) 22f else 25f) * d
            val active = isActive(a)
            val enabled = isEnabled(a)
            val locked = isLocked(a)
            val alpha = ((if (enabled) 1f else 0.3f) * (if (locked) 0.55f else 1f) * dim * 255).toInt()
            if (pressed == i) {
                fill.style = Paint.Style.FILL; fill.color = C.CARD2
                c.drawCircle(cx, iconY, rr + 3 * d, fill)
            }
            when {
                active -> {
                    fill.style = Paint.Style.FILL; fill.color = C.TEXT; fill.alpha = alpha
                    c.drawCircle(cx, iconY, rr, fill)
                }
                a == Act.VOICE && !locked -> {
                    fill.style = Paint.Style.STROKE; fill.strokeWidth = 1.6f * d; fill.color = C.ACCENT; fill.alpha = alpha
                    c.drawCircle(cx, iconY, rr, fill)
                }
                isMode(a) -> {
                    fill.style = Paint.Style.STROKE; fill.strokeWidth = 1.3f * d; fill.color = C.DIM; fill.alpha = (alpha * 0.8f).toInt()
                    c.drawCircle(cx, iconY, rr, fill)
                }
            }
            val ic = icon(iconFor(a))
            ic.color = if (active) C.BG else if (a == Act.VOICE && !locked) C.ACCENT else C.TEXT
            ic.background = if (active) C.TEXT else C.BG
            ic.strokeWidth = if (isMode(a) && a != Act.TIKTOK) 2.1f else 1.7f
            ic.alpha = alpha
            val s = ((if (compact) 21 else 22) * d).toInt()
            ic.setBounds((cx - s / 2).toInt(), (iconY - s / 2).toInt(), (cx + s / 2).toInt(), (iconY + s / 2).toInt())
            ic.draw(c)
            if (showLabels) {
                label.alpha = (alpha * 0.8f).toInt()
                // сначала чуть уменьшить шрифт (до 8.5 dp), и только потом обрезать «…»
                val base = label.textSize
                val room = cw - 6 * d
                val w = label.measureText(a.title)
                if (w > room) label.textSize = maxOf(base * room / w, 8.5f * d)
                val t = TextUtils.ellipsize(a.title, label, room, TextUtils.TruncateAt.END).toString()
                c.drawText(t, cx, cell.top + 52 * d, label)
                label.textSize = base
            }
            if (locked) {
                // в плотной строке — под значком (соседи близко), иначе — у правого верхнего края кружка
                if (compact) proBadge.draw(c, cx, iconY + rr - 4 * d, (255 * dim).toInt())
                else proBadge.draw(c, cx + rr * 0.2f + proBadge.width / 2, iconY - rr * 0.8f, (255 * dim).toInt())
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
