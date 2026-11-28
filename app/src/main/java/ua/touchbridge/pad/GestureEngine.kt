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
    /** Режим «Свайпы»: касание в этой точке тачпада (фаза P_DOWN / P_MOVE / P_UP / P_CANCEL). */
    fun direct(phase: Int, x: Float, y: Float)
    /**
     * Режим TikTok: виртуальный палец на экране; kind — A_*.
     * На P_DOWN dx/dy — точка касания тачпада, дальше — сдвиг от начала жеста.
     */
    fun anchored(phase: Int, kind: Int, dx: Float, dy: Float)
    fun feedback(kind: Int)
}

/**
 * Распознавание жестов тачпада. Три режима одного пальца:
 *
 *  ① «Свайпы» (MODE_TOUCH) — тачпад и есть экран, только уменьшенный. Никаких догадок: палец коснулся —
 *     на экране в этом же месте началось касание, ведёт — касание движется, держит — держится,
 *     отпустил — отпущено. Отсюда всё остальное получается само, как на самом телефоне: тап, двойной тап,
 *     свайп в любую сторону, шторка от верхнего края, удержание (в TikTok у края — скорость ×2),
 *     удержание и перетаскивание.
 *  ② «Мышь» (MODE_MOUSE) — трекпад: палец двигает курсор, двойной тап — нажатие,
 *     удержание — долгое нажатие, двойной тап с удержанием — перетаскивание.
 *  ▶ TikTok (MODE_FEED) — виртуальный палец в удобной точке: вверх/вниз — видео, влево/вправо — страницы,
 *     тап — пауза, два тапа — лайк, удержание — палец держится на краю (скорость ×2).
 *
 * Во всех режимах: два пальца — прокрутка вслед за пальцами (вертикально и, если включено,
 * горизонтально), тап двумя пальцами, щипок; три пальца — тап и свайпы. Если в режиме «Свайпы» к первому
 * пальцу добавился второй, начатое касание отменяется (P_CANCEL) — случайного нажатия не будет.
 * Движок не зависит от Android и проверяется тестами.
 */
class GestureEngine(private val sched: Sched, private val out: GestureOut) {
    var mode = MODE_MOUSE
    var tapToClick = false
    /** Два пальца влево/вправо листают страницы вживую (иначе — назначенные жесты TWO_LEFT/TWO_RIGHT). */
    var panHorizontal = true

    // пороги (dp, мс)
    var slop = 6f
    var tapTimeout = 260L
    var doubleTapTimeout = 320L
    var doubleTapSlop = 45f
    var longPressTimeout = 500L
    var dragHoldTimeout = 190L
    /** «Свайпы»: пока палец не ушёл дальше этого, касание на экране стоит неподвижно — удержание не дрожит. */
    var touchSlop = 5f
    /** «Свайпы»: палец стоит дольше — отклик «зажато». */
    var touchHoldMs = 450L
    /**
     * «Свайпы»: палец уже держат (дольше touchLockMs) — мёртвая зона шире. При долгом удержании палец
     * понемногу сползает, и без этого удержание превращалось бы в перетаскивание (в TikTok сбивалась бы ×2).
     */
    var touchLockMs = 300L
    var touchLockSlop = 14f
    var feedSlop = 10f
    var feedHoldMs = 180L

    private enum class S {
        IDLE, ONE_PENDING, SECOND_PENDING, MOVING, LONG_DONE, DRAGGING,
        D_TOUCH,
        T_PENDING, T_TOUCH,
        TWO_PENDING, SCROLLING, TWO_SWIPE, PINCHING, THREE_PENDING, DONE_WAIT,
    }

    private var state = S.IDLE
    private var downT = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var lastTapUpT = NEVER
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
    private var scrollAlongX = false
    private var anchorKind = A_TAP
    private var touchMoved = false
    private var timer: Any? = null

    val isIdle: Boolean get() = state == S.IDLE

    private fun cancelTimer() { sched.cancel(timer); timer = null }

    fun onDown(t: Long, x: Float, y: Float) {
        cancelTimer()
        maxPointers = 1
        downT = t; downX = x; downY = y
        lastX = x; lastY = y; lastT = t
        val near = hypot(x - lastTapX, y - lastTapY) < doubleTapSlop
        when (mode) {
            MODE_FEED -> {
                state = S.T_PENDING
                timer = sched.post(feedHoldMs) {
                    if (state == S.T_PENDING) {
                        state = S.T_TOUCH
                        anchorKind = A_HOLD
                        out.feedback(FB_HEAVY)
                        out.anchored(P_DOWN, A_HOLD, lastX, lastY)
                    }
                }
            }
            MODE_TOUCH -> {
                state = S.D_TOUCH
                touchMoved = false
                out.direct(P_DOWN, x, y)
                timer = sched.post(touchHoldMs) {
                    if (state == S.D_TOUCH && !touchMoved) out.feedback(FB_HEAVY)
                }
            }
            else -> if (near && t - lastTapUpT <= doubleTapTimeout) secondPending() else {
                state = S.ONE_PENDING
                timer = sched.post(longPressTimeout) {
                    if (state == S.ONE_PENDING) {
                        state = S.LONG_DONE
                        lastTapUpT = NEVER
                        out.feedback(FB_HEAVY)
                        out.longPress()
                    }
                }
            }
        }
    }

    /** Второе касание сразу после тапа: быстро отпустили — нажатие, держим или ведём — перетаскивание. */
    private fun secondPending() {
        state = S.SECOND_PENDING
        timer = sched.post(dragHoldTimeout) {
            if (state == S.SECOND_PENDING) {
                state = S.DRAGGING
                out.feedback(FB_HEAVY)
                out.dragStart()
            }
        }
    }

