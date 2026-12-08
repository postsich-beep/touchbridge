package ua.touchbridge.pad

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import ua.touchbridge.core.Act
import ua.touchbridge.core.Gest
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Prefs
import ua.touchbridge.store.Pro
import ua.touchbridge.ui.FreePro
import kotlin.math.hypot

/** Куда отправлять распознанные жесты: экран TouchBridge или Bluetooth-мышь (HID). */
interface Sink {
    fun move(dx: Float, dy: Float)
    fun click()
    fun longPress()
    fun drag(phase: Int, dx: Float, dy: Float)
    /** at — где лежат пальцы (доли экрана), чтобы листать под ними; null — от курсора. */
    fun scroll(phase: Int, dx: Float, dy: Float, at: FloatArray? = null)
    /** Мазок двумя пальцами одним шагом (только экран 1.1+, см. [flicks]). */
    fun flick(alongX: Boolean, d: Float, ms: Long, at: FloatArray?) {}
    val flicks: Boolean get() = false
    fun pinch(scale: Float)
    /**
     * Живое касание в долях экрана; ghost — не трогать курсор, показать «призрак пальца»; feed (1.8.1) — касание
     * «Ленты» (пауза, ×2): ленту не двигает, экран из-за него не сбрасывает подготовку к следующему шагу.
     */
    fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean, feed: Boolean = false)
    fun action(a: Act)
    /** Начало/конец одного события сенсора (t — его время): движения внутри него склеиваются в одну команду. */
    fun batch(on: Boolean, t: Long = 0L) {}
}

/** Никуда (например, режим мыши недоступен на этом Android). */
object NoSink : Sink {
    override fun move(dx: Float, dy: Float) {}
    override fun click() {}
    override fun longPress() {}
    override fun drag(phase: Int, dx: Float, dy: Float) {}
    override fun scroll(phase: Int, dx: Float, dy: Float, at: FloatArray?) {}
    override fun pinch(scale: Float) {}
    override fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean, feed: Boolean) {}
    override fun action(a: Act) {}
}

/**
 * Отправка на экран TouchBridge.
 * Сенсор отдаёт за один кадр несколько отсчётов. Отправлять каждый отдельной командой незачем: экран
 * рисует 60–120 кадров в секунду, а мелкие пакеты по Bluetooth идут неровно. Поэтому движения одного
 * события склеиваются в одну команду (сдвиги суммируются, для абсолютных точек берётся последняя),
 * а порядок с нажатиями сохраняется: перед любой другой командой накопленное движение уходит первым.
 * К каждому движению потока (1.1+) приписывается, сколько оно длилось на пульте: экран проигрывает
 * его с той же скоростью, даже если пакеты пришли пачкой.
 */
class TbSink : Sink {
    private var batching = false
    private var pend = 0
    private var pa = 0f
    private var pb = 0f
    private var now = 0L
    private val lastT = HashMap<Int, Long>()

    private fun put(type: Int, a: Float, b: Float, sum: Boolean) {
        if (pend != type) flush()
        pend = type
        if (sum) { pa += a; pb += b } else { pa = a; pb = b }
        if (!batching) flush()
    }

    /** Сколько шло это движение на пульте, мс (0 — неизвестно). */
    private fun dt(type: Int): Int {
        val prev = lastT[type]
        lastT[type] = now
        if (prev == null || now <= 0L) return 0
        return (now - prev).coerceIn(0, 1000).toInt()
    }

    private fun flush() {
        when (pend) {
            P.MOVE -> Pad.send(P.MOVE, Out().f32(pa).f32(pb).done())
            P.DRAG -> Pad.send(P.DRAG, Out().u8(P.PH_MOVE).f32(pa).f32(pb).u16(dt(P.DRAG)).done())
            P.SCROLL -> Pad.send(P.SCROLL, Out().u8(P.PH_MOVE).f32(pa).f32(pb).u16(dt(P.SCROLL)).done())
            P.TOUCH_ABS -> Pad.send(P.TOUCH_ABS, Out().u8(P.PH_MOVE).f32(pa).f32(pb).u8(1).u16(dt(P.TOUCH_ABS)).done())
        }
        pend = 0; pa = 0f; pb = 0f
    }

