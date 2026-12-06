package ua.touchbridge.pad

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ровная отдача движения курсора по Bluetooth (1.2) — чтобы курсор на компьютере шёл без рывков.
 *
 * Откуда рывки у «мыши из телефона»: экран отдаёт касания пачками раз в кадр (несколько точек за 16 мс), и
 * если слать отчёт на каждую точку, канал HID (≈125 отчётов в секунду) забивается, отчёты копятся и
 * приходят на компьютер толчками; а если слать раз в кадр — курсор идёт ступеньками 60 раз в секунду
 * с неровными шагами.
 *
 * Что здесь: каждый сдвиг приходит вместе со своим отрезком времени [t0, t1] (время точек касания, а не
 * время доставки пачки). Отчёты уходят ровно раз в [tickMs], и в каждый попадает та доля движения,
 * которая пришлась на свой отрезок времени с запаздыванием [delayMs] — как джиттер-буфер в звонках. Пачки
 * и неровная доставка касаний сглаживаются, курсор идёт так, как двигался палец. Пустые отчёты
 * (меньше пикселя) не уходят, дробный остаток переходит в следующий. Без Android — проверяется тестами.
 */
class HidPace(val tickMs: Long = 8L, val delayMs: Long = 20L, val adaptive: Boolean = false, val minDelayMs: Long = MIN_DELAY_MS) {
    private class Seg(var t0: Long, val t1: Long, var dx: Float, var dy: Float)

    /**
     * Запаздывание буфера сейчас, мс (1.6). Без [adaptive] — всегда [delayMs]. С [adaptive] — по тому, насколько
     * точки касания на самом деле опаздывают к нам ([add] с моментом прихода): 90-й процентиль опоздания + 2 мс,
     * от [minDelayMs] до [delayMs]. Касания приходят сразу (без пачек раз в кадр) — буфер ~6–8 мс вместо 20,
     * курсор отзывается быстрее; приходят пачками — буфер сам растёт, и рывков нет. Меняется не больше чем на
     * 1 мс за отчёт: резкая смена выдала бы лишний кусок движения одним отчётом.
     */
    var delayNow = delayMs
        private set
    private var delayTarget = delayMs
    private val lags = LongArray(LAG_WINDOW)
    private var lagCount = 0
    private var lagPos = 0

    private val q = ArrayList<Seg>()
    private var ax = 0f
    private var ay = 0f
    /** До какого момента (часы касаний) движение уже отдано. */
    private var releasedUpTo = Long.MIN_VALUE / 4
    var lastSend = Long.MIN_VALUE / 4
        private set

    /** Есть что отправлять сейчас или позже. */
    val pending: Boolean get() = q.isNotEmpty() || abs(ax) >= 0.5f || abs(ay) >= 0.5f

    /** Сдвиг, сделанный пальцем за время [t0, t1] (мс, часы касаний). */
    fun add(t0: Long, t1: Long, dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        var a = t0
        var b = maxOf(t0, t1)
        // точки опоздали (интерфейс подтормозил на кадр): их время уже «отдано» — не вываливаем всё одним
        // отчётом, а растягиваем с текущего места минимум на три такта
        if (a < releasedUpTo) {
            val dur = maxOf(b - a, 3 * tickMs)
            a = releasedUpTo
            b = releasedUpTo + dur
        }
        q.add(Seg(a, b, dx, dy))
    }

    /**
     * То же, и [arrived] — когда точка дошла до нас (часы те же, uptimeMillis): по опозданию [arrived] − [t1]
     * подстраивается запаздывание буфера (только с [adaptive]).
     */
    fun add(t0: Long, t1: Long, dx: Float, dy: Float, arrived: Long) {
        // опоздание считаем от начала отрезка: весь отрезок должен успеть в буфер до того, как его время «отдано».
        // Отрезок длиннее 20 мс (палец постоял) — от его последних 20 мс, иначе одна пауза раздула бы буфер
        if (adaptive) noteLag(arrived - maxOf(t0, maxOf(t0, t1) - 20L))
        add(t0, t1, dx, dy)
    }

    private fun noteLag(lag: Long) {
        lags[lagPos] = lag.coerceIn(0L, 60L)
        lagPos = (lagPos + 1) % LAG_WINDOW
        if (lagCount < LAG_WINDOW) lagCount++
        if (lagCount < MIN_SAMPLES) return
        val sorted = lags.copyOf(lagCount).also { it.sort() }
        val p90 = sorted[((lagCount - 1) * 9) / 10]
        delayTarget = (p90 + 2L).coerceIn(minDelayMs, delayMs)
    }

    /** Сдвиг без привязки ко времени — уйдёт со следующим отчётом. */
    fun add(dx: Float, dy: Float) { ax += dx; ay += dy }

