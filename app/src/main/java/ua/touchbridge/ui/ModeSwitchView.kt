package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.core.tr

/**
 * Постоянный переключатель режимов пульта: ① Экран, ② Мышь, ③ Лента и (горизонтально) ◫ две зоны,
 * а последней — кнопка ⟳ «Поворот»: пульт поворачивается только ею, не от наклона телефона.
 * Не плитка: его нельзя случайно убрать в редакторе. Вертикально — ряд под панелью, горизонтально —
 * колонка у левого края, под большим пальцем. Активный режим — залитый белый круг.
 */
class ModeSwitchView(ctx: Context) : View(ctx) {
    /** icon — значок из IconSet вместо знака (для кнопок, которые не режим). */
    class Item(val id: String, val mark: String, val label: String, val icon: String? = null)

    var vertical = false
        set(v) { field = v; requestLayout(); invalidate() }
    var items: List<Item> = emptyList()
        set(v) { field = v; requestLayout(); invalidate() }
    var current = ""
        set(v) { field = v; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    var onPick: ((String) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.bold }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 10.5f * d }
    private val cell = RectF()
    private var pressed = -1
    private val icons = HashMap<String, IconDrawable>()

    private val radius: Float get() = (if (vertical) 19f else 18f) * d
    private val cellLen: Float get() = (if (vertical) 52f else 78f) * d

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (vertical) {
            val w = (52 * d).toInt()
            setMeasuredDimension(w, View.getDefaultSize(suggestedMinimumHeight, heightMeasureSpec))
        } else {
            setMeasuredDimension(View.getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (58 * d).toInt())
        }
    }

    /** Ячейки стоят плотной группой посередине стороны. */
    private fun cellAt(i: Int): RectF {
        val n = items.size.coerceAtLeast(1)
        val len = if (vertical) minOf(cellLen, height.toFloat() / n) else minOf(cellLen, width.toFloat() / n)
        val total = len * n
        if (vertical) {
            val y0 = (height - total) / 2f + i * len
            cell.set(0f, y0, width.toFloat(), y0 + len)
        } else {
            val x0 = (width - total) / 2f + i * len
            cell.set(x0, 0f, x0 + len, height.toFloat())
        }
        return cell
    }

    override fun onDraw(c: Canvas) {
        val dim = if (night) 0.35f else 1f
        for ((i, it) in items.withIndex()) {
            val r = cellAt(i)
            val cx = r.centerX()
            val cy = if (vertical) r.centerY() else r.top + 6 * d + radius
            val on = it.id == current
            if (on) {
                fill.color = C.TEXT; fill.alpha = (255 * dim).toInt()
                c.drawCircle(cx, cy, radius, fill)
            } else {
                if (i == pressed) { fill.color = C.TEXT; fill.alpha = (40 * dim).toInt(); c.drawCircle(cx, cy, radius, fill) }
                stroke.color = C.DIM; stroke.alpha = (200 * dim).toInt()
                c.drawCircle(cx, cy, radius, stroke)
            }
            val icon = it.icon
            if (icon != null) {
                val dr = icons.getOrPut(icon) { IconDrawable(context, icon) }
                dr.color = C.TEXT
                dr.alpha = (255 * dim).toInt()
                val h = radius * 0.62f
                dr.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                dr.draw(c)
            } else {
                mark.textSize = (if (it.mark.length > 1) 13f else 19f) * d
                mark.color = if (on) C.BG else C.TEXT
                mark.alpha = (255 * dim).toInt()
                c.drawText(it.mark, cx, cy + mark.textSize * 0.36f, mark)
            }
            if (!vertical) {
                label.color = if (on) C.TEXT else C.DIM
                label.alpha = (255 * dim).toInt()
                c.drawText(it.label, cx, r.bottom - 3 * d, label)
            }
        }
    }

    private fun indexAt(x: Float, y: Float): Int {
        for (i in items.indices) if (cellAt(i).contains(x, y)) return i
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = indexAt(e.x, e.y); invalidate() }
            MotionEvent.ACTION_UP -> {
                val i = indexAt(e.x, e.y)
                if (i >= 0 && i == pressed) onPick?.invoke(items[i].id)
                pressed = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }

    companion object {
        /** Не режим, а кнопка поворота пульта. */
        const val ROTATE = "rotate"

        fun defaultItems(withZones: Boolean): List<Item> {
            val l = arrayListOf(
                Item("touch", "①", tr("Экран", "Екран", "Screen")),
                Item("mouse", "②", tr("Мышь", "Миша", "Mouse")),
                Item("feed", "③", tr("Лента", "Стрічка", "Feed")),
            )
            if (withZones) l.add(Item("zones", "◫", tr("Две зоны", "Дві зони", "Two zones")))
            l.add(Item(ROTATE, "⟳", tr("Поворот", "Поворот", "Rotate"), icon = "rotate"))
            return l
        }
    }
}
