package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import ua.touchbridge.core.Act
import ua.touchbridge.core.tr
import ua.touchbridge.ui.Ui.add
import kotlin.math.abs

/**
 * Сетка плиток для редактора. В верхней (на панели): нажатие — убрать, удержание и перетаскивание —
 * поменять порядок. В нижней (доступные): нажатие — добавить. locked — без Pro: порядок не меняется,
 * нажатие уходит в onTap (там — окно Pro).
 */
class TileGridView(ctx: Context, private val active: Boolean) : View(ctx) {
    var items: MutableList<Act> = ArrayList()
        set(v) { field = v; requestLayout(); invalidate() }
    var onTap: (Act) -> Unit = {}
    var onReorder: () -> Unit = {}
    var locked = false
    /** Плитка из Pro (голос, ввод текста), а Pro нет — метка «Pro» в углу. */
    var isLocked: (Act) -> Boolean = { false }
    private val proBadge by lazy { ProBadge(context, C.CARD2) }

    private val d = resources.displayMetrics.density
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 11f * d; textAlign = Paint.Align.CENTER; typeface = Ui.bold }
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
                if (active && !locked) postDelayed(longPress, 380)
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
            if (isLocked(a)) proBadge.draw(c, r.left + 6 * d + proBadge.width / 2, r.top + 6 * d + proBadge.height / 2)
        }
    }
}

/**
 * Редактор плиток — как плитки в шторке телефона. Две панели: верхняя и нижняя (под большим пальцем).
 * Свои плитки — Pro (FreePro.PAD_TILE_SETUP): без Pro редактор виден как есть, но нажатия открывают окно Pro;
 * «Как было по умолчанию» работает и без Pro.
 */
class TileEditorActivity : Base() {
    private lateinit var top: TileGridView
    private lateinit var bottom: TileGridView
    private lateinit var free: TileGridView
    private lateinit var target: LinearLayout
    private var addToBottom = true
    private var locked = false
    /** Pro купили (или закончился пробный), пока редактор открыт, — собрать экран заново. */
    private val proListener: () -> Unit = { if (locked != !ProGate.allowed(FreePro.F.PAD_TILE_SETUP)) recreate() }

    override fun onStart() { super.onStart(); ua.touchbridge.store.Pro.listen(proListener) }
    override fun onStop() { super.onStop(); ua.touchbridge.store.Pro.unlisten(proListener) }

    /** Без Pro — открыть окно Pro и ничего не менять. */
    private fun canEdit(): Boolean = !locked || ProGate.check(this, FreePro.F.PAD_TILE_SETUP)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.migrateTiles()
        locked = !ProGate.allowed(FreePro.F.PAD_TILE_SETUP)
        val col = Ui.column(this)
        col.add(Ui.title(this, tr("Плитки", "Плитки", "Tiles")))
        col.add(Ui.caption(this, tr(
            "Нажмите плитку, чтобы убрать или добавить. Удерживайте и тяните, чтобы поменять порядок. В ряду до 6 плиток.",
            "Натисніть плитку, щоб прибрати або додати. Утримуйте й тягніть, щоб змінити порядок. У ряду до 6 плиток.",
            "Tap a tile to remove or add it. Hold and drag to reorder. Up to 6 tiles per row.",
        )), 6f)
        if (locked) col.add(ProGate.row(this, FreePro.F.PAD_TILE_SETUP, "edit",
            tr("Свои плитки — в Pro", "Свої плитки — у Pro", "Custom tiles are part of Pro"), null, null) {}, 8f)
        col.add(sectionTitle(tr("Верхняя панель", "Верхня панель", "Top bar")))
        top = TileGridView(this, true)
        col.add(top)
        col.add(sectionTitle(tr("Нижняя панель — под большим пальцем", "Нижня панель — під великим пальцем", "Bottom bar — under the thumb")))
        bottom = TileGridView(this, true)
        col.add(bottom)
        col.add(sectionTitle(tr("Можно добавить", "Можна додати", "Available")))
        target = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        col.add(target)
        free = TileGridView(this, false)
        col.add(free, 8f)
        col.add(Ui.button(this, tr("Как было по умолчанию", "Як було за замовчуванням", "Reset to default"), "refresh") {
            prefs.tiles = Act.defaultTiles
            prefs.bottomTiles = Act.defaultBottomTiles
            load()
        }, 18f)
        col.add(LinearLayout(this), 30f)
        setContentView(Ui.scroll(this, col))
        for (g in listOf(top, bottom, free)) { g.locked = locked; g.isLocked = { a -> !ProGate.allowedAct(a) } }
        top.onTap = { a -> if (canEdit()) { prefs.tiles = prefs.tiles - a; load() } }
        top.onReorder = { prefs.tiles = top.items.toList() }
        bottom.onTap = { a -> if (canEdit()) { prefs.bottomTiles = prefs.bottomTiles - a; load() } }
        bottom.onReorder = { prefs.bottomTiles = bottom.items.toList() }
        free.onTap = { a ->
            if (canEdit()) {
                if (addToBottom) prefs.bottomTiles = prefs.bottomTiles + a else prefs.tiles = prefs.tiles + a
                load()
            }
        }
        load()
    }

    /** Куда попадёт добавленная плитка. */
    private fun renderTarget() {
        target.removeAllViews()
        fun chip(label: String, on: Boolean, f: () -> Unit) = target.addView(
            Ui.text(this, label, 14f, if (on) C.BG else C.TEXT, Ui.bold).apply {
                background = Ui.buttonBg(this@TileEditorActivity, on)
                gravity = Gravity.CENTER
                minHeight = dpi(48f)
                setPadding(dpi(16f), dpi(8f), dpi(16f), dpi(8f))
                setOnClickListener { if (canEdit()) f() }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(8f) })
        chip(tr("Добавлять вниз", "Додавати вниз", "Add to bottom"), addToBottom) { addToBottom = true; renderTarget() }
        chip(tr("Добавлять наверх", "Додавати нагору", "Add to top"), !addToBottom) { addToBottom = false; renderTarget() }
    }

    private fun load() {
        val t = prefs.tiles
        val b = prefs.bottomTiles.filter { it !in t }
        top.items = t.toMutableList()
        bottom.items = b.toMutableList()
        free.items = Act.tileChoices.filter { it !in t && it !in b }.toMutableList()
        renderTarget()
    }
}
