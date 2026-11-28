package ua.touchbridge.pad

import ua.touchbridge.core.Gest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Таймеры движка (в приложении — Handler, в тестах — ручные часы). */
interface Sched {
    fun post(delayMs: Long, r: () -> Unit): Any
    fun cancel(token: Any?)
}

/** Палец: координаты в dp относительно области тачпада. */
class Ptr(val id: Int, val x: Float, val y: Float)

/** Что распознал движок. Координаты и сдвиги — в dp тачпада. */
interface GestureOut {
    fun move(dx: Float, dy: Float, dtMs: Long)
    fun click()
    fun longPress()
    fun dragStart()
    fun dragMove(dx: Float, dy: Float)
    fun dragEnd()
    fun scrollStart()
    fun scroll(dx: Float, dy: Float)
    fun scrollEnd()
    fun pinch(scale: Float)
    fun gesture(g: Gest)
    /** Прямое касание: фаза P.PH_DOWN / PH_MOVE / PH_UP и точка на тачпаде. */
    fun direct(phase: Int, x: Float, y: Float)
    /** Режим TikTok: GestureEngine.FEED_* — тап, свайп вверх/вниз/влево/вправо, удержание. */
    fun feed(kind: Int)
    fun feedback(kind: Int)
}

/**
 * Распознавание жестов тачпада, как на трекпаде Apple:
 *  · один палец ведёт — курсор; двойной тап — нажатие; тройной — двойное нажатие (лайк);
 *  · удержание — долгое нажатие («правая кнопка»); двойной тап с удержанием — перетаскивание;
 *  · два пальца вверх/вниз — прокрутка вслед за пальцами; вправо/влево — назначаемые действия
 *    (по умолчанию «назад»/«вперёд»); тап двумя пальцами; щипок — масштаб;
 *  · три пальца: тап и свайпы в четыре стороны;
 *  · режим «Касание»: один палец работает как палец на самом экране.
 * Движок не зависит от Android и проверяется тестами.
 */
class GestureEngine(private val sched: Sched, private val out: GestureOut) {
    var tapToClick = false
    var directMode = false
    /** Режим TikTok: один палец листает ленту, тап — пауза, двойной тап — лайк. */
    var feedMode = false

    // пороги (dp, мс)
    var slop = 6f
    var tapTimeout = 260L
    var doubleTapTimeout = 320L
    var doubleTapSlop = 45f
    var longPressTimeout = 500L
    var dragHoldTimeout = 190L
    var directDelay = 70L

    private enum class S {
        IDLE, ONE_PENDING, SECOND_PENDING, MOVING, LONG_DONE, DRAGGING,
        TWO_PENDING, SCROLLING, TWO_SWIPE, PINCHING, THREE_PENDING, DONE_WAIT,
        DIRECT_PENDING, DIRECT, FEED_PENDING,
    }

    private var state = S.IDLE
    private var downT = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var lastTapUpT = -10_000L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var maxPointers = 0
    private var multiStartT = 0L
    private var startCx = 0f
    private var startCy = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var startSpread = 1f
    private var lastSpread = 1f
    private var timer: Any? = null

    val isIdle: Boolean get() = state == S.IDLE

    private fun cancelTimer() { sched.cancel(timer); timer = null }

    fun onDown(t: Long, x: Float, y: Float) {
        cancelTimer()
        maxPointers = 1
        downT = t; downX = x; downY = y
        lastX = x; lastY = y; lastT = t
        if (feedMode) {
            state = S.FEED_PENDING
            timer = sched.post(longPressTimeout) {
                if (state == S.FEED_PENDING) {
                    state = S.DONE_WAIT
                    out.feedback(FB_HEAVY)
                    out.feed(FEED_HOLD)
                }
            }
            return
        }
        if (directMode) {
            state = S.DIRECT_PENDING
            timer = sched.post(directDelay) { if (state == S.DIRECT_PENDING) startDirect() }
            return
        }
        if (t - lastTapUpT <= doubleTapTimeout && hypot(x - lastTapX, y - lastTapY) < doubleTapSlop) {
            state = S.SECOND_PENDING
            timer = sched.post(dragHoldTimeout) {
                if (state == S.SECOND_PENDING) {
                    state = S.DRAGGING
                    out.feedback(FB_HEAVY)
                    out.dragStart()
                }
            }
        } else {
            state = S.ONE_PENDING
            timer = sched.post(longPressTimeout) {
                if (state == S.ONE_PENDING) {
                    state = S.LONG_DONE
                    lastTapUpT = -10_000L
                    out.feedback(FB_HEAVY)
                    out.longPress()
                }
            }
        }
    }

