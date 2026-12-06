package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.TrackEngine

/**
 * Поверхность тачпада компьютера (1.2). Минимум на экране: тёмное поле, точки под пальцами, короткая
 * подпись сработавшего жеста посередине («Обзор окон») и — пока не коснулись — подсказка жестов.
 */
class TrackSurface(ctx: Context) : View(ctx) {
    var engine: TrackEngine? = null
    /** Подсказка (несколько строк); пропадает при первом касании. */
    var hint: String? = null
        set(v) { field = v; hintLayout = null; invalidate() }
    /** Сообщение поверх всего («Нет подключения»); касания при нём не идут в движок. */
    var message: String? = null
        set(v) { field = v; msgLayout = null; invalidate() }
    var onFirstTouch: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = C.LINE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT }
    private val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.DIM; textSize = 13f * d; typeface = Ui.regular }
    private val msgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 16f * d; typeface = Ui.bold }
    private val flashPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 20f * d; typeface = Ui.bold; textAlign = Paint.Align.CENTER }
    private val flashBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.CARD2 }
    private val rect = RectF()
    private var hintLayout: StaticLayout? = null
    private var msgLayout: StaticLayout? = null
    private var flashText: String? = null
    private var flashAt = 0L
    private val fingers = HashMap<Int, FloatArray>()

    /** Показать на секунду, что сработало («Рабочий стол →»). */
    fun flash(s: String) {
        flashText = s
        flashAt = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun layout(s: String, p: TextPaint, w: Int): StaticLayout =
        @Suppress("DEPRECATION") StaticLayout(s, p, w, Layout.Alignment.ALIGN_CENTER, 1.25f, 0f, false)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(d * 8, d * 4, w - d * 8, h - d * 8)
        c.drawRoundRect(rect, 22 * d, 22 * d, frame)
        val textW = (w - 64 * d).toInt().coerceAtLeast(10)
        val msg = message
        if (msg != null) {
            val l = msgLayout ?: layout(msg, msgPaint, textW).also { msgLayout = it }
            c.save(); c.translate(32 * d, (h - l.height) / 2f); l.draw(c); c.restore()
            return
        }
        val hs = hint
        if (hs != null && fingers.isEmpty()) {
            val l = hintLayout ?: layout(hs, hintPaint, textW).also { hintLayout = it }
            c.save(); c.translate(32 * d, (h - l.height) / 2f); l.draw(c); c.restore()
        }
        dot.alpha = 70
        for (p in fingers.values) c.drawCircle(p[0], p[1], 22 * d, dot)
        val f = flashText
        if (f != null) {
            val age = SystemClock.uptimeMillis() - flashAt
            if (age > FLASH_MS) { flashText = null } else {
                val a = (if (age < FLASH_MS - 300) 1f else (FLASH_MS - age) / 300f).coerceIn(0f, 1f)
                val tw = flashPaint.measureText(f)
                rect.set(w / 2 - tw / 2 - 18 * d, h / 2 - 26 * d, w / 2 + tw / 2 + 18 * d, h / 2 + 20 * d)
                flashBg.alpha = (230 * a).toInt()
                c.drawRoundRect(rect, 16 * d, 16 * d, flashBg)
                flashPaint.alpha = (255 * a).toInt()
                c.drawText(f, w / 2, h / 2 + 4 * d, flashPaint)
                postInvalidateOnAnimation()
            }
        }
    }

    private fun ptr(e: MotionEvent, i: Int) = Ptr(e.getPointerId(i), e.getX(i) / d, e.getY(i) / d)
    private fun all(e: MotionEvent, skip: Int = -1): List<Ptr> = (0 until e.pointerCount).filter { it != skip }.map { ptr(e, it) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val eng = engine
        if (eng == null || message != null) return true
        val t = e.eventTime
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                // 1.6: касания — сразу, как пришли от экрана, а не пачкой раз в кадр: курсор на компьютере
                // отзывается на 4–16 мс раньше (до подъёма пальца; см. HidPace.delayNow)
                requestUnbufferedDispatch(e)
                if (hint != null) { hint = null; onFirstTouch?.invoke() }
                fingers.clear()
                fingers[e.getPointerId(0)] = floatArrayOf(e.x, e.y)
                eng.down(t, ptr(e, 0))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                fingers[e.getPointerId(i)] = floatArrayOf(e.getX(i), e.getY(i))
                eng.pointerDown(t, all(e))
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until e.historySize) {
                    val ps = (0 until e.pointerCount).map { Ptr(e.getPointerId(it), e.getHistoricalX(it, h) / d, e.getHistoricalY(it, h) / d) }
                    eng.move(e.getHistoricalEventTime(h), ps)
                }
                for (i in 0 until e.pointerCount) fingers[e.getPointerId(i)] = floatArrayOf(e.getX(i), e.getY(i))
                eng.move(t, all(e))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                eng.move(t, all(e))
                fingers.remove(e.getPointerId(e.actionIndex))
                eng.pointerUp(t, all(e, e.actionIndex))
            }
            MotionEvent.ACTION_UP -> {
                fingers.clear()
                eng.up(t, ptr(e, 0))
            }
            MotionEvent.ACTION_CANCEL -> {
                fingers.clear()
                eng.cancel()
            }
        }
        invalidate()
        return true
    }

    companion object {
        private const val FLASH_MS = 1100L
    }
}
