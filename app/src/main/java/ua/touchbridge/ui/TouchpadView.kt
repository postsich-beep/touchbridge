package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Ptr
import kotlin.math.hypot

/**
 * Поверхность тачпада: чёрное поле, уголки по краям рабочей области, подсказки жестов,
 * кружки под пальцами, «мини-экран» на фоне (если включён) и надпись о связи.
 *
 * Оформление (look) подсказывает, как зона себя ведёт:
 *  · LOOK_MOUSE — белые уголки: трекпад с курсором;
 *  · LOOK_TOUCH — голубая рамка со скруглёнными углами: это сам экран в уменьшенном виде. Уголки рамки —
 *    углы экрана; стрелки у краёв напоминают про свайпы, за пальцем тянется след, а когда палец стоит,
 *    вокруг него загорается круг «зажато»;
 *  · LOOK_FEED — режим TikTok: те же стрелки и след, но без рамки (палец на экране ставится сам).
 */
class TouchpadView(ctx: Context) : View(ctx) {
    var engine: GestureEngine? = null
    /** Начало и конец обработки одного события сенсора — чтобы склеить его отсчёты в одну команду. */
    var onBatch: ((Boolean) -> Unit)? = null
    var hint: String = ""
    var showHints = true
        set(v) { field = v; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    var modeLabel = ""
        set(v) { field = v; invalidate() }
    var message: String? = null
        set(v) { field = v; invalidate() }
    var preview: Bitmap? = null
        set(v) { field = v; invalidate() }
    var look = LOOK_MOUSE
        set(v) { if (field != v) { field = v; trCount = 0; demoAt = 0L; invalidate() } }
    var cursorNx = -1f
    var cursorNy = -1f
    /** Где нарисован мини-экран (в зоне свайпов касания попадают прямо в картинку). */
    val previewRect = RectF()

    private val d = resources.displayMetrics.density
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 13.5f * d }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; letterSpacing = 0.15f; typeface = Ui.bold }
    private val msgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 17f * d; typeface = Ui.bold }
    private val path = Path()
    private val proj = RectF()
    private val fingers = HashMap<Int, FloatArray>()
    private var lastTouch = 0L
    private var tapX = 0f
    private var tapY = 0f
    private var tapAt = 0L
    private var hintLayout: StaticLayout? = null
    private var hintFor = ""
    private var hintWidth = 0

    // один палец: где и когда коснулся, стоит ли на месте (для круга «зажато»)
    private var downAt = 0L
    private var downPx = 0f
    private var downPy = 0f
    private var single = false
    private var still = false

    // след пальца: кольцевой буфер последних точек
    private val trX = FloatArray(TRAIL)
    private val trY = FloatArray(TRAIL)
    private val trT = LongArray(TRAIL)
    private var trHead = 0
    private var trCount = 0

    /** Когда начался показ «вот так свайпают» (0 — не показываем). */
    private var demoAt = 0L

    private fun pointers(e: MotionEvent, skip: Int = -1): List<Ptr> {
        val out = ArrayList<Ptr>(e.pointerCount)
        for (i in 0 until e.pointerCount) if (i != skip) out.add(Ptr(e.getPointerId(i), e.getX(i) / d, e.getY(i) / d))
        return out
    }

    private fun trailAdd(x: Float, y: Float, t: Long) {
        trX[trHead] = x; trY[trHead] = y; trT[trHead] = t
        trHead = (trHead + 1) % TRAIL
        if (trCount < TRAIL) trCount++
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val eng = engine ?: return true
        val t = e.eventTime
        lastTouch = SystemClock.uptimeMillis()
        onBatch?.invoke(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                demoAt = 0L
                downAt = t; downPx = e.x; downPy = e.y
                single = true; still = true
                trCount = 0
                if (look != LOOK_MOUSE) trailAdd(e.x, e.y, t)
                eng.onDown(t, e.x / d, e.y / d)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                single = false
                trCount = 0
                eng.onPointerDown(t, pointers(e))
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1) {
                    for (h in 0 until e.historySize) {
                        val hx = e.getHistoricalX(0, h)
                        val hy = e.getHistoricalY(0, h)
                        val ht = e.getHistoricalEventTime(h)
                        if (single && look != LOOK_MOUSE) trailAdd(hx, hy, ht)
                        eng.onMove(ht, listOf(Ptr(e.getPointerId(0), hx / d, hy / d)))
                    }
                    if (single) {
                        if (hypot(e.x - downPx, e.y - downPy) > 9 * d) still = false
                        if (look != LOOK_MOUSE) trailAdd(e.x, e.y, t)
                    }
                }
                eng.onMove(t, pointers(e))
            }
            MotionEvent.ACTION_POINTER_UP -> eng.onPointerUp(t, pointers(e, e.actionIndex))
            MotionEvent.ACTION_UP -> {
                if (t - e.downTime < 260) { tapX = e.x; tapY = e.y; tapAt = SystemClock.uptimeMillis() }
                eng.onUp(t, e.x / d, e.y / d)
            }
            MotionEvent.ACTION_CANCEL -> eng.onCancel()
        }
        onBatch?.invoke(false)
        fingers.clear()
        if (e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL) {
            for (i in 0 until e.pointerCount) {
                if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && i == e.actionIndex) continue
                fingers[e.getPointerId(i)] = floatArrayOf(e.getX(i), e.getY(i))
            }
        }
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (Build.VERSION.SDK_INT >= 29) {
            // жест «назад» системы не должен срабатывать у краёв тачпада
            val edge = (32 * d).toInt()
            systemGestureExclusionRects = listOf(Rect(0, 0, edge, h), Rect(w - edge, 0, w, h))
        }
    }

    /** Показать подсказку жестов сразу (сменили режим или повернули пульт); в зоне свайпов — сначала сам свайп. */
    fun showHintNow() {
        lastTouch = 0L
        demoAt = if (look != LOOK_MOUSE && showHints) SystemClock.uptimeMillis() else 0L
        invalidate()
    }

    /**
     * Какая часть поверхности изображает экран: мини-экран, если он показан, иначе всё поле между уголками.
     * Уголки рамки — это углы экрана.
     */
    private fun projection(): RectF {
        if (preview != null && previewRect.width() > 0) return previewRect
        val i = INSET * d
        proj.set(i, i, (width - i).coerceAtLeast(i + 1f), (height - i).coerceAtLeast(i + 1f))
        return proj
    }

    /** Точка тачпада (dp) → доли управляемого экрана для режима «Свайпы». */
    fun mapDirect(xDp: Float, yDp: Float): FloatArray {
        val r = projection()
        return floatArrayOf((xDp * d - r.left) / r.width(), (yDp * d - r.top) / r.height())
    }

    /** Уголок рабочей области: вершина в (x, y), стороны уходят в направлениях sx и sy. */
    private fun bracket(c: Canvas, x: Float, y: Float, sx: Int, sy: Int, len: Float, rad: Float) {
        path.rewind()
        path.moveTo(x, y + sy * len)
        if (rad > 0f) { path.lineTo(x, y + sy * rad); path.quadTo(x, y, x + sx * rad, y) } else path.lineTo(x, y)
        path.lineTo(x + sx * len, y)
        c.drawPath(path, corner)
    }

    /** Стрелка-«галочка» остриём в сторону (dx, dy). */
    private fun chevron(c: Canvas, x: Float, y: Float, dx: Int, dy: Int, s: Float) {
        path.rewind()
        if (dy != 0) {
            path.moveTo(x - s, y - dy * s * 0.5f); path.lineTo(x, y + dy * s * 0.5f); path.lineTo(x + s, y - dy * s * 0.5f)
        } else {
            path.moveTo(x - dx * s * 0.5f, y - s); path.lineTo(x + dx * s * 0.5f, y); path.lineTo(x - dx * s * 0.5f, y + s)
        }
        c.drawPath(path, arrow)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val dim = if (night) 0.3f else 1f
        val now = SystemClock.uptimeMillis()
        val touch = look == LOOK_TOUCH
        val tint = if (touch) C.ACCENT else C.TEXT
        var anim = false

        // мини-экран
        val bmp = preview
        if (bmp != null) {
            val s = minOf((w - 24 * d) / bmp.width, (h - 24 * d) / bmp.height)
            val bw = bmp.width * s
            val bh = bmp.height * s
            previewRect.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
            bmpPaint.alpha = (if (night) 70 else 170)
            c.drawBitmap(bmp, null, previewRect, bmpPaint)
            if (touch) {
                // в зоне свайпов касания попадают прямо в эту картинку — обводим её
                frame.color = C.ACCENT; frame.alpha = (120 * dim).toInt(); frame.strokeWidth = 1.2f * d
                c.drawRect(previewRect, frame)
            }
            if (cursorNx >= 0) {
                dotPaint.alpha = (255 * dim).toInt()
                c.drawCircle(previewRect.left + cursorNx * bw, previewRect.top + cursorNy * bh, 5 * d, dotPaint)
            }
        } else previewRect.setEmpty()

        // рабочая область: уголки (у зоны свайпов — рамка «это экран»)
        val inset = INSET * d
        val l = inset; val t = inset; val r = w - inset; val b = h - inset
        val rad = if (touch) 16 * d else 0f
        val len = (if (touch) 30 else 26) * d
        if (touch && bmp == null) {
            frame.color = C.ACCENT; frame.alpha = (46 * dim).toInt(); frame.strokeWidth = 1f * d
            c.drawRoundRect(l, t, r, b, rad, rad, frame)
        }
        corner.color = tint
        corner.strokeWidth = 2.2f * d
        corner.alpha = (210 * dim).toInt()
        bracket(c, l, t, 1, 1, len, rad); bracket(c, r, t, -1, 1, len, rad)
        bracket(c, l, b, 1, -1, len, rad); bracket(c, r, b, -1, -1, len, rad)

        // стрелки свайпов у краёв
        if (look != LOOK_MOUSE && bmp == null && h > 150 * d && w > 150 * d) {
            arrow.color = tint
            arrow.strokeWidth = 2f * d
            arrow.alpha = (95 * dim).toInt()
            chevron(c, w / 2, t + 22 * d, 0, -1, 11 * d)
            chevron(c, w / 2, b - 22 * d, 0, 1, 11 * d)
            arrow.alpha = (42 * dim).toInt()
            chevron(c, w / 2, t + 33 * d, 0, -1, 11 * d)
            chevron(c, w / 2, b - 33 * d, 0, 1, 11 * d)
            arrow.alpha = (60 * dim).toInt()
            chevron(c, l + 20 * d, h / 2, -1, 0, 9 * d)
            chevron(c, r - 20 * d, h / 2, 1, 0, 9 * d)
        }

        // подпись режима
        if (modeLabel.isNotEmpty()) {
            labelPaint.color = tint
            labelPaint.alpha = (120 * dim).toInt()
            c.drawText(modeLabel, l + 8 * d, b - 9 * d, labelPaint)
        }

        // показ свайпа: палец ведёт вверх, потом вниз — и только после этого появляется текст подсказки
        val demoT = now - demoAt
        val demo = demoAt != 0L && demoT < 2 * DEMO_MS && showHints && message == null && bmp == null && fingers.isEmpty()
        if (demo) {
            val up = demoT < DEMO_MS
            val cyc = (demoT % DEMO_MS) / DEMO_MS.toFloat()
            val k = ((cyc - 0.15f) / 0.5f).coerceIn(0f, 1f)
            val ease = k * k * (3f - 2f * k)
            val a = (if (cyc < 0.15f) cyc / 0.15f else if (cyc > 0.7f) (1f - cyc) / 0.3f else 1f).coerceIn(0f, 1f) * dim
            val span = minOf(h * 0.2f, 64 * d) * (if (up) 1f else -1f)
            val y0 = h / 2 + span
            val y = y0 - 2 * span * ease
            trailPaint.color = tint
            trailPaint.strokeWidth = 5f * d
            trailPaint.alpha = (70 * a).toInt()
            c.drawLine(w / 2, y0, w / 2, y, trailPaint)
            fillPaint.color = tint; fillPaint.alpha = (55 * a).toInt()
            c.drawCircle(w / 2, y, 15 * d, fillPaint)
            ring.color = tint; ring.strokeWidth = 1.6f * d; ring.alpha = (210 * a).toInt()
            c.drawCircle(w / 2, y, 15 * d, ring)
            anim = true
        }

        // подсказка жестов: видна, пока панель не трогают
        val idle = now - lastTouch
        if (!demo && showHints && hint.isNotEmpty() && message == null && bmp == null && fingers.isEmpty()) {
            val a = when { lastTouch == 0L -> 1f; idle < 6000 -> 0f; idle < 7000 -> (idle - 6000) / 1000f; else -> 1f }
            if (a > 0f) {
                // в зоне со стрелками текст уже, чтобы не наезжать на боковые
                val side = (if (look == LOOK_MOUSE) 28 else 50) * d
                val lw = (w - 2 * side).toInt().coerceAtLeast(10)
                if (hintFor != hint || hintWidth != lw) {
                    hintLayout = makeLayout(hint, hintPaint, lw)
                    hintFor = hint; hintWidth = lw
                }
                hintPaint.alpha = (95 * a * dim).toInt()
                hintLayout?.let { c.save(); c.translate(side, (h - it.height) / 2); it.draw(c); c.restore() }
            }
            if (a < 1f && idle < 7000) postInvalidateDelayed(120)
        }

        // след пальца
        if (trCount > 1) {
            var alive = false
            trailPaint.color = tint
            for (i in 1 until trCount) {
                val p0 = (trHead - trCount + i - 1 + 2 * TRAIL) % TRAIL
                val p1 = (p0 + 1) % TRAIL
                val age = now - trT[p1]
                if (age >= TRAIL_MS) continue
                alive = true
                val k = 1f - age / TRAIL_MS.toFloat()
                trailPaint.alpha = (150 * k * dim).toInt()
                trailPaint.strokeWidth = (2f + 5f * k) * d
                c.drawLine(trX[p0], trY[p0], trX[p1], trY[p1], trailPaint)
            }
            if (alive) anim = true else trCount = 0
        }

        // пальцы
        ring.color = tint
        ring.strokeWidth = 1.5f * d
        ring.alpha = (90 * dim).toInt()
        for (p in fingers.values) c.drawCircle(p[0], p[1], 26 * d, ring)

        // палец стоит на месте — на экране касание держится: круг «зажато»
        if (look != LOOK_MOUSE && single && still && fingers.size == 1) {
            val from = if (look == LOOK_FEED) 180L else 350L
            val held = now - downAt
            if (held > from) {
                val k = ((held - from) / 260f).coerceAtMost(1f)
                val p = fingers.values.first()
                fillPaint.color = tint; fillPaint.alpha = (60 * k * dim).toInt()
                c.drawCircle(p[0], p[1], (26 + 12 * k) * d, fillPaint)
                ring.strokeWidth = 2.2f * d
                ring.alpha = (230 * k * dim).toInt()
                c.drawCircle(p[0], p[1], (26 + 12 * k) * d, ring)
            }
            if (held < from + 300) anim = true
        }

        // короткий тап
        val ta = now - tapAt
        if (ta < 300) {
            ring.strokeWidth = 1.5f * d
            ring.alpha = ((1 - ta / 300f) * 160 * dim).toInt()
            c.drawCircle(tapX, tapY, (10 + 26 * ta / 300f) * d, ring)
            anim = true
        }

        // нет связи
        message?.let {
            val lay = makeLayout(it, msgPaint, (w - 64 * d).toInt().coerceAtLeast(10))
            msgPaint.alpha = 230
            c.save(); c.translate(32 * d, (h - lay.height) / 2); lay.draw(c); c.restore()
        }

        if (anim) postInvalidateOnAnimation()
    }

    @Suppress("DEPRECATION")
    private fun makeLayout(s: String, p: TextPaint, w: Int): StaticLayout =
        if (Build.VERSION.SDK_INT >= 23) StaticLayout.Builder.obtain(s, 0, s.length, p, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.35f).build()
        else StaticLayout(s, p, w, Layout.Alignment.ALIGN_CENTER, 1.35f, 0f, false)

    companion object {
        const val LOOK_MOUSE = 0
        const val LOOK_TOUCH = 1
        const val LOOK_FEED = 2

        private const val INSET = 10f
        private const val TRAIL = 48
        private const val TRAIL_MS = 240L
        private const val DEMO_MS = 1500L
    }
}