    fun onPointerDown(t: Long, all: List<Ptr>) {
        val n = all.size
        maxPointers = max(maxPointers, n)
        cancelTimer()
        lastTapUpT = -10_000L
        when (state) {
            S.DRAGGING -> out.dragEnd()
            S.DIRECT -> out.direct(P_UP, lastX, lastY)
            S.SCROLLING -> out.scrollEnd()
            else -> {}
        }
        when {
            n == 2 && state != S.DONE_WAIT -> {
                state = S.TWO_PENDING
                multiStartT = t
                startCx = cx(all); startCy = cy(all)
                lastCx = startCx; lastCy = startCy
                startSpread = max(spread(all), 1f)
                lastSpread = startSpread
            }
            n == 3 && state != S.DONE_WAIT -> {
                state = S.THREE_PENDING
                multiStartT = t
                startCx = cx(all); startCy = cy(all)
                lastCx = startCx; lastCy = startCy
            }
            else -> state = S.DONE_WAIT
        }
    }

    fun onMove(t: Long, all: List<Ptr>) {
        if (all.isEmpty()) return
        if (all.size == 1) { moveOne(t, all[0]); return }
        val c1 = cx(all)
        val c2 = cy(all)
        val tdx = c1 - startCx
        val tdy = c2 - startCy
        when (state) {
            S.TWO_PENDING -> if (all.size == 2) {
                val sp = spread(all)
                lastSpread = sp
                val dsp = sp - startSpread
                val travel = hypot(tdx, tdy)
                if (abs(dsp) > 28f && abs(dsp) > travel * 1.2f) {
                    state = S.PINCHING
                } else if (travel > 10f) {
                    if (abs(tdy) >= abs(tdx)) {
                        state = S.SCROLLING
                        out.scrollStart()
                        out.scroll(0f, tdy)
                    } else {
                        state = S.TWO_SWIPE
                        checkSwipe(tdx, tdy)
                    }
                }
            }
            S.SCROLLING -> out.scroll(0f, c2 - lastCy)
            S.TWO_SWIPE -> {
                if (!checkSwipe(tdx, tdy) && abs(tdy) > 30f && abs(tdy) > 2f * abs(tdx)) {
                    state = S.SCROLLING
                    out.scrollStart()
                    out.scroll(0f, tdy)
                }
            }
            S.PINCHING -> if (all.size == 2) lastSpread = spread(all)
            S.THREE_PENDING -> if (all.size == 3 && hypot(tdx, tdy) > 36f) {
                val g = if (abs(tdx) > abs(tdy)) (if (tdx > 0) Gest.THREE_RIGHT else Gest.THREE_LEFT)
                else (if (tdy > 0) Gest.THREE_DOWN else Gest.THREE_UP)
                state = S.DONE_WAIT
                out.feedback(FB_GESTURE)
                out.gesture(g)
            }
            else -> {}
        }
        lastCx = c1
        lastCy = c2
    }

    private fun checkSwipe(tdx: Float, tdy: Float): Boolean {
        if (abs(tdx) > 45f && abs(tdx) > 1.4f * abs(tdy)) {
            state = S.DONE_WAIT
            out.feedback(FB_GESTURE)
            out.gesture(if (tdx > 0) Gest.TWO_RIGHT else Gest.TWO_LEFT)
            return true
        }
        return false
    }

