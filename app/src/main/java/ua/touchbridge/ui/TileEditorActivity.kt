package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import ua.touchbridge.core.Act
import ua.touchbridge.core.tr
import ua.touchbridge.ui.Ui.add
import kotlin.math.abs

/**
 * Сетка плиток для редактора. В верхней (на панели): нажатие — убрать, удержание и перетаскивание —
 * поменять порядок. В нижней (доступные): нажатие — добавить.
 */
class TileGridView(ctx: Context, private val active: Boolean) : View(ctx) {
    var items: MutableList<Act> = ArrayList()
        set(v) { field = v; requestLayout(); invalidate() }
    var onTap: (Act) -> Unit = {}
    var onReorder: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 11f * d; textAlign = Paint.Align.CENTER }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icons = HashMap<String, IconDrawable>()
    private val r = RectF()
    private var dragIndex = -1
    private var dragX = 0f
    private var dragY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downIndex = -1
    private val cellH get() = 86 * d
    private val cols: Int get() = (width / (78 * d)).toInt().coerceIn(4, 8)
    private val longPress = Runnable {
        if (downIndex >= 0 && active) {
            dragIndex = downIndex
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            parent?.requestDisallowInterceptTouchEvent(true)
            invalidate()
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val c = (width / (78 * d)).toInt().coerceIn(4, 8)
        val rows = ((items.size + c - 1) / c).coerceAtLeast(1)
        setMeasuredDimension(width, (rows * cellH).toInt())
    }

    private fun indexAt(x: Float, y: Float): Int {
        val cw = width / cols.toFloat()
        val c = (x / cw).toInt().coerceIn(0, cols - 1)
        val row = (y / cellH).toInt().coerceAtLeast(0)
        return row * cols + c
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                downIndex = indexAt(e.x, e.y).takeIf { it < items.size } ?: -1
                if (active) postDelayed(longPress, 380)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragIndex >= 0) {
                    dragX = e.x; dragY = e.y
                    val target = indexAt(e.x, e.y).coerceIn(0, items.size - 1)
                    if (target != dragIndex) {
                        val a = items.removeAt(dragIndex)
                        items.add(target, a)
                        dragIndex = target
                        onReorder()
                    }
                    invalidate()
                } else if (abs(e.x - downX) > 12 * d || abs(e.y - downY) > 12 * d) removeCallbacks(longPress)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragIndex >= 0) { dragIndex = -1; invalidate() }
                else if (downIndex >= 0 && abs(e.x - downX) < 12 * d && abs(e.y - downY) < 12 * d) onTap(items[downIndex])
                downIndex = -1
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); dragIndex = -1; downIndex = -1; invalidate() }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cw = width / cols.toFloat()
        for ((i, a) in items.withIndex()) {
            val col = i % cols
            val row = i / cols
            r.set(col * cw + 4 * d, row * cellH + 4 * d, (col + 1) * cw - 4 * d, (row + 1) * cellH - 4 * d)
            bg.style = Paint.Style.FILL
            bg.color = if (i == dragIndex) C.CARD2 else C.CARD
            c.drawRoundRect(r, 16 * d, 16 * d, bg)
            bg.style = Paint.Style.STROKE
            bg.strokeWidth = 1 * d
            bg.color = if (i == dragIndex) C.ACCENT else C.LINE
            c.drawRoundRect(r, 16 * d, 16 * d, bg)
            val ic = icons.getOrPut(a.icon) { IconDrawable(context, a.icon) }
            ic.color = if (a == Act.VOICE) C.ACCENT else C.TEXT
            ic.background = C.CARD
            val s = (24 * d).toInt()
            val cx = r.centerX()
            val iy = r.top + 28 * d
            ic.setBounds((cx - s / 2).toInt(), (iy - s / 2).toInt(), (cx + s / 2).toInt(), (iy + s / 2).toInt())
            ic.draw(c)
            label.alpha = 220
            c.drawText(TextUtils.ellipsize(a.title, label, r.width() - 6 * d, TextUtils.TruncateAt.END).toString(), cx, r.top + 60 * d, label)
            // значок «−» или «+» в углу
            bg.style = Paint.Style.FILL
            bg.color = if (active) C.BAD else C.OK
            c.drawCircle(r.right - 10 * d, r.top + 10 * d, 7 * d, bg)
            bg.color = C.BG
            bg.strokeWidth = 1.8f * d
            bg.style = Paint.Style.STROKE
            c.drawLine(r.right - 13.5f * d, r.top + 10 * d, r.right - 6.5f * d, r.top + 10 * d, bg)
            if (!active) c.drawLine(r.right - 10 * d, r.top + 6.5f * d, r.right - 10 * d, r.top + 13.5f * d, bg)
        }
    }
}

/** Редактор плиток верхней панели — как плитки в шторке телефона. */
class TileEditorActivity : Base() {
    private lateinit var top: TileGridView
    private lateinit var bottom: TileGridView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = Ui.column(this, 18f)
        col.add(Ui.title(this, tr("Плитки", "Плитки", "Tiles")))
        col.add(Ui.caption(this, tr(
            "Нажмите плитку, чтобы убрать или добавить. Удерживайте и тяните, чтобы поменять порядок. Первые плитки — на первой странице панели.",
            "Натисніть плитку, щоб прибрати або додати. Утримуйте й тягніть, щоб змінити порядок. Перші плитки — на першій сторінці панелі.",
            "Tap a tile to remove or add it. Hold and drag to reorder. The first tiles are on the first page.",
        )), 6f)
        col.add(sectionTitle(tr("На панели", "На панелі", "On the bar")))
        top = TileGridView(this, true)
        col.add(top)
        col.add(sectionTitle(tr("Можно добавить", "Можна додати", "Available")))
        bottom = TileGridView(this, false)
        col.add(bottom)
        col.add(Ui.button(this, tr("Как было по умолчанию", "Як було за замовчуванням", "Reset to default"), "refresh") {
            prefs.tiles = Act.defaultTiles
            load()
        }, 18f)
        col.add(LinearLayout(this), 30f)
        setContentView(Ui.scroll(this, col))
        top.onTap = { a -> prefs.tiles = prefs.tiles - a; load() }
        top.onReorder = { prefs.tiles = top.items.toList() }
        bottom.onTap = { a -> prefs.tiles = prefs.tiles + a; load() }
        load()
    }

    private fun load() {
        val cur = prefs.tiles
        top.items = cur.toMutableList()
        bottom.items = Act.tileChoices.filter { it !in cur }.toMutableList()
    }
}
