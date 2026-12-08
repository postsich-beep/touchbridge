package ua.touchbridge.pad

import ua.touchbridge.core.Gest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Таймеры движка (в приложении — Handler, в тестах — ручные часы). */
interface Sched {
    fun post(delayMs: Long, r: () -> Unit): Any
    fun cancel(token: Any?)
}

/** Палец: координаты в dp относительно области тачпада. */
class Ptr(val id: Int, val x: Float, val y: Float)

/** Что распознал движок. Координаты и сдвиги — в dp тачпада. */
interface GestureOut {
    /** Началось новое касание (первый палец лёг). */
    fun begin() {}
    fun move(dx: Float, dy: Float, dtMs: Long)
    /** Вернуть курсор туда, где он был в начале касания: первый палец начинал жест двумя пальцами. */
    fun rewind() {}
    fun click()
    fun longPress()
    fun dragStart()
    fun dragMove(dx: Float, dy: Float)
    fun dragEnd()
    /** Прокрутка двумя пальцами вслед за пальцами; x, y — где лежат пальцы. */
    fun scrollStart(x: Float, y: Float)
    fun scroll(dx: Float, dy: Float)
    fun scrollEnd()
    /** Мазок двумя пальцами — один шаг. d — путь по оси со знаком, ms — время, x, y — где пальцы. */
    fun flick(alongX: Boolean, d: Float, ms: Long, x: Float, y: Float)
    fun pinch(scale: Float)
    fun gesture(g: Gest)
    /** Режим ① «Экран»: касание в этой точке тачпада (фаза P_DOWN / P_MOVE / P_UP / P_CANCEL). */
    fun direct(phase: Int, x: Float, y: Float)
    /** Режим ③ «Лента»: тап или удержание виртуальным пальцем; kind — A_TAP / A_HOLD; x, y — где палец. */
    fun anchored(phase: Int, kind: Int, x: Float, y: Float)
    /** Режим ③ «Лента»: один шаг — A_UP (следующее видео), A_DOWN (предыдущее), A_LEFT / A_RIGHT. */
    fun step(dir: Int)
    fun feedback(kind: Int)
    /**
     * Режим ③: чем кончилось касание — для журнала (1.8). how — HOW_* (каким путём сделан шаг) или
     * NOTE_MISS (палец двигался, а шага нет), NOTE_HOLD_MOVED (×2 держали и вели, но мало для шага);
     * ms — от касания, dx, dy — путь пальца (dp).
     */
    fun feedNote(how: Int, ms: Long, dx: Float, dy: Float) {}
    /** Жест только в Pro (08.12): LOCK_MULTI — два и три пальца. Интерфейс подскажет. */
    fun locked(what: Int) {}
}

/**
 * Распознавание жестов тачпада. Три режима одного пальца:
 *
 *  ① «Экран» (MODE_TOUCH) — тачпад и есть экран, только уменьшенный. Никаких догадок: палец коснулся —
 *     на экране в этом же месте началось касание, ведёт — касание движется, держит — держится,
 *     отпустил — отпущено.
 *  ② «Мышь» (MODE_MOUSE) — трекпад: палец двигает курсор, двойной тап — нажатие,
 *     удержание — долгое нажатие, двойной тап с удержанием — перетаскивание.
 *  ③ «Лента» (MODE_FEED) — для лент коротких видео. Любое движение вверх или вниз от 8 dp — сразу один
 *     шаг (следующее / предыдущее видео), как бы ни вёл палец: коротко, длинно, медленно, с края,
 *     по дуге. Дальше до отрыва палец ничего не делает. Вбок — только явное горизонтальное движение.
 *     Тап — пауза, два тапа — лайк, палец стоит — ×2, пока держите. Число пальцев не важно.
 *     ×2 — когда палец простоял 0,6 с (1.8.1; было 0,35). После 1,25 с касания шаг — от быстрого движения
 *     или (1.8) когда палец увели на 36 dp за 1,5 с.
 *
 * Два пальца в ① и ②: короткий мазок — один шаг (FLICK; вбок — «Назад» / «Вперёд»), ведение дольше
 * 0,1 с — лента идёт за пальцами, отпустили на ходу — докручивается сама. Если второй палец лёг в
 * первые 0,15 с, начало движения первого засчитывается в жест, а курсор возвращается на место
 * (в ① начатое касание отменяется). Тап двумя пальцами — только если пальцы почти не сдвинулись.
 * Щипок — масштаб; три пальца — по настройке. Движок не зависит от Android и проверяется тестами.
 */