    override fun batch(on: Boolean, t: Long) { batching = on; if (t > 0L) now = t; if (!on) flush() }
    override fun move(dx: Float, dy: Float) = put(P.MOVE, dx, dy, true)
    override fun click() { flush(); Pad.send(P.CLICK, Out().u8(1).done()) }
    override fun longPress() { flush(); Pad.send(P.LONG_PRESS) }
    override fun drag(phase: Int, dx: Float, dy: Float) {
        if (phase == P.PH_MOVE) put(P.DRAG, dx, dy, true)
        else { flush(); lastT[P.DRAG] = now; Pad.send(P.DRAG, Out().u8(phase).f32(dx).f32(dy).done()) }
    }
    override fun scroll(phase: Int, dx: Float, dy: Float, at: FloatArray?) {
        if (phase == P.PH_MOVE) { put(P.SCROLL, dx, dy, true); return }
        flush()
        lastT[P.SCROLL] = now
        val o = Out().u8(phase).f32(dx).f32(dy)
        if (phase == P.PH_DOWN && at != null) o.f32(at[0]).f32(at[1])
        Pad.send(P.SCROLL, o.done())
    }
    override val flicks: Boolean get() = ((Pad.welcome?.caps ?: 0) and P.CAP_FLICK) != 0
    override fun flick(alongX: Boolean, d: Float, ms: Long, at: FloatArray?) {
        flush()
        val o = Out().u8(if (alongX) 1 else 0).f32(d).u16(ms.coerceIn(0, 60_000).toInt())
        if (at != null) o.f32(at[0]).f32(at[1])
        Pad.send(P.FLICK, o.done())
    }
    override fun pinch(scale: Float) { flush(); Pad.send(P.PINCH, Out().f32(scale).done()) }
    override fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean, feed: Boolean) {
        if (phase == P.PH_MOVE && ghost) { put(P.TOUCH_ABS, nx, ny, false); return }
        flush()
        if (phase == P.PH_DOWN) lastT[P.TOUCH_ABS] = now
        // флаги: 1 — «призрак пальца», 2 — касание «Ленты» (старые экраны читают только бит 1)
        val flags = (if (ghost) ua.touchbridge.core.TouchFlag.GHOST else 0) or (if (feed) ua.touchbridge.core.TouchFlag.FEED else 0)
        Pad.send(P.TOUCH_ABS, Out().u8(phase).f32(nx).f32(ny).u8(flags).done())
    }
    override fun action(a: Act) { flush(); Pad.send(P.ACTION, Out().str(a.id).done()) }
}

/**
 * Связка «жесты → команды»: ускорение курсора, скорость прокрутки, вибрация,
 * назначенные на жесты действия. Действия самой панели (голос, клавиатура…) уходят в onPadAction.
 */
class PadController(ctx: Context, private val prefs: Prefs, var sink: Sink, private val onPadAction: (Act) -> Unit) : GestureOut {
    private val vibrator: Vibrator? = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    /** Перевод точки тачпада (dp) в доли экрана для режима «Экран». */
    var mapDirect: (Float, Float) -> FloatArray = { x, y -> floatArrayOf(x, y) }
    /** Размер тачпада в dp — чтобы понять, с какой стороны держат палец в «Ленте». */
    var padSize: () -> FloatArray = { floatArrayOf(360f, 500f) }
    /** Режим «Экран»: прокрутка двумя пальцами идёт там, где лежат пальцы, а не от курсора. */
    var fingerAnchor = false
    /** Шаг «Ленты» сделан — пульт показывает стрелку. */
    var onStep: ((Int) -> Unit)? = null
    /** Жест только в Pro (GestureEngine.LOCK_*) — пульт подскажет. */
    var onLocked: ((Int) -> Unit)? = null

    override fun locked(what: Int) { onLocked?.invoke(what) }
    private var scrollPending = false
    private var scrollActive = false
    private var scrollAt: FloatArray? = null
    private var vSmooth = 0f
    private var touchX = 0.5f
    private var touchY = 0.5f
    // сколько курсор уехал за это касание (px экрана) — чтобы вернуть, если это было начало жеста двумя пальцами
    private var sentX = 0f
    private var sentY = 0f

    override fun begin() { sentX = 0f; sentY = 0f }

    override fun rewind() {
        if (sentX != 0f || sentY != 0f) sink.move(-sentX, -sentY)
        sentX = 0f; sentY = 0f
    }