    private fun endSingle() {
        when (state) {
            S.DRAGGING -> out.dragEnd()
            // второй палец: начатый свайп завершаем, а неподвижное касание отменяем — это не нажатие
            S.D_TOUCH -> if (touchMoved) out.direct(P_UP, lastX, lastY) else out.direct(P_CANCEL, downX, downY)
            S.T_TOUCH -> out.anchored(P_UP, anchorKind, lastX - downX, lastY - downY)
            S.SCROLLING -> out.scrollEnd()
            else -> {}
        }
    }

    fun onPointerDown(t: Long, all: List<Ptr>) {
        val n = all.size
        maxPointers = max(maxPointers, n)
        cancelTimer()
        lastTapUpT = NEVER
        endSingle()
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
                    if (abs(tdy) >= abs(tdx)) startScroll(false, tdx, tdy)
                    else if (panHorizontal) startScroll(true, tdx, tdy)
                    else {
                        state = S.TWO_SWIPE
                        checkSwipe(tdx, tdy)
                    }
                }
            }
            S.SCROLLING -> if (scrollAlongX) out.scroll(c1 - lastCx, 0f) else out.scroll(0f, c2 - lastCy)
            S.TWO_SWIPE -> {
                if (!checkSwipe(tdx, tdy) && abs(tdy) > 30f && abs(tdy) > 2f * abs(tdx)) startScroll(false, tdx, tdy)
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

    /** Прокрутка двумя пальцами держится одной оси: вертикаль не «съезжает» вбок и наоборот. */
    private fun startScroll(alongX: Boolean, tdx: Float, tdy: Float) {
        state = S.SCROLLING
        scrollAlongX = alongX
        out.scrollStart()
        if (alongX) out.scroll(tdx, 0f) else out.scroll(0f, tdy)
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
        val fx = p.x - downX
        val fy = p.y - downY
        val dist = hypot(fx, fy)
        when (state) {
            // путь до порога не отправляем — курсор трогается без рывка
            S.ONE_PENDING -> if (dist > slop) { cancelTimer(); state = S.MOVING }
            S.SECOND_PENDING -> if (dist > slop) {
                cancelTimer()
                state = S.DRAGGING
                out.dragStart()
            }
            S.MOVING, S.LONG_DONE -> out.move(dx, dy, dt)
            S.DRAGGING -> out.dragMove(dx, dy)
            S.D_TOUCH -> {
                if (!touchMoved && dist > (if (t - downT > touchLockMs) touchLockSlop else touchSlop)) { touchMoved = true; cancelTimer() }
                if (touchMoved) out.direct(P_MOVE, p.x, p.y)
            }
            S.T_PENDING -> if (dist > feedSlop) {
                cancelTimer()
                anchorKind = if (abs(fy) >= abs(fx)) (if (fy < 0) A_UP else A_DOWN) else (if (fx < 0) A_LEFT else A_RIGHT)
                state = S.T_TOUCH
                out.anchored(P_DOWN, anchorKind, downX, downY)
                out.anchored(P_MOVE, anchorKind, fx, fy)
            }
            S.T_TOUCH -> if (anchorKind != A_HOLD) out.anchored(P_MOVE, anchorKind, fx, fy)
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
                // второй тап — нажатие; следующий быстрый тап даст ещё одно — на экране это двойной тап (лайк)
                out.feedback(FB_TICK)
                out.click()
                lastTapUpT = t; lastTapX = x; lastTapY = y
            }
            S.DRAGGING -> out.dragEnd()
            S.D_TOUCH -> if (touchMoved) out.direct(P_UP, x, y) else {
                if (t - downT <= tapTimeout) out.feedback(FB_TICK)
                out.direct(P_UP, downX, downY)
            }
            S.T_PENDING -> {
                out.feedback(FB_TICK)
                out.anchored(P_DOWN, A_TAP, downX, downY)
                out.anchored(P_UP, A_TAP, 0f, 0f)
            }
            S.T_TOUCH -> out.anchored(P_UP, anchorKind, x - downX, y - downY)
            else -> {}
        }
        state = S.IDLE
    }

    fun onCancel() {
        cancelTimer()
        if (state == S.D_TOUCH) out.direct(P_CANCEL, lastX, lastY) else endSingle()
        state = S.IDLE
        lastTapUpT = NEVER
    }

    private fun cx(a: List<Ptr>) = a.sumOf { it.x.toDouble() }.toFloat() / a.size
    private fun cy(a: List<Ptr>) = a.sumOf { it.y.toDouble() }.toFloat() / a.size
    private fun spread(a: List<Ptr>): Float = if (a.size < 2) 1f else hypot(a[0].x - a[1].x, a[0].y - a[1].y)

    companion object {
        const val MODE_MOUSE = 0
        const val MODE_TOUCH = 1
        const val MODE_FEED = 2

        const val FB_TICK = 1
        const val FB_HEAVY = 2
        const val FB_GESTURE = 3

        const val P_DOWN = 0
        const val P_MOVE = 1
        const val P_UP = 2
        const val P_CANCEL = 3

        // точки, куда TikTok-режим ставит виртуальный палец
        const val A_TAP = 0
        const val A_UP = 1
        const val A_DOWN = 2
        const val A_LEFT = 3
        const val A_RIGHT = 4
        const val A_HOLD = 5

        private const val NEVER = -10_000L
    }
}
