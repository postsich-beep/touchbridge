package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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

/**
 * Поверхность тачпада: чёрное поле, белые уголки по краям рабочей области, подсказки жестов,
 * кружки под пальцами, «мини-экран» на фоне (если включён) и надпись о связи.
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
    var cursorNx = -1f
    var cursorNy = -1f
    /** Где нарисован мини-экран (для режима «Касание» с картинкой). */
    val previewRect = RectF()

    private val d = resources.displayMetrics.density
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = C.TEXT }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = C.TEXT }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 13.5f * d }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 11f * d; letterSpacing = 0.15f; typeface = Ui.bold }
    private val msgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 17f * d; typeface = Ui.bold }
    private val fingers = HashMap<Int, FloatArray>()
    private var lastTouch = 0L
    private var tapX = 0f
    private var tapY = 0f
    private var tapAt = 0L
    private var hintLayout: StaticLayout? = null
    private var hintFor = ""
    private var hintWidth = 0

    private fun pointers(e: MotionEvent, skip: Int = -1): List<Ptr> {
        val out = ArrayList<Ptr>(e.pointerCount)
        for (i in 0 until e.pointerCount) if (i != skip) out.add(Ptr(e.getPointerId(i), e.getX(i) / d, e.getY(i) / d))
        return out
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
                eng.onDown(t, e.x / d, e.y / d)
            }
            MotionEvent.ACTION_POINTER_DOWN -> eng.onPointerDown(t, pointers(e))
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1) {
                    for (h in 0 until e.historySize) {
                        eng.onMove(e.getHistoricalEventTime(h), listOf(Ptr(e.getPointerId(0), e.getHistoricalX(0, h) / d, e.getHistoricalY(0, h) / d)))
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

    /** Показать подсказку жестов сразу (сменили режим). */
    fun showHintNow() { lastTouch = 0L; invalidate() }

    /** Точка тачпада (dp) → доли управляемого экрана для режима «Палец». */
    fun mapDirect(xDp: Float, yDp: Float): FloatArray {
        val x = xDp * d
        val y = yDp * d
        val r = if (preview != null && previewRect.width() > 0) previewRect else RectF(0f, 0f, width.toFloat(), height.toFloat())
        return floatArrayOf((x - r.left) / r.width(), (y - r.top) / r.height())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val dim = if (night) 0.3f else 1f

        // мини-экран
        val bmp = preview
        if (bmp != null) {
            val s = minOf((w - 24 * d) / bmp.width, (h - 24 * d) / bmp.height)
            val bw = bmp.width * s
            val bh = bmp.height * s
            previewRect.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
            bmpPaint.alpha = (if (night) 70 else 170)
            c.drawBitmap(bmp, null, previewRect, bmpPaint)
            if (cursorNx >= 0) {
                dotPaint.alpha = (255 * dim).toInt()
                c.drawCircle(previewRect.left + cursorNx * bw, previewRect.top + cursorNy * bh, 5 * d, dotPaint)
            }
        } else previewRect.setEmpty()

        // уголки рабочей области
        val inset = 10 * d
        val len = 26 * d
        corner.strokeWidth = 2.2f * d
        corner.alpha = (210 * dim).toInt()
        val l = inset; val t = inset; val r = w - inset; val b = h - inset
        c.drawLine(l, t, l + len, t, corner); c.drawLine(l, t, l, t + len, corner)
        c.drawLine(r, t, r - len, t, corner); c.drawLine(r, t, r, t + len, corner)
        c.drawLine(l, b, l + len, b, corner); c.drawLine(l, b, l, b - len, corner)
        c.drawLine(r, b, r - len, b, corner); c.drawLine(r, b, r, b - len, corner)

        // подпись режима
        if (modeLabel.isNotEmpty()) {
            labelPaint.alpha = (110 * dim).toInt()
            c.drawText(modeLabel, l + 6 * d, b - 8 * d, labelPaint)
        }

        val now = SystemClock.uptimeMillis()
        // подсказка жестов: видна, пока панель не трогают
        val idle = now - lastTouch
        if (showHints && hint.isNotEmpty() && message == null && bmp == null && fingers.isEmpty()) {
            val a = when { lastTouch == 0L -> 1f; idle < 6000 -> 0f; idle < 7000 -> (idle - 6000) / 1000f; else -> 1f }
            if (a > 0f) {
                val lw = (w - 56 * d).toInt().coerceAtLeast(10)
                if (hintFor != hint || hintWidth != lw) {
                    hintLayout = makeLayout(hint, hintPaint, lw)
                    hintFor = hint; hintWidth = lw
                }
                hintPaint.alpha = (95 * a * dim).toInt()
                hintLayout?.let { c.save(); c.translate(28 * d, (h - it.height) / 2); it.draw(c); c.restore() }
            }
            if (a < 1f && idle < 7000) postInvalidateDelayed(120)
        }

        // пальцы
        ring.strokeWidth = 1.5f * d
        ring.alpha = (90 * dim).toInt()
        for (p in fingers.values) c.drawCircle(p[0], p[1], 26 * d, ring)
        // короткий тап
        val ta = now - tapAt
        if (ta < 300) {
            ring.alpha = ((1 - ta / 300f) * 160 * dim).toInt()
            c.drawCircle(tapX, tapY, (10 + 26 * ta / 300f) * d, ring)
            postInvalidateOnAnimation()
        }

        // нет связи
        message?.let {
            val lay = makeLayout(it, msgPaint, (w - 64 * d).toInt().coerceAtLeast(10))
            msgPaint.alpha = 230
            c.save(); c.translate(32 * d, (h - lay.height) / 2); lay.draw(c); c.restore()
        }
    }

    @Suppress("DEPRECATION")
    private fun makeLayout(s: String, p: TextPaint, w: Int): StaticLayout =
        if (Build.VERSION.SDK_INT >= 23) StaticLayout.Builder.obtain(s, 0, s.length, p, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.35f).build()
        else StaticLayout(s, p, w, Layout.Alignment.ALIGN_CENTER, 1.35f, 0f, false)
}