    private fun moveOne(t: Long, p: Ptr) {
        val dx = p.x - lastX
        val dy = p.y - lastY
        val dt = t - lastT
        lastX = p.x; lastY = p.y; lastT = t
        val far = hypot(p.x - downX, p.y - downY) > slop
        when (state) {
            S.ONE_PENDING -> if (far) {
                cancelTimer()
                state = S.MOVING
                out.move(p.x - downX, p.y - downY, t - downT)
            }
            S.SECOND_PENDING -> if (far) {
                cancelTimer()
                state = S.DRAGGING
                out.dragStart()
                out.dragMove(p.x - downX, p.y - downY)
            }
            S.MOVING, S.LONG_DONE -> out.move(dx, dy, dt)
            S.DRAGGING -> out.dragMove(dx, dy)
            S.DIRECT_PENDING -> if (far) {
                cancelTimer()
                startDirect()
                out.direct(P_MOVE, p.x, p.y)
            }
            S.DIRECT -> out.direct(P_MOVE, p.x, p.y)
            S.FEED_PENDING -> {
                val fx = p.x - downX
                val fy = p.y - downY
                val kind = when {
                    abs(fy) > 45f && abs(fy) > 1.3f * abs(fx) -> if (fy < 0) FEED_UP else FEED_DOWN
                    abs(fx) > 60f && abs(fx) > 1.5f * abs(fy) -> if (fx > 0) FEED_RIGHT else FEED_LEFT
                    else -> -1
                }
                if (kind >= 0) {
                    cancelTimer()
                    state = S.DONE_WAIT
                    out.feedback(FB_TICK)
                    out.feed(kind)
                } else if (far) cancelTimer()
            }
            else -> {}
        }
    }

    fun onPointerUp(t: Long, remaining: List<Ptr>) {
        val n = remaining.size
        when (state) {
            S.TWO_PENDING -> {
                if (t - multiStartT < 320 && maxPointers == 2) {
                    out.feedback(FB_TICK)
                    out.gesture(Gest.TWO_TAP)
                }
                state = S.DONE_WAIT
            }
            S.SCROLLING -> { out.scrollEnd(); state = S.DONE_WAIT }
            S.PINCHING -> {
                val scale = lastSpread / startSpread
                if (abs(scale - 1f) > 0.08f) out.pinch(scale)
                state = S.DONE_WAIT
            }
            S.THREE_PENDING -> {
                if (n == 2 && t - multiStartT < 380 && maxPointers == 3) {
                    out.feedback(FB_TICK)
                    out.gesture(Gest.THREE_TAP)
                }
                state = S.DONE_WAIT
            }
            else -> state = S.DONE_WAIT
        }
    }

    fun onUp(t: Long, x: Float, y: Float) {
        cancelTimer()
        when (state) {
            S.ONE_PENDING -> if (t - downT <= tapTimeout) {
                if (tapToClick) { out.feedback(FB_TICK); out.click() }
                lastTapUpT = t; lastTapX = x; lastTapY = y
            }
            S.SECOND_PENDING -> {
                out.feedback(FB_TICK)
                out.click()
                // третий быстрый тап даст ещё одно нажатие — на экране это двойной тап (лайк)
                lastTapUpT = t; lastTapX = x; lastTapY = y
            }
            S.DRAGGING -> out.dragEnd()
            S.DIRECT_PENDING -> { startDirect(); out.direct(P_UP, x, y) }
            S.DIRECT -> out.direct(P_UP, x, y)
            S.FEED_PENDING -> if (t - downT <= tapTimeout && hypot(x - downX, y - downY) <= slop * 2) {
                out.feedback(FB_TICK)
                out.feed(FEED_TAP)
            }
            else -> {}
        }
        state = S.IDLE
    }

    fun onCancel() {
        cancelTimer()
        when (state) {
            S.DRAGGING -> out.dragEnd()
            S.SCROLLING -> out.scrollEnd()
            S.DIRECT -> out.direct(P_UP, lastX, lastY)
            else -> {}
        }
        state = S.IDLE
        lastTapUpT = -10_000L
    }

    private fun startDirect() {
        state = S.DIRECT
        out.direct(P_DOWN, downX, downY)
    }

    private fun cx(a: List<Ptr>) = a.sumOf { it.x.toDouble() }.toFloat() / a.size
    private fun cy(a: List<Ptr>) = a.sumOf { it.y.toDouble() }.toFloat() / a.size
    private fun spread(a: List<Ptr>): Float = if (a.size < 2) 1f else hypot(a[0].x - a[1].x, a[0].y - a[1].y)

    companion object {
        const val FB_TICK = 1
        const val FB_HEAVY = 2
        const val FB_GESTURE = 3
        const val P_DOWN = 0
        const val P_MOVE = 1
        const val P_UP = 2
        const val FEED_TAP = 0
        const val FEED_UP = 1
        const val FEED_DOWN = 2
        const val FEED_LEFT = 3
        const val FEED_RIGHT = 4
        const val FEED_HOLD = 5
    }
}
