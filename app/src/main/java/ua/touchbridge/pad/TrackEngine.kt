package ua.touchbridge.pad

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Выход тачпада для компьютера (режим «Компьютер»). Сдвиги курсора — уже с ускорением. */
interface TrackOut {
    fun move(dx: Float, dy: Float)
    /** Тот же сдвиг, но с отрезком времени пальца [t0, t1] — чтобы отдать его плавно (HidPace). */
    fun moveSpan(t0: Long, t1: Long, dx: Float, dy: Float) = move(dx, dy)
    /** Палец коснулся — можно заранее «разбудить» канал. */
    fun touchStart() {}
    /** b: 1 — левая, 2 — правая, 4 — средняя кнопка. */
    fun button(b: Int, down: Boolean)
    /** Прокрутка: wy > 0 — как колесо «от себя» (вверх), wx > 0 — вправо. Единицы — dp пальцев × скорость. */
    fun scroll(wx: Float, wy: Float)
    /** Щипок: +1 — приблизить на шаг, −1 — отдалить. */
    fun zoom(step: Int)
    /** Мазок 3 или 4 пальцами; dir — куда ушли пальцы (DIR_*). */
    fun swipe(fingers: Int, dir: Int)
    /** Тап тремя и более пальцами (1 и 2 — клик и правый клик — движок делает сам). */
    fun tap(fingers: Int)
    /** Жест из Pro, а Pro не куплен — подсказать (не чаще, чем решит интерфейс). */
    fun proOnly(what: Int) {}
    fun haptic(kind: Int) {}
}

/**
 * Тачпад компьютера «как у MacBook» (1.2). Отдельно от GestureEngine (тот управляет телефоном): здесь
 * всё ради курсора и окон компьютера.
 *
 *  · 1 палец — курсор с ускорением (быстрее ведёшь — дальше едет). Тап — клик. Тап и сразу снова коснуться
 *    и вести — перетаскивание (второе касание без движения — двойной клик). Долгое касание — правый клик.
 *  · 2 пальца — прокрутка (Pro: с инерцией — отпустил на ходу, страница докатывается и останавливается
 *    касанием). Тап двумя — правый клик. Pro: щипок — масштаб.
 *  · 3 пальца (Pro) — мазок вверх / вниз / влево / вправо — действие по профилю ОС; или, если включено,
 *    перетаскивание тремя пальцами (как в macOS), тогда мазки — четырьмя. Тап тремя — средняя кнопка.
 *  · 4 пальца (Pro) — свои четыре мазка.
 *
 * Пальцы, легшие в первые [joinMs], считаются одним жестом. Пока палец не ушёл дальше [slop], курсор
 * стоит (тап не сдвигает курсор), а дальше догоняет весь путь сразу — без задержки. Движок не зависит
 * от Android и проверяется тестами.
 */
class TrackEngine(private val sched: Sched, private val out: TrackOut) {
    var pro = false
    /** Прокрутка двумя пальцами (08.12: Pro); без неё два пальца — только правый клик тапом. */
    var scrollOn = true
    /** Скорость курсора (1 — обычная). */
    var speed = 1f
    /** Ускорение 0…1: 0 — курсор идёт ровно за пальцем, 1 — как трекпад Mac (быстрый мазок — через весь экран). */
    var accel = 0.6f
    /** Естественная прокрутка (содержимое идёт за пальцами, как на Mac и современных ноутбуках). */
    var natural = true
    var scrollSpeed = 1f
    /** Pro: инерция прокрутки. */
    var momentum = true
    var longPressRight = true
    /** Pro: перетаскивание тремя пальцами (мазки окон тогда — четырьмя). */
    var threeDrag = false

