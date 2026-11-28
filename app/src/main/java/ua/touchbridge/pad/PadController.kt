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
import kotlin.math.hypot

/** Куда отправлять распознанные жесты: экран TouchBridge или Bluetooth-мышь (HID). */
interface Sink {
    fun move(dx: Float, dy: Float)
    fun click()
    fun longPress()
    fun drag(phase: Int, dx: Float, dy: Float)
    fun scroll(phase: Int, dx: Float, dy: Float)
    fun pinch(scale: Float)
    /** Живое касание в долях экрана; ghost — не трогать курсор, показать «призрак пальца». */
    fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean)
    fun action(a: Act)
    /** Начало/конец одного события сенсора: движения внутри него можно склеить в одну команду. */
    fun batch(on: Boolean) {}
}

/** Никуда (например, режим мыши недоступен на этом Android). */
object NoSink : Sink {
    override fun move(dx: Float, dy: Float) {}
    override fun click() {}
    override fun longPress() {}
    override fun drag(phase: Int, dx: Float, dy: Float) {}
    override fun scroll(phase: Int, dx: Float, dy: Float) {}
    override fun pinch(scale: Float) {}
    override fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean) {}
    override fun action(a: Act) {}
}

/**
 * Отправка на экран TouchBridge.
 * Сенсор отдаёт за один кадр несколько отсчётов. Отправлять каждый отдельной командой незачем: экран
 * рисует 60–120 кадров в секунду, а мелкие пакеты по Bluetooth идут неровно. Поэтому движения одного
 * события склеиваются в одну команду (сдвиги суммируются, для абсолютных точек берётся последняя),
 * а порядок с нажатиями сохраняется: перед любой другой командой накопленное движение уходит первым.
 */
class TbSink : Sink {
    private var batching = false
    private var pend = 0
    private var pa = 0f
    private var pb = 0f

    private fun put(type: Int, a: Float, b: Float, sum: Boolean) {
        if (pend != type) flush()
        pend = type
        if (sum) { pa += a; pb += b } else { pa = a; pb = b }
        if (!batching) flush()
    }

    private fun flush() {
        when (pend) {
            P.MOVE -> Pad.send(P.MOVE, Out().f32(pa).f32(pb).done())
            P.DRAG -> Pad.send(P.DRAG, Out().u8(P.PH_MOVE).f32(pa).f32(pb).done())
            P.SCROLL -> Pad.send(P.SCROLL, Out().u8(P.PH_MOVE).f32(pa).f32(pb).done())
            P.TOUCH_ABS -> Pad.send(P.TOUCH_ABS, Out().u8(P.PH_MOVE).f32(pa).f32(pb).u8(1).done())
        }
        pend = 0; pa = 0f; pb = 0f
    }

    override fun batch(on: Boolean) { batching = on; if (!on) flush() }
    override fun move(dx: Float, dy: Float) = put(P.MOVE, dx, dy, true)
    override fun click() { flush(); Pad.send(P.CLICK, Out().u8(1).done()) }
    override fun longPress() { flush(); Pad.send(P.LONG_PRESS) }
    override fun drag(phase: Int, dx: Float, dy: Float) {
        if (phase == P.PH_MOVE) put(P.DRAG, dx, dy, true)
        else { flush(); Pad.send(P.DRAG, Out().u8(phase).f32(dx).f32(dy).done()) }
    }
    override fun scroll(phase: Int, dx: Float, dy: Float) {
        if (phase == P.PH_MOVE) put(P.SCROLL, dx, dy, true)
        else { flush(); Pad.send(P.SCROLL, Out().u8(phase).f32(dx).f32(dy).done()) }
    }
    override fun pinch(scale: Float) { flush(); Pad.send(P.PINCH, Out().f32(scale).done()) }
    override fun direct(phase: Int, nx: Float, ny: Float, ghost: Boolean) {
        if (phase == P.PH_MOVE && ghost) put(P.TOUCH_ABS, nx, ny, false)
        else { flush(); Pad.send(P.TOUCH_ABS, Out().u8(phase).f32(nx).f32(ny).u8(if (ghost) 1 else 0).done()) }
    }
    override fun action(a: Act) { flush(); Pad.send(P.ACTION, Out().str(a.id).done()) }
}

/**
 * Связка «жесты → команды»: ускорение курсора, скорость прокрутки, вибрация,
 * назначенные на жесты действия. Действия самой панели (голос, клавиатура…) уходят в onPadAction.
 */
class PadController(ctx: Context, private val prefs: Prefs, var sink: Sink, private val onPadAction: (Act) -> Unit) : GestureOut {
    private val vibrator: Vibrator? = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    /** Перевод точки тачпада (dp) в доли экрана для режима «Свайпы». */
    var mapDirect: (Float, Float) -> FloatArray = { x, y -> floatArrayOf(x, y) }
    /** Размер тачпада в dp — чтобы движение пальца в TikTok-режиме переводить в доли экрана. */
    var padSize: () -> FloatArray = { floatArrayOf(360f, 500f) }
    private var scrollPending = false
    private var scrollActive = false
    private var vSmooth = 0f
    private var anchorX = 0.5f
    private var anchorY = 0.5f
    private var touchX = 0.5f
    private var touchY = 0.5f