    /**
     * Ускорение курсора. Скорость пальца сглаживается (окно ~45 мс): отдельные отсчёты сенсора шумные,
     * и без сглаживания множитель скакал бы от отсчёта к отсчёту — курсор шёл бы рывками.
     */
    override fun move(dx: Float, dy: Float, dtMs: Long) {
        val dt = dtMs.coerceIn(1, 100).toFloat()
        val v = hypot(dx, dy) / dt // dp/мс
        if (dtMs > 80) vSmooth = v else vSmooth += (v - vSmooth) * (dt / 45f).coerceAtMost(1f)
        val boost = ((vSmooth - 0.12f) / 0.5f).coerceIn(0f, 2.5f)
        // ускорение — тонкая настройка (Pro); без Pro — стандартное, курсор такой же плавный
        val g = prefs.speed * (1f + FreePro.padAccel(Pro.unlocked, prefs.accel) * boost)
        sentX += dx * g; sentY += dy * g
        sink.move(dx * g, dy * g)
    }

    /** Границы одного события сенсора (см. TbSink); t — время события. */
    fun batch(on: Boolean, t: Long = 0L) = sink.batch(on, t)

    override fun click() = sink.click()
    override fun longPress() = sink.longPress()
    override fun dragStart() = sink.drag(P.PH_DOWN, 0f, 0f)
    override fun dragMove(dx: Float, dy: Float) { val g = prefs.speed; sink.drag(P.PH_MOVE, dx * g, dy * g) }
    override fun dragEnd() = sink.drag(P.PH_UP, 0f, 0f)

    private fun fingersAt(x: Float, y: Float): FloatArray? =
        if (fingerAnchor) mapDirect(x, y).let { floatArrayOf(it[0].coerceIn(0f, 1f), it[1].coerceIn(0f, 1f)) } else null

    override fun scrollStart(x: Float, y: Float) { scrollPending = true; scrollActive = false; scrollAt = fingersAt(x, y) }

    private val scrollK: Float get() = prefs.scrollSpeed * (if (prefs.invertScroll) -1f else 1f)

    override fun scroll(dx: Float, dy: Float) {
        val k = scrollK
        if (scrollPending) {
            scrollPending = false
            scrollActive = true
            sink.scroll(P.PH_DOWN, dx * k, dy * k, scrollAt)
        } else if (scrollActive) sink.scroll(P.PH_MOVE, dx * k, dy * k)
    }

    /** Мазок двумя пальцами: экран 1.1+ делает один готовый свайп; старый — короткую прокрутку, как раньше. */
    override fun flick(alongX: Boolean, d: Float, ms: Long, x: Float, y: Float) {
        val k = scrollK
        val at = fingersAt(x, y)
        if (sink.flicks) { sink.flick(alongX, d * k, ms, at); return }
        sink.scroll(P.PH_DOWN, 0f, 0f, at)
        if (alongX) sink.scroll(P.PH_MOVE, d * k, 0f) else sink.scroll(P.PH_MOVE, 0f, d * k)
        sink.scroll(P.PH_UP, 0f, 0f)
    }

    override fun scrollEnd() {
        if (scrollActive) sink.scroll(P.PH_UP, 0f, 0f)
        scrollActive = false
        scrollPending = false
    }

    override fun pinch(scale: Float) = sink.pinch(scale)

    /** Свои действия жестов — Pro; без него — стандартные. */
    override fun gesture(g: Gest) = run(FreePro.padGesture(Pro.unlocked, prefs.gesture(g), g.default))

    /** Режим «Свайпы»: точка тачпада — та же точка экрана. */
    override fun direct(phase: Int, x: Float, y: Float) {
        val n = mapDirect(x, y)
        val ph = when (phase) {
            GestureEngine.P_DOWN -> P.PH_DOWN
            GestureEngine.P_MOVE -> P.PH_MOVE
            GestureEngine.P_CANCEL -> P.PH_CANCEL
            else -> P.PH_UP
        }
        // палец на полях пульта (вне картинки экрана) не ставим на самый край телефона-экрана:
        // там системные жесты MIUI («назад», шторка, «домой»); внутри картинки — как есть, 1:1
        val lo = if (phase == GestureEngine.P_DOWN) 0.02f else 0f
        val hi = if (phase == GestureEngine.P_DOWN) 0.98f else 1f
        fun fit(v: Float) = if (v < 0f || v > 1f) v.coerceIn(lo, hi) else v
        sink.direct(ph, fit(n[0]), fit(n[1]), true)
    }

    /**
     * «Лента»: тап (пауза) — в центре экрана; удержание (×2) — у края видео, левого или правого — с какой
     * стороны тачпада держат палец (справа у края кнопки, поэтому там палец выше них).
     */
    override fun anchored(phase: Int, kind: Int, x: Float, y: Float) {
        when (phase) {
            GestureEngine.P_DOWN -> {
                if (kind == GestureEngine.A_HOLD) {
                    // не у самого края: там полоса жеста «назад» MIUI
                    if (x > padSize()[0] / 2f) { touchX = 0.90f; touchY = 0.30f } else { touchX = 0.10f; touchY = 0.40f }
                } else { touchX = 0.5f; touchY = 0.5f }
                sink.direct(P.PH_DOWN, touchX, touchY, true, feed = true)
            }
            GestureEngine.P_CANCEL -> sink.direct(P.PH_CANCEL, touchX, touchY, true, feed = true)
            else -> sink.direct(P.PH_UP, touchX, touchY, true, feed = true)
        }
    }