    // пороги (dp, мс). 1.6: порог старта 8 → 6 dp (как у пульта, GestureEngine) — курсор трогается раньше
    var slop = 6f
    var tapMs = 300L
    var multiTapMs = 380L
    var dragWindowMs = 300L
    var dragWindowDist = 48f
    var longMs = 550L
    var joinMs = 200L
    var scrollSlop = 5f
    var pinchSlop = 22f
    var swipeDist = 40f
    var baseGain = 1.8f
    /** Шаг масштаба: на сколько должно измениться расстояние между пальцами (в разах). */
    var zoomRatio = 1.18f
    var momentumDecay = 0.94f
    var momentumMinV = 0.25f
    /** Сгладить дрожание касания (фильтр «1 евро»). */
    var smoothing = true
    /** За сколько мс курсор догоняет путь, пройденный до начала движения (≈ порог касания). 1.6: 40 → 24 мс. */
    var catchUpMs = 24L
    var tickMs = 16L

    private enum class S { IDLE, ONE, ONE_MOVE, LONG_DONE, DRAG_PENDING, DRAG, MULTI, SCROLL, PINCH, DRAG3, DONE }

    private var state = S.IDLE
    private val start = HashMap<Int, FloatArray>()
    private val cur = HashMap<Int, FloatArray>()
    private var downT = 0L
    private var maxFingers = 0
    private var maxMove = 0f
    private var primary = -1

    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var smoothV = 0f
    private val fx = OneEuro()
    private val fy = OneEuro()

    private var lastTapUpT = NEVER
    private var lastTapX = 0f
    private var lastTapY = 0f

    private var multiT = 0L
    private var multiN = 0
    private var c0x = 0f
    private var c0y = 0f
    private var d0 = 0f
    private var lcx = 0f
    private var lcy = 0f
    private var zoomDone = 0
    private var tapCandidate = false
    private var hinted = false

    /** Ось прокрутки: 0 — свободно, 1 — только вертикаль, 2 — только горизонталь. */
    private var axis = 0
    private val vt = LongArray(VN)
    private val vx = FloatArray(VN)
    private val vy = FloatArray(VN)
    private var vHead = 0
    private var vCount = 0
    private var sumX = 0f
    private var sumY = 0f

    private var timer: Any? = null
    private var mTimer: Any? = null
    private var mvx = 0f
    private var mvy = 0f
    private var mLeft = 0

    private var buttonHeld = 0

    val idle: Boolean get() = state == S.IDLE
    val coasting: Boolean get() = mTimer != null

    // ------------------------------------------------------------------ касания

    fun down(t: Long, p: Ptr) {
        stopMomentum()
        cancelTimer()
        start.clear(); cur.clear()
        start[p.id] = floatArrayOf(p.x, p.y); cur[p.id] = floatArrayOf(p.x, p.y)
        primary = p.id
        downT = t
        maxFingers = 1
        maxMove = 0f
        tapCandidate = false
        hinted = false
        lastX = p.x; lastY = p.y; lastT = t; smoothV = 0f
        if (t - lastTapUpT <= dragWindowMs && hypot(p.x - lastTapX, p.y - lastTapY) <= dragWindowDist) {
            // тап и снова коснулись — нажимаем сразу: отпустят — двойной клик, поведут — перетаскивание
            state = S.DRAG_PENDING
            press(1)
        } else {
            state = S.ONE
            if (longPressRight) timer = sched.post(longMs) { onLong() }
        }
    }

    fun pointerDown(t: Long, all: List<Ptr>) {
        for (p in all) {
            if (!start.containsKey(p.id)) start[p.id] = floatArrayOf(p.x, p.y)
            cur[p.id] = floatArrayOf(p.x, p.y)
        }
        maxFingers = max(maxFingers, all.size)
        when (state) {
            S.ONE, S.ONE_MOVE -> { cancelTimer(); beginMulti(t, all, fresh = true) }
            S.DRAG_PENDING -> { release(); beginMulti(t, all, fresh = true) }
            S.MULTI -> if (t - multiT <= joinMs) beginMulti(t, all, fresh = false)
            else -> {}
        }
    }