    /**
     * Ускорение курсора. Скорость пальца сглаживается (окно ~45 мс): отдельные отсчёты сенсора шумные,
     * и без сглаживания множитель скакал бы от отсчёта к отсчёту — курсор шёл бы рывками.
     */
    override fun move(dx: Float, dy: Float, dtMs: Long) {
        val dt = dtMs.coerceIn(1, 100).toFloat()
        val v = hypot(dx, dy) / dt // dp/мс
        if (dtMs > 80) vSmooth = v else vSmooth += (v - vSmooth) * (dt / 45f).coerceAtMost(1f)
        val boost = ((vSmooth - 0.12f) / 0.5f).coerceIn(0f, 2.5f)
        val g = prefs.speed * (1f + prefs.accel * boost)
        sink.move(dx * g, dy * g)
    }

    /** Границы одного события сенсора (см. TbSink). */
    fun batch(on: Boolean) = sink.batch(on)

    override fun click() = sink.click()
    override fun longPress() = sink.longPress()
    override fun dragStart() = sink.drag(P.PH_DOWN, 0f, 0f)
    override fun dragMove(dx: Float, dy: Float) { val g = prefs.speed; sink.drag(P.PH_MOVE, dx * g, dy * g) }
    override fun dragEnd() = sink.drag(P.PH_UP, 0f, 0f)

    override fun scrollStart() { scrollPending = true; scrollActive = false }

    override fun scroll(dx: Float, dy: Float) {
        val k = prefs.scrollSpeed * (if (prefs.invertScroll) -1f else 1f)
        if (scrollPending) {
            scrollPending = false
            scrollActive = true
            sink.scroll(P.PH_DOWN, dx * k, dy * k)
        } else if (scrollActive) sink.scroll(P.PH_MOVE, dx * k, dy * k)
    }

    override fun scrollEnd() {
        if (scrollActive) sink.scroll(P.PH_UP, 0f, 0f)
        scrollActive = false
        scrollPending = false
    }

    override fun pinch(scale: Float) = sink.pinch(scale)

    override fun gesture(g: Gest) = run(prefs.gesture(g))

    /** Режим «Свайпы»: точка тачпада — та же точка экрана. */
    override fun direct(phase: Int, x: Float, y: Float) {
        val n = mapDirect(x, y)
        val ph = when (phase) {
            GestureEngine.P_DOWN -> P.PH_DOWN
            GestureEngine.P_MOVE -> P.PH_MOVE
            GestureEngine.P_CANCEL -> P.PH_CANCEL
            else -> P.PH_UP
        }
        sink.direct(ph, n[0].coerceIn(0f, 1f), n[1].coerceIn(0f, 1f), true)
    }

    /**
     * Режим TikTok: на экране работает настоящий виртуальный палец, поэтому всё ведёт себя как в самом
     * TikTok. Палец ставится в безопасную точку (мимо кнопок справа), откуда хватает хода в нужную сторону:
     * тап и двойной тап — центр; вверх/вниз — лента; влево/вправо — страницы; удержание — край видео (×2),
     * левый или правый — с какой стороны тачпада держат палец.
     */
    override fun anchored(phase: Int, kind: Int, dx: Float, dy: Float) {
        when (phase) {
            GestureEngine.P_DOWN -> {
                when (kind) {
                    GestureEngine.A_UP -> { anchorX = 0.5f; anchorY = 0.72f }
                    GestureEngine.A_DOWN -> { anchorX = 0.5f; anchorY = 0.28f }
                    GestureEngine.A_LEFT -> { anchorX = 0.82f; anchorY = 0.36f }
                    GestureEngine.A_RIGHT -> { anchorX = 0.18f; anchorY = 0.36f }
                    GestureEngine.A_HOLD -> {
                        // справа у края — кнопки TikTok, поэтому там держим выше них
                        if (dx > padSize()[0] / 2f) { anchorX = 0.93f; anchorY = 0.30f } else { anchorX = 0.07f; anchorY = 0.40f }
                    }
                    else -> { anchorX = 0.5f; anchorY = 0.5f }
                }
                touchX = anchorX; touchY = anchorY
                sink.direct(P.PH_DOWN, touchX, touchY, true)
            }
            GestureEngine.P_MOVE -> {
                val size = padSize()
                val vertical = kind == GestureEngine.A_UP || kind == GestureEngine.A_DOWN
                // ось зафиксирована: вертикальный свайп не уезжает вбок и не открывает профиль
                if (vertical) touchY = (anchorY + dy / size[1].coerceAtLeast(1f) * FEED_GAIN).coerceIn(0.02f, 0.98f)
                else touchX = (anchorX + dx / size[0].coerceAtLeast(1f) * FEED_GAIN).coerceIn(0.03f, 0.97f)
                sink.direct(P.PH_MOVE, touchX, touchY, true)
            }
            else -> sink.direct(P.PH_UP, touchX, touchY, true)
        }
    }

    override fun feedback(kind: Int) {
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

    private companion object {
        /** Полный ход пальца по тачпаду = 1,3 высоты экрана: короткого движения большого пальца хватает. */
        const val FEED_GAIN = 1.3f
    }

    /** Выполнить действие: экранное — отправить, своё — открыть панель на этом телефоне. */
    fun run(a: Act) {
        when (a.where) {
            ua.touchbridge.core.Where.SCREEN -> sink.action(a)
            ua.touchbridge.core.Where.PAD -> onPadAction(a)
            ua.touchbridge.core.Where.NONE -> {}
        }
    }
}
