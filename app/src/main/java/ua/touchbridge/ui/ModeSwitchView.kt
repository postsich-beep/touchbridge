package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.core.tr
import kotlin.math.hypot

/**
 * Постоянный переключатель пульта: режимы ① Экран, ② Мышь, ③ Лента, ④ Голос (1.9) и (горизонтально) ◫ две зоны, а за
 * небольшим зазором — кнопка-действие без круга ⟳ «Поворот» (👁 и ☀ с 1.1.11 — в правом верхнем углу).
 * Не плитка: его нельзя случайно убрать в редакторе. Вертикально — ряд под панелью, горизонтально —
 * колонка у левого края, под большим пальцем; подписи есть в обоих положениях. Активный режим — залитый
 * белый круг.
 *
 * Скрытый экран (stealth): рисуется и нажимается только 👁 — тусклым значком на том же месте; точка рядом
 * значит «связи нет» (янтарная — переподключаюсь, красная — не подключено).
 */
class ModeSwitchView(ctx: Context) : View(ctx) {
    /** icon — значок из IconSet вместо знака; action — кнопка, а не режим (без круга, за зазором). */
    class Item(val id: String, val mark: String, val label: String, val icon: String? = null, val action: Boolean = false)

    var vertical = false
        set(v) { field = v; requestLayout(); invalidate() }
    var items: List<Item> = emptyList()
        set(v) { field = v; requestLayout(); invalidate() }
    var current = ""
        set(v) { field = v; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    var stealth = false
        set(v) { field = v; pressed = -1; invalidate() }
    /** Связь в скрытом режиме: 0 — есть, 1 — переподключаюсь, 2 — нет. */
    var alert = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var onPick: ((String) -> Unit)? = null
    /** Можно ли сейчас нажать «показать» в скрытом режиме (не когда палец на поверхности). */
    var canReveal: () -> Boolean = { true }
    /** Режим только в Pro (08.12): кружок приглушён, рядом метка «Pro»; нажатие всё равно уходит в onPick. */
    var isLocked: (String) -> Boolean = { false }
    private val proBadge by lazy { ProBadge(context, C.BG) }

    private val d = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.bold }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.regular }
    private val cell = RectF()
    private var pressed = -1
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private val icons = HashMap<String, IconDrawable>()

    private val radius: Float get() = (if (vertical) 15f else 18f) * d
    /** 11 sp с учётом размера шрифта в настройках телефона. */
    private val labelPx: Float get() = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    /** Длина ячейки вдоль ряда/колонки; кнопки-действия короче, перед ними зазор. */
    private fun lenOf(it: Item): Float = (if (vertical) (if (it.action) 50f else 56f) else (if (it.action) 64f else 74f)) * d
    private val gap: Float get() = 10f * d

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (vertical) {
            setMeasuredDimension((62 * d).toInt(), View.getDefaultSize(suggestedMinimumHeight, heightMeasureSpec))
        } else {
            setMeasuredDimension(View.getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (58 * d).toInt())
        }
    }

    /** Масштаб, если всё не помещается (низкий экран): ячейки сжимаются, подписи — только если есть место. */
    private fun scale(): Float {
        var total = 0f
        var prevAction = false
        for ((i, it) in items.withIndex()) {
            if (i > 0 && it.action && !prevAction) total += gap
            total += lenOf(it)
            prevAction = it.action
        }
        val room = (if (vertical) height else width).toFloat()
        return if (total <= 0f || total <= room) 1f else room / total
    }

    /** Ячейки стоят плотной группой посередине стороны. */
    private fun cellAt(i: Int): RectF {
        val k = scale()
        var total = 0f
        var pos = 0f
        var prevAction = false
        for ((j, it) in items.withIndex()) {
            if (j > 0 && it.action && !prevAction) total += gap * k
            if (j == i) pos = total
            total += lenOf(it) * k
            prevAction = it.action
        }
        val len = lenOf(items[i]) * k
        if (vertical) {
            val y0 = (height - total) / 2f + pos
            cell.set(0f, y0, width.toFloat(), y0 + len)
        } else {
            val x0 = (width - total) / 2f + pos
            cell.set(x0, 0f, x0 + len, height.toFloat())
        }
        return cell
    }

    private fun icon(name: String) = icons.getOrPut(name) { IconDrawable(context, name) }

    override fun onDraw(c: Canvas) {
        if (stealth) { drawStealth(c); return }
        val dim = if (night) 0.35f else 1f
        val withLabels = scale() >= 0.85f
        for ((i, it) in items.withIndex()) {
            val r = cellAt(i)
            val cx = r.centerX()
            val cy = if (withLabels) r.top + (if (vertical) 4 else 6) * d + radius else r.centerY()
            val on = it.id == current
            if (it.action) {
                if (i == pressed) { fill.color = C.TEXT; fill.alpha = (40 * dim).toInt(); c.drawCircle(cx, cy, radius, fill) }
                val dr = icon(it.icon ?: "none")
                dr.color = C.TEXT
                dr.alpha = (230 * dim).toInt()
                val h = radius * 0.72f
                dr.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                dr.draw(c)
            } else {
                if (on) {
                    fill.color = C.TEXT; fill.alpha = (255 * dim).toInt()
                    c.drawCircle(cx, cy, radius, fill)
                } else {
                    if (i == pressed) { fill.color = C.TEXT; fill.alpha = (40 * dim).toInt(); c.drawCircle(cx, cy, radius, fill) }
                    stroke.color = C.DIM; stroke.alpha = (200 * dim).toInt()
                    c.drawCircle(cx, cy, radius, stroke)
                }
                val locked = !on && isLocked(it.id)
                val ic = it.icon
                if (ic != null) {
                    val dr = icon(ic)
                    dr.color = if (on) C.BG else C.TEXT
                    dr.alpha = ((if (locked) 128 else 255) * dim).toInt()
                    val h = radius * 0.62f
                    dr.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                    dr.draw(c)
                } else {
                    mark.textSize = (if (it.mark.length > 1) 12f else if (vertical) 15f else 17f) * d
                    mark.color = if (on) C.BG else C.TEXT
                    mark.alpha = ((if (locked) 128 else 255) * dim).toInt()
                    c.drawText(it.mark, cx, cy + mark.textSize * 0.36f, mark)
                }
                if (locked) proBadge.draw(c, cx + radius * 0.85f, cy - radius * 0.85f, (255 * dim).toInt())
            }
            if (withLabels) {
                // подпись — наименьший размер шкалы (11) и с крупным шрифтом системы, но не выше 13 dp: над ней круг
                label.textSize = minOf(labelPx, 13f * d)
                val room = r.width() - 4 * d
                val w = label.measureText(it.label)
                if (w > room) label.textSize = maxOf(label.textSize * room / w, 9f * d)
                label.color = if (on) C.TEXT else C.DIM
                label.alpha = (255 * dim).toInt()
                val txt = android.text.TextUtils.ellipsize(it.label, label, room, android.text.TextUtils.TruncateAt.END).toString()
                c.drawText(txt, cx, r.bottom - (if (vertical) 5 else 3) * d, label)
            }
        }
    }

    /** Скрытый экран: только тусклый «глаз» на своём месте; раз в минуту чуть сдвигается, чтобы не выжигать экран. */
    private fun drawStealth(c: Canvas) {
        val i = items.indexOfFirst { it.id == HIDE }
        if (i < 0) return
        val r = cellAt(i)
        val minute = SystemClock.uptimeMillis() / 60_000L
        val sx = ((minute % 3) - 1) * 1.5f * d
        val sy = (((minute / 3) % 3) - 1) * 1.5f * d
        val withLabels = scale() >= 0.85f
        val cx = r.centerX() + sx
        val cy = (if (withLabels) r.top + (if (vertical) 4 else 6) * d + radius else r.centerY()) + sy
        if (i == pressed) { fill.color = C.TEXT; fill.alpha = 26; c.drawCircle(cx, cy, radius, fill) }
        val dr = icon("eye")
        dr.color = C.DIM
        dr.alpha = 120
        val h = radius * 0.62f
        dr.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
        dr.draw(c)
        if (alert != 0) {
            fill.color = if (alert == 1) C.WARN else C.BAD
            fill.alpha = 150
            c.drawCircle(cx + h, cy - h, 2.6f * d, fill)
        }
        postInvalidateDelayed(60_000L)
    }

    private fun indexAt(x: Float, y: Float): Int {
        for (i in items.indices) if (cellAt(i).contains(x, y)) return i
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = indexAt(e.x, e.y)
                if (stealth && (pressed < 0 || items[pressed].id != HIDE)) pressed = -1
                downX = e.x; downY = e.y; downT = e.eventTime
                invalidate()
            }
            // увели палец — это не нажатие (например, мазок с переключателя на панель)
            MotionEvent.ACTION_MOVE -> if (pressed >= 0 && hypot(e.x - downX, e.y - downY) > 12 * d) { pressed = -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                val i = indexAt(e.x, e.y)
                val clean = !stealth || (e.eventTime - downT <= 700 && canReveal())
                if (i >= 0 && i == pressed && clean) onPick?.invoke(items[i].id)
                pressed = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }

    companion object {
        /** Не режим, а кнопка поворота пульта. */
        const val ROTATE = "rotate"
        /** Не режим, а кнопка «скрыть / показать» экран пульта. */
        const val HIDE = "hide"

        fun defaultItems(withZones: Boolean): List<Item> {
            val l = arrayListOf(
                Item("touch", "1", tr("Экран", "Екран", "Screen")),
                Item("mouse", "2", tr("Мышь", "Миша", "Mouse")),
                Item("feed", "3", tr("Лента", "Стрічка", "Feed")),
                Item("voice", "4", tr("Голос", "Голос", "Voice")),
            )
            if (withZones) l.add(Item("zones", "", tr("2 зоны", "2 зони", "2 zones"), icon = "split"))
            l.add(Item(ROTATE, "⟳", tr("Поворот", "Поворот", "Rotate"), icon = "rotate", action = true))
            return l
        }
    }
}