    fun move(t: Long, all: List<Ptr>) {
        for (p in all) {
            cur[p.id] = floatArrayOf(p.x, p.y)
            val s = start[p.id] ?: continue
            maxMove = max(maxMove, hypot(p.x - s[0], p.y - s[1]))
        }
        when (state) {
            S.ONE -> {
                val p = all.firstOrNull { it.id == primary } ?: return
                val s = start[p.id] ?: return
                if (hypot(p.x - s[0], p.y - s[1]) > slop) {
                    cancelTimer()
                    state = S.ONE_MOVE
                    // курсор догоняет весь путь с начала касания — не скачком, а плавно за [catchUpMs]
                    startPointer(s[0], s[1])
                    pointer(t, p.x, p.y, catchUpMs)
                }
            }
            S.ONE_MOVE, S.DRAG -> all.firstOrNull { it.id == primary }?.let { pointer(t, it.x, it.y) }
            S.LONG_DONE -> {
                val p = all.firstOrNull { it.id == primary } ?: return
                if (hypot(p.x - lastX, p.y - lastY) > slop) { state = S.ONE_MOVE; startPointer(lastX, lastY); pointer(t, p.x, p.y, catchUpMs) }
            }
            S.DRAG_PENDING -> {
                val p = all.firstOrNull { it.id == primary } ?: return
                val s = start[p.id] ?: return
                if (hypot(p.x - s[0], p.y - s[1]) > slop) {
                    state = S.DRAG
                    startPointer(s[0], s[1])
                    pointer(t, p.x, p.y, catchUpMs)
                }
            }
            S.MULTI -> decide(t)
            S.SCROLL -> {
                val (cx, cy) = centroid()
                var dx = cx - lcx
                var dy = cy - lcy
                lcx = cx; lcy = cy
                if (axis == 1) dx = 0f else if (axis == 2) dy = 0f
                emitScroll(t, dx, dy)
            }
            S.PINCH -> {
                val d = spread()
                if (d0 <= 1f || d <= 1f) return
                val steps = (ln(d / d0) / ln(zoomRatio)).toInt()
                while (zoomDone < steps) { zoomDone++; out.zoom(+1) }
                while (zoomDone > steps) { zoomDone--; out.zoom(-1) }
            }
            S.DRAG3 -> {
                val (cx, cy) = centroid()
                pointer(t, cx, cy)
            }
            else -> {}
        }
    }

    fun pointerUp(t: Long, remaining: List<Ptr>) {
        val keep = remaining.map { it.id }.toSet()
        cur.keys.retainAll(keep)
        when (state) {
            S.MULTI -> { tapCandidate = true; state = S.DONE }
            S.SCROLL -> { endScroll(t); state = S.DONE }
            S.PINCH -> state = S.DONE
            S.DRAG3 -> { release(); state = S.DONE }
            S.DRAG, S.ONE_MOVE, S.ONE, S.LONG_DONE, S.DRAG_PENDING ->
                if (primary !in keep) { cancelTimer(); release(); state = S.DONE }
            else -> {}
        }
    }

    fun up(t: Long, p: Ptr?) {
        cancelTimer()
        val quick = t - downT <= tapMs
        when (state) {
            S.ONE -> if (quick) {
                press(1); release()
                lastTapUpT = t
                start[primary]?.let { lastTapX = it[0]; lastTapY = it[1] }
            } else lastTapUpT = NEVER
            S.DRAG_PENDING -> {
                release()
                // третий тап подряд — тройной клик (выделить абзац)
                if (quick) lastTapUpT = t else lastTapUpT = NEVER
            }
            S.DRAG -> { release(); lastTapUpT = NEVER }
            S.MULTI -> { tapCandidate = true; finishTap(t) }
            S.DONE -> finishTap(t)
            S.SCROLL -> endScroll(t)
            S.DRAG3 -> release()
            else -> lastTapUpT = NEVER
        }
        state = S.IDLE
        start.clear(); cur.clear()
    }

    /** Касание отменено системой — отпустить всё, что держим. */
    fun cancel() {
        cancelTimer()
        stopMomentum()
        release()
        state = S.IDLE
        start.clear(); cur.clear()
        lastTapUpT = NEVER
    }

    /** Остановить инерцию (например, связь пропала). */
    fun stopMomentum() {
        sched.cancel(mTimer); mTimer = null
        mvx = 0f; mvy = 0f
    }

    // ------------------------------------------------------------------ один палец

    private fun onLong() {
        timer = null
        if (state != S.ONE) return
        press(2); release()
        out.haptic(HAPTIC_CLICK)
        state = S.LONG_DONE
        lastTapUpT = NEVER
        cur[primary]?.let { lastX = it[0]; lastY = it[1] }
    }