class GestureEngine(private val sched: Sched, private val out: GestureOut) {
    var mode = MODE_MOUSE
        set(v) { if (field != v && state != S.IDLE) onCancel(); field = v }
    var tapToClick = false
    /** Два пальца влево/вправо медленно — листают страницы вживую (иначе — жесты TWO_LEFT/TWO_RIGHT). */
    var panHorizontal = true
    /** Жесты тремя пальцами (по умолчанию выключены: случайный тап выбрасывал на рабочий стол). */
    var threeFingers = false
    /** Два и больше пальцев в ① и ② (08.12: Pro). Без них второй палец заканчивает жест, ничего не делая. */
    var multi = true

    // пороги (dp, мс)
    var slop = 6f
    var tapTimeout = 260L
    var doubleTapTimeout = 320L
    var doubleTapSlop = 45f
    var longPressTimeout = 500L
    var dragHoldTimeout = 190L
    /** ①: пока палец не ушёл дальше этого, касание на экране стоит неподвижно — удержание не дрожит. */
    var touchSlop = 5f
    var touchHoldMs = 450L
    /** ①: палец уже держат (дольше touchLockMs) — мёртвая зона шире, удержание не срывается от сползания. */
    var touchLockMs = 300L
    var touchLockSlop = 14f

    /** Второй палец в это время после первого — всё касание считается жестом двумя пальцами. */
    var secondFingerMs = 150L
    /** Два пальца: центр сдвинулся на столько — выбирается ось. */
    var axisSlop = 4f
    /** Два пальца на тачпаде дольше этого (или прошли больше liveDist) — лента идёт за пальцами вживую. */
    var flickMaxMs = 100L
    /** Вбок мазок — «Назад/Вперёд», если пальцы на тачпаде не дольше этого; медленнее — листание вживую. */
    var sideFlickMs = 160L
    var liveDist = 30f
    var flickMin = 5f
    var sideFlickMin = 7.5f

