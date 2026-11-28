package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.TargetApi
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.SystemClock

/**
 * Нажатия и свайпы на экране от имени пользователя (служба спецвозможностей, Android 7+).
 * Прокрутка и перетаскивание идут «живым» касанием: палец на экране двигается вслед за пальцами
 * на тач-панели (Android 8+, продолжаемые штрихи). Отпустили быстро — лента сама докрутится, как от пальца.
 */
class Injector(private val svc: AccessibilityService, private val main: Handler, private val size: () -> IntArray) {
    val canGesture: Boolean get() = Build.VERSION.SDK_INT >= 24
    val canStream: Boolean get() = Build.VERSION.SDK_INT >= 26

    private var stream: Stream? = null

    // Целые пиксели: система сверяет конец одного кусочка штриха с началом следующего точно,
    // и дробная координата после округления могла бы «не сойтись» — палец бы на миг отрывался.
    private fun clampX(x: Float) = Math.round(x).toFloat().coerceIn(1f, (size()[0] - 2).toFloat())
    private fun clampY(y: Float) = Math.round(y).toFloat().coerceIn(1f, (size()[1] - 2).toFloat())

    @TargetApi(24)
    private fun dispatch(vararg strokes: GestureDescription.StrokeDescription, done: (() -> Unit)? = null): Boolean {
        val b = GestureDescription.Builder()
        for (s in strokes) b.addStroke(s)
        return try {
            svc.dispatchGesture(b.build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { done?.invoke() }
                override fun onCancelled(g: GestureDescription?) { done?.invoke() }
            }, main)
        } catch (_: Exception) { false }
    }

    @TargetApi(24)
    private fun point(x: Float, y: Float) = Path().apply { moveTo(clampX(x), clampY(y)) }

    fun tap(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(GestureDescription.StrokeDescription(point(x, y), 0, 45))
    }

    fun doubleTap(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(
            GestureDescription.StrokeDescription(point(x, y), 0, 40),
            GestureDescription.StrokeDescription(point(x, y), 140, 40),
        )
    }

    fun longPress(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(GestureDescription.StrokeDescription(point(x, y), 0, 650))
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long) {
        if (!canGesture) return
        endStream()
        val p = Path().apply { moveTo(clampX(x1), clampY(y1)); lineTo(clampX(x2), clampY(y2)) }
        dispatch(GestureDescription.StrokeDescription(p, 0, durMs.coerceIn(20, 5000)))
    }

    /** Щипок двумя пальцами вокруг точки: scale > 1 — увеличить, < 1 — уменьшить. */
    fun pinch(x: Float, y: Float, scale: Float) {
        if (!canGesture) return
        endStream()
        val w = size()[0].toFloat()
        val d0 = (w * 0.12f).coerceAtLeast(60f)
        val d1 = (d0 * scale).coerceIn(30f, w * 0.9f)
        val cx = x.coerceIn(d1 / 2 + 2, w - d1 / 2 - 2).coerceIn(d0 / 2 + 2, w - d0 / 2 - 2)
        val a = Path().apply { moveTo(clampX(cx - d0 / 2), clampY(y)); lineTo(clampX(cx - d1 / 2), clampY(y)) }
        val b = Path().apply { moveTo(clampX(cx + d0 / 2), clampY(y)); lineTo(clampX(cx + d1 / 2), clampY(y)) }
        dispatch(GestureDescription.StrokeDescription(a, 0, 300), GestureDescription.StrokeDescription(b, 0, 300))
    }

    // ---- живое касание (прокрутка, перетаскивание, режим «Касание»)

    fun streamDown(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        stream = if (canStream) LiveStream(clampX(x), clampY(y)) else RecordedStream(clampX(x), clampY(y))
    }

    fun streamTo(x: Float, y: Float) { stream?.to(clampX(x), clampY(y)) }

    fun streamUp() { stream?.up(); stream = null }

    val streaming: Boolean get() = stream != null

    fun streamPoint(): FloatArray? = stream?.let { floatArrayOf(it.tx, it.ty) }

    private fun endStream() { stream?.up(); stream = null }

    private abstract inner class Stream(var tx: Float, var ty: Float) {
        abstract fun to(x: Float, y: Float)
        abstract fun up()
    }

    /** Android 8+: штрих продолжается кусочками по мере прихода движения. */
    @TargetApi(26)
    private inner class LiveStream(x: Float, y: Float) : Stream(x, y) {
        private var stroke: GestureDescription.StrokeDescription? = null
        private var lx = x
        private var ly = y
        private var inFlight = false
        private var ending = false
        private var finished = false
        private var lastDispatch = SystemClock.uptimeMillis()

        init {
            val s = GestureDescription.StrokeDescription(point(x, y), 0, 10, true)
            stroke = s
            send(s, false)
        }

        override fun to(x: Float, y: Float) {
            tx = x; ty = y
            if (!inFlight) next()
        }

        override fun up() {
            ending = true
            if (!inFlight) next()
        }

        private fun next() {
            if (finished) return
            val prev = stroke ?: return
            val now = SystemClock.uptimeMillis()
            val moved = tx != lx || ty != ly
            val dur = if (moved || ending) (now - lastDispatch).coerceIn(8, 80) else 40L
            val p = Path().apply { moveTo(lx, ly); if (moved) lineTo(tx, ty) }
            val willContinue = !ending
            val s = try { prev.continueStroke(p, 0, dur, willContinue) } catch (_: Exception) { null }
            if (s == null) { restart(); return }
            stroke = s
            lx = tx; ly = ty
            lastDispatch = now
            send(s, !willContinue)
        }

        private fun send(s: GestureDescription.StrokeDescription, last: Boolean) {
            inFlight = true
            if (last) finished = true
            val ok = try {
                svc.dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) {
                        inFlight = false
                        if (!finished) next()
                    }

                    override fun onCancelled(g: GestureDescription?) {
                        inFlight = false
                        if (!finished) restart()
                    }
                }, main)
            } catch (_: Exception) { false }
            if (!ok) { inFlight = false; finished = true }
        }

        /** Касание прервала система (например, сменилось окно) — ставим палец заново в текущей точке. */
        private fun restart() {
            if (finished) return
            if (ending) { finished = true; return }
            lx = tx; ly = ty
            lastDispatch = SystemClock.uptimeMillis()
            val s = GestureDescription.StrokeDescription(point(lx, ly), 0, 10, true)
            stroke = s
            send(s, false)
        }
    }

    /** Android 7: продолжать штрих нельзя — записываем путь и проигрываем его целиком при отпускании. */
    @TargetApi(24)
    private inner class RecordedStream(x: Float, y: Float) : Stream(x, y) {
        private val path = Path().apply { moveTo(x, y) }
        private val t0 = SystemClock.uptimeMillis()
        private var moved = false

        override fun to(x: Float, y: Float) { tx = x; ty = y; path.lineTo(x, y); moved = true }

        override fun up() {
            val dur = (SystemClock.uptimeMillis() - t0).coerceIn(if (moved) 60 else 40, 10_000)
            dispatch(GestureDescription.StrokeDescription(path, 0, dur))
        }
    }
}