    /** Перенести в отчёт движение, пришедшееся на время до [upTo] включительно. */
    private fun release(upTo: Long) {
        // отрезки могут перекрываться (догоняющий ход идёт поверх обычного) — смотрим каждый
        val it = q.iterator()
        while (it.hasNext()) {
            val s = it.next()
            if (s.t1 <= upTo) { ax += s.dx; ay += s.dy; it.remove(); continue }
            if (s.t0 >= upTo) continue
            val f = (upTo - s.t0).toFloat() / (s.t1 - s.t0)
            ax += s.dx * f; ay += s.dy * f
            s.dx *= 1f - f; s.dy *= 1f - f
            s.t0 = upTo
        }
    }

    /** Отчёт на момент [now]: сдвиг до ±127 по осям; null — отправлять нечего. */
    fun take(now: Long): IntArray? {
        if (delayNow < delayTarget) delayNow++ else if (delayNow > delayTarget) delayNow--
        release(now - delayNow)
        releasedUpTo = maxOf(releasedUpTo, now - delayNow)
        val ix = ax.roundToInt().coerceIn(-127, 127)
        val iy = ay.roundToInt().coerceIn(-127, 127)
        if (ix == 0 && iy == 0) return null
        ax -= ix
        ay -= iy
        lastSend = now
        return intArrayOf(ix, iy)
    }

    /** В отчёт не влезло (быстрый взмах при редких отчётах): остаток больше предела оси — нужен ещё отчёт сразу. */
    val saturated: Boolean get() = abs(ax) >= 127f || abs(ay) >= 127f

    /** Отдать всё сразу (перед нажатием кнопки — чтобы клик пришёлся туда, где палец). */
    fun drain(now: Long): List<IntArray> {
        release(Long.MAX_VALUE)
        val out = ArrayList<IntArray>()
        while (true) out.add(take(now) ?: break)
        return out
    }

    fun reset() { q.clear(); ax = 0f; ay = 0f; releasedUpTo = Long.MIN_VALUE / 4 }

    companion object {
        /** Ниже не опускаемся: точка касания всё равно доходит до приложения за 2–5 мс. */
        const val MIN_DELAY_MS = 6L
        private const val LAG_WINDOW = 48
        private const val MIN_SAMPLES = 12
    }
}

/**
 * Фильтр «1 евро» (Casiez и др., 2012) для координат пальца: в покое и на медленном ходу срезает дрожание
 * касания, на быстром — почти без запаздывания. Время — мс, координаты — dp.
 */
class OneEuro(var minCutoff: Float = 3f, var beta: Float = 0.04f, var dCutoff: Float = 4f) {
    private var x = 0f
    private var dx = 0f
    private var t = 0L
    private var ready = false

    fun reset(v: Float, now: Long) { x = v; dx = 0f; t = now; ready = true }

    fun filter(v: Float, now: Long): Float {
        if (!ready) { reset(v, now); return v }
        val dt = (now - t).coerceAtLeast(1L) / 1000f
        t = now
        val rawDx = (v - x) / dt
        dx += alpha(dCutoff, dt) * (rawDx - dx)
        val cutoff = minCutoff + beta * abs(dx)
        x += alpha(cutoff, dt) * (v - x)
        return x
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * Math.PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}

/**
 * Темп отчётов движения под связь Bluetooth LE (1.3.1). Компьютер забирает данные у телефона раз в «интервал
 * связи». Отчёты чаще интервала приходят пачками по 2–6 штук — курсор прыгает; реже — простаивают такты. Поэтому
 * шаг отчётов равен интервалу: в каждый обмен — ровно один отчёт с движением за это время.
 */
object LinkPace {
    /** Классический Bluetooth и предел сверху: 125 отчётов в секунду. */
    const val CLASSIC_MS = 8.0
    /** LE, интервал неизвестен: быструю связь просим 11,25–15 мс — берём середину. */
    const val LE_GUESS_MS = 12.5
    /** Медленнее этого курсор заметно дёргается: просим компьютер ускорить связь. */
    const val SLOW_MS = 16f
    /** Реже 20 раз в секунду не шлём, даже если связь ещё медленнее (в отчёт тогда идёт несколько шагов). */
    const val MAX_MS = 50.0

    /** Шаг отчётов, мс: [le] — связь LE, [intervalMs] — её интервал (0 — неизвестен). */
    fun period(le: Boolean, intervalMs: Float): Double = when {
        !le -> CLASSIC_MS
        intervalMs <= 0f -> LE_GUESS_MS
        else -> intervalMs.toDouble().coerceIn(CLASSIC_MS, MAX_MS)
    }

    /**
     * Когда слать следующий отчёт: ровно через шаг от прошлого планового момента (а не от «сейчас» — иначе
     * задержки потока копятся и шаг плывёт); отстали больше чем на шаг — начинаем заново от «сейчас».
     */
    fun next(due: Double, now: Long, period: Double): Double {
        val n = due + period
        return if (n < now) now + period else n
    }
}