    /**
     * ③: вверх/вниз — шаг сразу, как палец ушёл на feedStep; вбок — когда ушёл вбок на feedSide (или отпущен
     * после feedStep). Граница — наклон: вертикально, если |dy| ≥ feedSlope·|dx| (≈39° от горизонтали).
     * Так боковой свайп с обычным для большого пальца уводом вверх (до ~35°) остаётся боковым, а свайп вверх
     * даже сильно наискосок (до ~50° от вертикали) — следующим видео.
     */
    var feedStep = 8f
    /** 1.8.1: было 16 — дуга большого пальца уходила в «профиль / назад» раньше, чем вверх. */
    var feedSide = 24f
    var feedSlope = 0.8f
    var feedSideMs = 1000L
    /**
     * ③: палец стоит (сдвиг не больше feedHoldSlop) feedHoldMs — удержание (×2). 1.8.1: было 350 — большой палец
     * часто лежит 0,3–0,6 с перед свайпом, ×2 успевал включиться на экране, и свайп ждал, пока его снимут
     * (консилиум 07.12: главная причина «свайп — пауза — листание»). Теперь ×2 — от 0,6 с.
     */
    var feedHoldMs = 600L
    var feedHoldSlop = 6f
    /** ③: палец лёг и «расплющился» дальше feedHoldSlop, но не шагнул и потом замер (≤ feedStillSlop за feedStillMs) — тоже ×2. */
    var feedHoldSettle = 12f
    var feedStillSlop = 1.5f
    var feedStillMs = 150L
    /** ③: отпустили быстро, не дойдя до feedStep: от feedFlick и в пределах 45° от вертикали — тоже шаг. */
    var feedFlick = 5f
    var feedFlickMs = 400L
    /** Тап (пауза) — отпустили до этого; с feedHoldMs до него — короткий «мёртвый» промежуток, не больше 50 мс. */
    var feedTapMs = 550L
    /** ③ во время ×2: шаг только от быстрого движения — feedStep за feedHoldWinMs; медленное сползание не листает. */
    var feedHoldWinMs = 150L
    /** Первые feedHoldLockMs касания (и при ×2) шаг — от обычного сдвига на feedStep; дальше — см. ниже. */
    var feedHoldLockMs = 1250L
    /**
     * ③ во время ×2 (1.8): палец увели так далеко за feedHoldFarMs — это свайп, даже медленный. Раньше после
     * секунды удержания медленный свайп не листал совсем («свайп не срабатывает»); сползание пальца на ×2 —
     * единицы dp за секунды (тест H1: 10 dp за 2 с), до этого порога ему далеко.
     */
    var feedHoldFar = 36f
    /** ③ ×2: этот путь нужно пройти за столько — сползание пальца за десятки секунд ×2 не срывает. */
    var feedHoldFarMs = 1500L
    /**
     * ③ (1.9): «коснулся и чуть-чуть повёл» — тоже шаг (жалоба 08.12: «то считается, то не считается»). Сдвиг
     * вверх/вниз на feedNudge от точки, где палец «сел» (среднее отсчётов второй половины первых feedSettleMs:
     * в них подушечка расплющивается, центр касания сам уходит на несколько dp), — шаг, при движении (по среднему
     * двух отсчётов) и при отпускании, как бы долго ни держали. И там и там нужен ход, а не один скачок: и
     * предыдущий отсчёт уже сдвинут в ту же сторону хотя бы на треть feedNudge — отрыв пальца (последний отсчёт
     * уезжает на 2–3 dp) и дрожь тап в шаг не превращают. Быстрый мазок на отпускании (feedFlick от точки
     * касания) засчитывается, только если и после «посадки» палец прошёл feedFlickAfter в ту же сторону — иначе
     * это было одно расплющивание, тап.
     */
    var feedNudge = 3.5f
    var feedSettleMs = 60L
    var feedFlickAfter = 1.5f

    private enum class S {
        IDLE, ONE_PENDING, SECOND_PENDING, MOVING, LONG_DONE, DRAGGING,
        D_TOUCH,
        F_PENDING, F_HOLD, F_DONE,
        TWO_PENDING, TWO_AXIS, SCROLLING, TWO_SWIPE, PINCHING, THREE_PENDING, DONE_WAIT,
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
    private var touchMoved = false
    private var feedMax = 0f
    private var refX = 0f
    private var refY = 0f
    private var refT = 0L
    /** ③: где палец был, когда началось удержание (×2). */
    private var holdX = 0f
    private var holdY = 0f
    /** ③ ×2: откуда считать путь feedHoldFar (раз в feedHoldFarMs — заново). */
    private var farX = 0f
    private var farY = 0f
    private var farT = 0L
    /** ③: точка «посадки» пальца (см. feedNudge) и когда начинать её искать. */
    private var ancX = 0f
    private var ancY = 0f
    private var ancSet = false
    private var settleT = 0L
    /** Сколько отсчётов в среднем точки посадки (0 — пока только последний отсчёт, вторая половина не началась). */
    private var ancN = 0
    /** ③: отсчёт перед последним — «ход», а не скачок (см. feedNudge). */
    private var fpX = 0f
    private var fpY = 0f
    private var timer: Any? = null

    val isIdle: Boolean get() = state == S.IDLE

    private fun cancelTimer() { sched.cancel(timer); timer = null }