    /** «Лента»: один готовый свайп на экране — «следующее видео» и т. д. Экран выполняет их по очереди. */
    override fun step(dir: Int) {
        val a = when (dir) {
            GestureEngine.A_UP -> Act.SWIPE_UP
            GestureEngine.A_DOWN -> Act.SWIPE_DOWN
            GestureEngine.A_LEFT -> Act.SWIPE_LEFT
            else -> Act.SWIPE_RIGHT
        }
        sink.action(a)
        onStep?.invoke(dir)
        // вбок (профиль / назад) — двойной короткий: в кровати, не глядя, понятно, что это не «следующее видео»
        if ((dir == GestureEngine.A_LEFT || dir == GestureEngine.A_RIGHT) && prefs.haptics) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ vibrate(16) }, 110)
        }
    }

    // ③: чем кончаются касания ленты — в журнал (1.8). Промахи — сразу (по ним видно, какой порог мешает),
    // шаги — сводкой раз в FEED_SUMMARY: каким путём сделаны (вёл / мазок / с ×2…). Журнал не засоряется.
    private val feedHow = IntArray(10)
    private var feedSteps = 0

    override fun feedNote(how: Int, ms: Long, dx: Float, dy: Float) {
        fun r(v: Float) = Math.round(v * 10f) / 10f
        when (how) {
            GestureEngine.NOTE_MISS -> ua.touchbridge.core.Events.log("feed", "miss", "ms" to ms, "dx" to r(dx), "dy" to r(dy))
            GestureEngine.NOTE_HOLD_MOVED -> ua.touchbridge.core.Events.log("feed", "hold moved", "ms" to ms, "dx" to r(dx), "dy" to r(dy))
            else -> {
                if (how in feedHow.indices) feedHow[how]++
                if (++feedSteps < FEED_SUMMARY) return
                ua.touchbridge.core.Events.log("feed", "steps", "n" to feedSteps,
                    "move" to feedHow[GestureEngine.HOW_MOVE], "flick" to feedHow[GestureEngine.HOW_FLICK],
                    "side_up" to feedHow[GestureEngine.HOW_SIDE_UP], "hold_move" to feedHow[GestureEngine.HOW_HOLD_MOVE],
                    "hold_fast" to feedHow[GestureEngine.HOW_HOLD_FAST], "hold_far" to feedHow[GestureEngine.HOW_HOLD_FAR],
                    "nudge" to feedHow[GestureEngine.HOW_NUDGE], "nudge_up" to feedHow[GestureEngine.HOW_NUDGE_UP])
                feedSteps = 0
                feedHow.fill(0)
            }
        }
    }

    /** Три одиночных тапа подряд в ② — человек ждёт нажатия: подсказать про двойной тап. */
    var onLoneTaps: (() -> Unit)? = null
    private val loneAt = LongArray(3)
    private var loneN = 0

    override fun feedback(kind: Int) {
        if (kind == GestureEngine.FB_LONE) {
            val now = android.os.SystemClock.uptimeMillis()
            loneAt[loneN % 3] = now
            loneN++
            if (loneN >= 3 && now - loneAt[loneN % 3] < 8000) { loneN = 0; onLoneTaps?.invoke() }
            if (prefs.haptics) vibrate(5)
            return
        }
        if (!prefs.haptics) return
        when (kind) {
            GestureEngine.FB_TICK -> vibrate(12)
            GestureEngine.FB_HEAVY -> vibrate(35)
            else -> vibrate(20)
        }
    }

    fun vibrate(ms: Long) {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(ms)
        } catch (_: Exception) {}
    }

    /** Выполнить действие: экранное — отправить, своё — открыть панель на этом телефоне. */
    fun run(a: Act) {
        when (a.where) {
            ua.touchbridge.core.Where.SCREEN -> sink.action(a)
            ua.touchbridge.core.Where.PAD -> onPadAction(a)
            ua.touchbridge.core.Where.NONE -> {}
        }
    }

    companion object {
        /** Сводка шагов ленты в журнал — раз в столько шагов. */
        private const val FEED_SUMMARY = 25
    }
}
