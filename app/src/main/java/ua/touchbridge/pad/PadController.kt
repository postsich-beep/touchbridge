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
    fun direct(phase: Int, nx: Float, ny: Float)
    fun action(a: Act)
}

/** Никуда (например, режим мыши недоступен на этом Android). */
object NoSink : Sink {
    override fun move(dx: Float, dy: Float) {}
    override fun click() {}
    override fun longPress() {}
    override fun drag(phase: Int, dx: Float, dy: Float) {}
    override fun scroll(phase: Int, dx: Float, dy: Float) {}
    override fun pinch(scale: Float) {}
    override fun direct(phase: Int, nx: Float, ny: Float) {}
    override fun action(a: Act) {}
}

/** Отправка на экран TouchBridge. */
class TbSink : Sink {
    override fun move(dx: Float, dy: Float) = Pad.send(P.MOVE, Out().f32(dx).f32(dy).done())
    override fun click() = Pad.send(P.CLICK, Out().u8(1).done())
    override fun longPress() = Pad.send(P.LONG_PRESS)
    override fun drag(phase: Int, dx: Float, dy: Float) = Pad.send(P.DRAG, Out().u8(phase).f32(dx).f32(dy).done())
    override fun scroll(phase: Int, dx: Float, dy: Float) = Pad.send(P.SCROLL, Out().u8(phase).f32(dx).f32(dy).done())
    override fun pinch(scale: Float) = Pad.send(P.PINCH, Out().f32(scale).done())
    override fun direct(phase: Int, nx: Float, ny: Float) = Pad.send(P.TOUCH_ABS, Out().u8(phase).f32(nx).f32(ny).done())
    override fun action(a: Act) = Pad.send(P.ACTION, Out().str(a.id).done())
}

/**
 * Связка «жесты → команды»: ускорение курсора, скорость прокрутки, вибрация,
 * назначенные на жесты действия. Действия самой панели (голос, клавиатура…) уходят в onPadAction.
 */
class PadController(ctx: Context, private val prefs: Prefs, var sink: Sink, private val onPadAction: (Act) -> Unit) : GestureOut {
    private val vibrator: Vibrator? = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    /** Перевод точки тачпада (dp) в доли экрана для режима «Касание». */
    var mapDirect: (Float, Float) -> FloatArray = { x, y -> floatArrayOf(x, y) }
    private var scrollPending = false
    private var scrollActive = false

    private fun gain(dx: Float, dy: Float, dtMs: Long): Float {
        val v = if (dtMs > 0) hypot(dx, dy) / dtMs else 0f // dp/мс
        val boost = ((v - 0.12f) / 0.5f).coerceIn(0f, 2.5f)
        return prefs.speed * (1f + prefs.accel * boost)
    }

    override fun move(dx: Float, dy: Float, dtMs: Long) {
        val g = gain(dx, dy, dtMs)
        sink.move(dx * g, dy * g)
    }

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

    override fun direct(phase: Int, x: Float, y: Float) {
        val n = mapDirect(x, y)
        sink.direct(phase, n[0].coerceIn(0f, 1f), n[1].coerceIn(0f, 1f))
    }

    /** Режим TikTok: жесты одного пальца → действия ленты на экране. */
    override fun feed(kind: Int) {
        when (kind) {
            GestureEngine.FEED_TAP -> sink.action(Act.TAP_CENTER)
            GestureEngine.FEED_UP -> sink.action(Act.SWIPE_UP)
            GestureEngine.FEED_DOWN -> sink.action(Act.SWIPE_DOWN)
            GestureEngine.FEED_RIGHT -> sink.action(Act.BACK)
            GestureEngine.FEED_LEFT -> sink.action(Act.FORWARD)
            GestureEngine.FEED_HOLD -> { sink.action(Act.CURSOR_CENTER); sink.action(Act.LONG_PRESS) }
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

    /** Выполнить действие: экранное — отправить, своё — открыть панель на этом телефоне. */
    fun run(a: Act) {
        when (a.where) {
            ua.touchbridge.core.Where.SCREEN -> sink.action(a)
            ua.touchbridge.core.Where.PAD -> onPadAction(a)
            ua.touchbridge.core.Where.NONE -> {}
        }
    }
}