    /** Начало ведения курсора из точки (x, y): фильтр дрожания стартует оттуда. */
    private fun startPointer(x: Float, y: Float) {
        fx.reset(x, lastT); fy.reset(y, lastT)
        lastX = x; lastY = y
    }

    /**
     * Палец (или центр трёх пальцев) в точке (x, y) в момент t: сгладить дрожание фильтром «1 евро»,
     * посчитать скорость, применить ускорение и отдать сдвиг вместе с его отрезком времени — HidPace
     * разложит его по отчётам ровно. glideMs > 0 — растянуть этот сдвиг на столько (догоняющий ход).
     */
    private fun pointer(t: Long, x: Float, y: Float, glideMs: Long = 0L) {
        val nx = if (smoothing) fx.filter(x, t) else x
        val ny = if (smoothing) fy.filter(y, t) else y
        val dx = nx - lastX
        val dy = ny - lastY
        lastX = nx; lastY = ny
        val t0 = lastT
        val dt = max(t - t0, 1L)
        lastT = t
        val dist = hypot(dx, dy)
        if (dist == 0f) return
        // скорость сглажена по времени (~25 мс): ускорение не «дёргается» от точки к точке
        val a = 1f - exp(-dt / 25f)
        smoothV += a * (dist / dt - smoothV)
        val g = gainFor(smoothV)
        if (glideMs > 0) out.moveSpan(t, t + glideMs, dx * g, dy * g) else out.moveSpan(t0, t, dx * g, dy * g)
    }

    /** Ускорение: v — скорость пальца, dp/мс. Медленно — точно, быстро — далеко; без ступенек. */
    fun gainFor(v: Float): Float {
        val k = ((v - 0.08f) / 1.0f).coerceIn(0f, 1f)
        // плавный переход (smoothstep), чтобы не было излома на границах
        val sk = k * k * (3f - 2f * k)
        return baseGain * speed * (1f + accel * 2.6f * sk)
    }

    // ------------------------------------------------------------------ несколько пальцев

    private fun beginMulti(t: Long, all: List<Ptr>, fresh: Boolean) {
        if (fresh) multiT = t
        state = S.MULTI
        multiN = all.size
        val (cx, cy) = centroid()
        c0x = cx; c0y = cy; lcx = cx; lcy = cy
        d0 = spread()
        zoomDone = 0
        if (multiN >= 5) state = S.DONE
    }

    private fun decide(t: Long) {
        val (cx, cy) = centroid()
        val dcx = cx - c0x
        val dcy = cy - c0y
        val dc = hypot(dcx, dcy)
        val dd = spread() - d0
        when (multiN) {
            2 -> when {
                abs(dd) > pinchSlop && abs(dd) > dc * 1.2f -> {
                    if (pro) { state = S.PINCH; zoomDone = 0 }
                    else if (abs(dd) > pinchSlop * 2 && !hinted) { hinted = true; out.proOnly(PRO_PINCH) }
                }
                dc > scrollSlop && !scrollOn -> {
                    // без Pro прокрутки нет: жест закончен (тап двумя — правый клик — уже не получится, палец ушёл)
                    if (dc > scrollSlop * 3) {
                        state = S.DONE
                        if (!hinted) { hinted = true; out.proOnly(PRO_SCROLL) }
                    }
                }
                dc > scrollSlop -> {
                    state = S.SCROLL
                    axis = when { abs(dcy) > 2 * abs(dcx) -> 1; abs(dcx) > 2 * abs(dcy) -> 2; else -> 0 }
                    vCount = 0; sumX = 0f; sumY = 0f
                    lcx = cx; lcy = cy
                    emitScroll(t, if (axis == 1) 0f else dcx, if (axis == 2) 0f else dcy)
                }
            }
            3, 4 -> {
                if (multiN == 3 && threeDrag && pro) {
                    if (dc > slop) {
                        state = S.DRAG3
                        press(1)
                        lastT = multiT
                        smoothV = 0f
                        startPointer(c0x, c0y)
                        pointer(t, cx, cy, catchUpMs)
                    }
                } else if (dc > swipeDist) {
                    val dir = if (abs(dcx) > abs(dcy)) (if (dcx < 0) DIR_LEFT else DIR_RIGHT) else (if (dcy < 0) DIR_UP else DIR_DOWN)
                    if (pro) { out.swipe(multiN, dir); out.haptic(HAPTIC_GESTURE) } else out.proOnly(PRO_SWIPE)
                    state = S.DONE
                }
            }
        }
    }