    fun onDown(t: Long, x: Float, y: Float) {
        cancelTimer()
        maxPointers = 1
        downT = t; downX = x; downY = y
        lastX = x; lastY = y; lastT = t
        out.begin()
        val near = hypot(x - lastTapX, y - lastTapY) < doubleTapSlop
        when (mode) {
            MODE_FEED -> {
                state = S.F_PENDING
                feedMax = 0f
                ancX = x; ancY = y; ancSet = false; settleT = t; ancN = 0
                fpX = x; fpY = y
                timer = sched.post(feedHoldMs) { holdCheck(true) }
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

    fun onPointerDown(t: Long, all: List<Ptr>) {
        val n = all.size
        maxPointers = max(maxPointers, n)
        if (mode == MODE_FEED) { rebaseFeed(all, t); return }
        cancelTimer()
        lastTapUpT = NEVER
        if (!multi) {
            // без Pro — один палец: начатое отпускаем как есть, дальше до отрыва — ничего
            when (state) {
                S.DRAGGING -> out.dragEnd()
                S.D_TOUCH -> out.direct(P_CANCEL, downX, downY)
                else -> {}
            }
            if (state != S.DONE_WAIT) out.locked(LOCK_MULTI)
            state = S.DONE_WAIT
            return
        }
        // первый палец успел начать что-то сам — решаем, что с этим делать
        val early = n == 2 && t - downT <= secondFingerMs
        // где первый палец сейчас (последнее его движение могло не дойти до движка отдельным событием)
        all.minByOrNull { hypot(it.x - lastX, it.y - lastY) }?.let { if (state == S.ONE_PENDING || state == S.MOVING || state == S.D_TOUCH) { lastX = it.x; lastY = it.y } }
        var creditX = 0f
        var creditY = 0f
        when (state) {
            S.ONE_PENDING, S.MOVING -> if (early) {
                out.rewind()
                creditX = lastX - downX; creditY = lastY - downY
            }
            S.D_TOUCH -> if (early) {
                out.direct(P_CANCEL, downX, downY)
                creditX = lastX - downX; creditY = lastY - downY
            } else if (touchMoved && hypot(lastX - downX, lastY - downY) > touchLockSlop) out.direct(P_UP, lastX, lastY) else out.direct(P_CANCEL, downX, downY)
            S.DRAGGING -> out.dragEnd()
            S.SCROLLING -> out.scrollEnd()
            else -> {}
        }
        when {
            n == 2 -> {
                state = S.TWO_PENDING
                multiStartT = t
                lastCx = cx(all); lastCy = cy(all)
                startCx = lastCx - creditX; startCy = lastCy - creditY
                startSpread = max(spread(all), 1f)
                lastSpread = startSpread
            }
            n == 3 && threeFingers -> {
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
        if (mode == MODE_FEED) { moveFeed(t, cx(all), cy(all)); return }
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
                } else if ((travel >= axisSlop && max(abs(tdx), abs(tdy)) >= 1.2f * min(abs(tdx), abs(tdy))) || travel >= 10f) {
                    // ось выбрана; решаем, мазок это или ведение
                    state = S.TWO_AXIS
                    scrollAlongX = abs(tdx) > abs(tdy)
                    val wait = (multiStartT + (if (scrollAlongX) sideFlickMs else flickMaxMs) - t).coerceAtLeast(1)
                    timer = sched.post(wait) { if (state == S.TWO_AXIS) goLive() }
                    lastCx = c1; lastCy = c2
                    checkLive(t, tdx, tdy)
                }
            }
            S.TWO_AXIS -> { lastCx = c1; lastCy = c2; checkLive(t, tdx, tdy) }
            S.SCROLLING -> if (scrollAlongX) out.scroll(c1 - lastCx, 0f) else out.scroll(0f, c2 - lastCy)
            S.TWO_SWIPE -> {
                if (!checkSwipe(tdx, tdy) && abs(tdy) > 30f && abs(tdy) > 2f * abs(tdx)) {
                    scrollAlongX = false
                    startLive(tdx, tdy)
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

    /**
     * Ведение по вертикали: дольше 0,1 с или дальше 30 dp — лента идёт за пальцами (быстрый длинный мазок
     * докрутится сам). По горизонтали вживую листаем только после 0,16 с: быстрый мазок вбок — «Назад».
     */
    private fun checkLive(t: Long, tdx: Float, tdy: Float) {
        if (scrollAlongX) { if (t - multiStartT > sideFlickMs) goLive() }
        else if (t - multiStartT > flickMaxMs || abs(tdy) > liveDist) goLive()
    }

    private fun goLive() {
        cancelTimer()
        val tdx = lastCx - startCx
        val tdy = lastCy - startCy
        if (scrollAlongX && !panHorizontal) {
            state = S.TWO_SWIPE
            checkSwipe(tdx, tdy)
        } else startLive(tdx, tdy)
    }

    /** Прокрутка двумя пальцами держится одной оси: вертикаль не «съезжает» вбок и наоборот. */
    private fun startLive(tdx: Float, tdy: Float) {
        state = S.SCROLLING
        out.scrollStart(lastCx, lastCy)
        if (scrollAlongX) out.scroll(tdx, 0f) else out.scroll(0f, tdy)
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

    /** Пальцы подняли, не начав ведение: это мазок — один шаг. */
    private fun flickNow(t: Long, alongX: Boolean) {
        val d = if (alongX) lastCx - startCx else lastCy - startCy
        if (alongX) {
            if (abs(d) >= sideFlickMin) {
                out.feedback(FB_GESTURE)
                out.gesture(if (d > 0) Gest.TWO_RIGHT else Gest.TWO_LEFT)
            }
        } else if (abs(d) >= flickMin) {
            out.feedback(FB_STEP)
            out.flick(false, d, t - multiStartT, lastCx, lastCy)
        }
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
                if (tapToClick) { state = S.DRAGGING; out.dragStart() } else { state = S.MOVING; lastTapUpT = NEVER }
            }
            S.MOVING, S.LONG_DONE -> out.move(dx, dy, dt)
            S.DRAGGING -> out.dragMove(dx, dy)
            S.D_TOUCH -> {
                if (!touchMoved && dist > (if (t - downT > touchLockMs) touchLockSlop else touchSlop)) { touchMoved = true; cancelTimer() }
                if (touchMoved) out.direct(P_MOVE, p.x, p.y)
            }
            else -> {}
        }
    }

    // ---------------------------------------------------------------- ③ Лента

    /** Сменилось число пальцев: точка отсчёта сдвигается так, чтобы путь не прыгнул. */
    private fun rebaseFeed(all: List<Ptr>, t: Long) {
        if (all.isEmpty()) return
        val nx = cx(all)
        val ny = cy(all)
        ancX += nx - lastX; ancY += ny - lastY
        // новый палец тоже «садится» — точку посадки ищем заново
        if (state == S.F_PENDING) { ancSet = false; settleT = t; ancN = 0 }
        fpX += nx - lastX; fpY += ny - lastY
        downX += nx - lastX; downY += ny - lastY
        refX += nx - lastX; refY += ny - lastY
        chkX += nx - lastX; chkY += ny - lastY
        holdX += nx - lastX; holdY += ny - lastY
        farX += nx - lastX; farY += ny - lastY
        lastX = nx; lastY = ny
    }

    private fun moveFeed(t: Long, x: Float, y: Float) {
        val px = lastX
        val py = lastY
        fpX = px; fpY = py
        lastX = x; lastY = y; lastT = t
        val fx = x - downX
        val fy = y - downY
        val dist = hypot(fx, fy)
        if (dist > feedMax) feedMax = dist
        if (state != S.F_PENDING && state != S.F_HOLD) return
        if (state == S.F_HOLD && t - downT > feedHoldLockMs) {
            // далеко увели (за последние ~1,5 с) — свайп, даже медленный
            val gx = x - farX; val gy = y - farY
            if (hypot(gx, gy) >= feedHoldFar) {
                val gv = abs(gy) >= feedSlope * abs(gx)
                fireStep(if (gv) (if (gy < 0) A_UP else A_DOWN) else (if (gx < 0) A_LEFT else A_RIGHT), HOW_HOLD_FAR)
                return
            }
            if (t - farT > feedHoldFarMs) { farX = x; farY = y; farT = t }
            if (t - refT > feedHoldWinMs) { refX = x; refY = y; refT = t; return }
            val hx = x - refX; val hy = y - refY
            val v = abs(hy) >= feedSlope * abs(hx)
            val d = when {
                v && hypot(hx, hy) >= feedStep -> if (hy < 0) A_UP else A_DOWN
                !v && abs(hx) >= feedSide -> if (hx < 0) A_LEFT else A_RIGHT
                else -> -1
            }
            if (d >= 0) fireStep(d, HOW_HOLD_FAST)
            return
        }
        val vertical = abs(fy) >= feedSlope * abs(fx)
        val dir = when {
            vertical && dist >= feedStep -> if (fy < 0) A_UP else A_DOWN
            !vertical && abs(fx) >= feedSide -> if (fx < 0) A_LEFT else A_RIGHT
            else -> -1
        }
        if (dir >= 0) { fireStep(dir, if (state == S.F_HOLD) HOW_HOLD_MOVE else HOW_MOVE); return }
        // «чуть-чуть повёл» — от точки посадки, по среднему двух последних отсчётов (дрожь ±2 dp гасится)
        if (state == S.F_PENDING) {
            if (!ancSet) {
                val age = t - settleT
                if (age > feedSettleMs) ancSet = true
                else {
                    // вторая половина «посадки» — среднее (одна дрожь точку не сдвигает); до неё — последний отсчёт
                    if (age * 2 < feedSettleMs) { ancX = x; ancY = y; ancN = 0 }
                    else if (ancN == 0) { ancX = x; ancY = y; ancN = 1 }
                    else { ancN++; ancX += (x - ancX) / ancN; ancY += (y - ancY) / ancN }
                    return
                }
            }
            val d = nudge((x + px) / 2, (y + py) / 2, py)
            if (d >= 0) fireStep(d, HOW_NUDGE)
        }
    }

    /** Сдвиг от точки посадки — шаг (A_UP / A_DOWN) или -1; prevY — предыдущий отсчёт: нужен ход, не скачок. */
    private fun nudge(x: Float, y: Float, prevY: Float): Int {
        val mx = x - ancX
        val my = y - ancY
        val pv = prevY - ancY
        if (abs(my) < feedNudge || abs(my) < feedSlope * abs(mx)) return -1
        if (pv * my <= 0f || abs(pv) < feedNudge / 3) return -1
        return if (my < 0) A_UP else A_DOWN
    }

    private var chkX = 0f
    private var chkY = 0f

    private fun holdCheck(first: Boolean) {
        if (state != S.F_PENDING) return
        val still = !first && hypot(lastX - chkX, lastY - chkY) <= feedStillSlop
        if (feedMax <= feedHoldSlop || (still && feedMax <= feedHoldSettle)) {
            state = S.F_HOLD
            refX = lastX; refY = lastY; refT = lastT
            holdX = lastX; holdY = lastY
            farX = lastX; farY = lastY; farT = lastT
            out.feedback(FB_HEAVY)
            out.anchored(P_DOWN, A_HOLD, lastX, lastY)
        } else if (feedMax <= feedHoldSettle) {
            chkX = lastX; chkY = lastY
            timer = sched.post(feedStillMs) { holdCheck(false) }
        }
    }

    private fun fireStep(dir: Int, how: Int) {
        cancelTimer()
        // удержание (×2) было — палец на экране убираем «отменой», не нажатием
        if (state == S.F_HOLD) out.anchored(P_CANCEL, A_HOLD, lastX, lastY)
        state = S.F_DONE
        // сначала команда, потом вибрация — шаг уходит на миллисекунду раньше
        out.step(dir)
        out.feedback(FB_STEP)
        out.feedNote(how, lastT - downT, lastX - downX, lastY - downY)
    }

    private fun upFeed(t: Long) {
        cancelTimer()
        val fx = lastX - downX
        val fy = lastY - downY
        when (state) {
            S.F_PENDING -> when {
                // «чуть-чуть повёл и отпустил» — шаг, сколько бы ни держали (до ×2)
                ancSet && nudge(lastX, lastY, fpY) >= 0 -> fireStep(nudge(lastX, lastY, fpY), HOW_NUDGE_UP)
                // короткий быстрый мазок, не дошедший до 8 dp, — тоже шаг (если не одно расплющивание)
                t - downT <= feedFlickMs && hypot(fx, fy) >= feedFlick && abs(fy) >= feedSlope * abs(fx) &&
                    (!ancSet || ((lastY - ancY) * fy > 0 && abs(lastY - ancY) >= feedFlickAfter)) -> fireStep(if (fy < 0) A_UP else A_DOWN, HOW_FLICK)
                // короткий мазок вбок (8–16 dp) — шаг вбок при отпускании
                t - downT <= feedSideMs && abs(fx) >= feedStep && abs(fy) < feedSlope * abs(fx) -> fireStep(if (fx < 0) A_LEFT else A_RIGHT, HOW_SIDE_UP)
                feedMax < feedStep && t - downT <= feedTapMs -> {
                    out.feedback(FB_TICK)
                    out.anchored(P_DOWN, A_TAP, downX, downY)
                    out.anchored(P_UP, A_TAP, downX, downY)
                }
                // палец двигался, а ни шага, ни тапа — промах: в журнал, по нему видно, какой порог мешает
                feedMax >= NOTE_MOVE_MIN -> out.feedNote(NOTE_MISS, t - downT, fx, fy)
                else -> {}
            }
            S.F_HOLD -> {
                out.anchored(P_UP, A_HOLD, lastX, lastY)
                val gx = lastX - holdX; val gy = lastY - holdY
                if (hypot(gx, gy) >= NOTE_HOLD_MIN) out.feedNote(NOTE_HOLD_MOVED, t - downT, gx, gy)
            }
            else -> {}
        }
        state = S.IDLE
    }

    // ----------------------------------------------------------------

    fun onPointerUp(t: Long, remaining: List<Ptr>) {
        val n = remaining.size
        if (mode == MODE_FEED) { rebaseFeed(remaining, t); return }
        when (state) {
            S.TWO_PENDING -> {
                cancelTimer()
                val travel = hypot(lastCx - startCx, lastCy - startCy)
                if (travel < flickMin) {
                    if (t - multiStartT < 320 && maxPointers == 2 && mode != MODE_TOUCH) {
                        out.feedback(FB_TICK)
                        out.gesture(Gest.TWO_TAP)
                    }
                } else flickNow(t, abs(lastCx - startCx) > abs(lastCy - startCy))
                state = S.DONE_WAIT
            }
            S.TWO_AXIS -> { cancelTimer(); flickNow(t, scrollAlongX); state = S.DONE_WAIT }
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
        if (mode == MODE_FEED) { upFeed(t); return }
        cancelTimer()
        when (state) {
            S.ONE_PENDING -> if (t - downT <= tapTimeout) {
                if (tapToClick) { out.feedback(FB_TICK); out.click() } else out.feedback(FB_LONE)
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
            S.SCROLLING -> out.scrollEnd()
            else -> {}
        }
        state = S.IDLE
    }

    fun onCancel() {
        cancelTimer()
        when (state) {
            S.D_TOUCH -> out.direct(P_CANCEL, lastX, lastY)
            S.F_HOLD -> out.anchored(P_CANCEL, A_HOLD, lastX, lastY)
            S.DRAGGING -> out.dragEnd()
            S.SCROLLING -> out.scrollEnd()
            else -> {}
        }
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
        const val FB_STEP = 4
        /** ②: одиночный тап без «Одиночный тап — нажатие» — ничего не нажал (лёгкий отклик и подсказка). */
        const val FB_LONE = 5

        const val P_DOWN = 0
        const val P_MOVE = 1
        const val P_UP = 2
        const val P_CANCEL = 3

        // ③ Лента: виды касаний и направления шагов
        const val A_TAP = 0
        const val A_UP = 1
        const val A_DOWN = 2
        const val A_LEFT = 3
        const val A_RIGHT = 4
        const val A_HOLD = 5

        /** locked(): два и три пальца — в Pro. */
        const val LOCK_MULTI = 1

        // ③: каким путём сделан шаг (feedNote) — для журнала
        const val HOW_MOVE = 1
        const val HOW_FLICK = 2
        const val HOW_SIDE_UP = 3
        const val HOW_HOLD_MOVE = 4
        const val HOW_HOLD_FAST = 5
        const val HOW_HOLD_FAR = 6
        /** 1.9: «чуть-чуть повёл» — при движении / при отпускании. */
        const val HOW_NUDGE = 7
        const val HOW_NUDGE_UP = 8
        /** Палец двигался (от NOTE_MOVE_MIN), а шага нет. */
        const val NOTE_MISS = 10
        /** ×2 держали и вели (от NOTE_HOLD_MIN), но шага нет. */
        const val NOTE_HOLD_MOVED = 11
        private const val NOTE_MOVE_MIN = 4f
        private const val NOTE_HOLD_MIN = 12f

        private const val NEVER = -10_000L
    }
}