    private fun finishTap(t: Long) {
        if (!tapCandidate) return
        tapCandidate = false
        if (t - downT > multiTapMs || maxMove > slop * 1.5f) return
        when {
            maxFingers == 2 -> { press(2); release() }
            maxFingers >= 3 -> if (pro) out.tap(maxFingers) else out.proOnly(PRO_SWIPE)
        }
        lastTapUpT = NEVER
    }

    private fun centroid(): Pair<Float, Float> {
        if (cur.isEmpty()) return Pair(lcx, lcy)
        var x = 0f
        var y = 0f
        for (p in cur.values) { x += p[0]; y += p[1] }
        return Pair(x / cur.size, y / cur.size)
    }

    private fun spread(): Float {
        if (cur.size < 2) return 0f
        val (cx, cy) = centroid()
        var s = 0f
        for (p in cur.values) s += hypot(p[0] - cx, p[1] - cy)
        return s / cur.size
    }

    // ------------------------------------------------------------------ прокрутка и инерция

    private fun emitScroll(t: Long, fx: Float, fy: Float) {
        if (fx == 0f && fy == 0f) return
        // естественная: палец вниз — страница вниз (= колесо вверх); палец влево — содержимое влево (= вправо)
        val k = scrollSpeed
        val wx = (if (natural) -fx else fx) * k
        val wy = (if (natural) fy else -fy) * k
        out.scroll(wx, wy)
        sumX += wx; sumY += wy
        vt[vHead] = t; vx[vHead] = sumX; vy[vHead] = sumY
        vHead = (vHead + 1) % VN
        if (vCount < VN) vCount++
    }

    private fun endScroll(t: Long) {
        if (!pro || !momentum || vCount < 2) return
        val last = (vHead - 1 + VN) % VN
        if (t - vt[last] > 60) return
        var first = last
        for (i in 1 until vCount) {
            val j = (last - i + VN) % VN
            if (vt[last] - vt[j] > 100) break
            first = j
        }
        val span = vt[last] - vt[first]
        if (span < 16) return
        val sx = (vx[last] - vx[first]) / span
        val sy = (vy[last] - vy[first]) / span
        if (sqrt(sx * sx + sy * sy) < momentumMinV * scrollSpeed) return
        mvx = sx; mvy = sy
        mLeft = (3000 / tickMs).toInt()
        mTimer = sched.post(tickMs) { coast() }
    }

    private fun coast() {
        mTimer = null
        if (mLeft-- <= 0) return
        out.scroll(mvx * tickMs, mvy * tickMs)
        mvx *= momentumDecay; mvy *= momentumDecay
        if (sqrt(mvx * mvx + mvy * mvy) < 0.03f) return
        mTimer = sched.post(tickMs) { coast() }
    }

    // ------------------------------------------------------------------ кнопки

    private fun press(b: Int) {
        if (buttonHeld == b) return
        if (buttonHeld != 0) out.button(buttonHeld, false)
        buttonHeld = b
        out.button(b, true)
    }

    private fun release() {
        if (buttonHeld == 0) return
        val b = buttonHeld
        buttonHeld = 0
        out.button(b, false)
    }

    private fun cancelTimer() { sched.cancel(timer); timer = null }

    companion object {
        const val DIR_UP = 0
        const val DIR_DOWN = 1
        const val DIR_LEFT = 2
        const val DIR_RIGHT = 3

        const val PRO_SWIPE = 1
        const val PRO_PINCH = 2
        const val PRO_SCROLL = 3

        const val HAPTIC_CLICK = 1
        const val HAPTIC_GESTURE = 2

        private const val VN = 12
        private const val NEVER = Long.MIN_VALUE / 4
    }
}
