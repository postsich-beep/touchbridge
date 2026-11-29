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
 * Касание можно и отменить (система шлёт приложению «отмену» вместо «отпустили») — так случайное
 * прикосновение не превращается в нажатие.
 * «×2» (latch): палец, который держится у края экрана и сам возвращается туда после любого другого жеста.
 *
 * Важно (1.1): пока палец стоит, живое касание ничего не отправляет. Продолжение штриха без движения
 * Android не превращает ни в одно событие и отвечает «отменено» — раньше из-за этого касание само себя
 * обрывало и ставилось заново, и короткие мазки и удержания срабатывали через раз. Палец, который
 * «продолжается», система держит прижатым сама, сколько угодно долго.
 */
class Injector(private val svc: AccessibilityService, private val main: Handler, private val size: () -> IntArray) {
    val canGesture: Boolean get() = Build.VERSION.SDK_INT >= 24
    val canStream: Boolean get() = Build.VERSION.SDK_INT >= 26

    private var stream: Stream? = null
    /** Касание, которое уже отпускают: его последний кусочек может быть ещё в пути. */
    private var closing: Stream? = null

    // «×2»: точка удержания (null — выключено) и само удерживающее касание
    private var latch: FloatArray? = null
    private var latchStream: LiveStream? = null
    private val relatch = Runnable { engageLatch() }
    /** Палец «×2» прижат / отпущен — чтобы показать его на экране. */
    var onLatch: ((x: Float, y: Float, down: Boolean) -> Unit)? = null
    /** «×2» выключился сам (палец сорвало) — экран сообщает пульту, плитка гаснет. */
    var onLatchLost: (() -> Unit)? = null

    // Целые пиксели: система сверяет конец одного кусочка штриха с началом следующего точно,
    // и дробная координата после округления могла бы «не сойтись» — палец бы на миг отрывался.
    private fun clampX(x: Float) = Math.round(x).toFloat().coerceIn(1f, (size()[0] - 2).toFloat())
    private fun clampY(y: Float) = Math.round(y).toFloat().coerceIn(1f, (size()[1] - 2).toFloat())

    @TargetApi(24)
    private fun dispatch(vararg strokes: GestureDescription.StrokeDescription, done: (() -> Unit)? = null): Boolean {
        val b = GestureDescription.Builder()
        for (s in strokes) b.addStroke(s)
        val ok = try {
            svc.dispatchGesture(b.build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { done?.invoke() }
                override fun onCancelled(g: GestureDescription?) { done?.invoke() }
            }, main)
        } catch (_: Exception) { false }
        if (!ok) done?.let { main.post(it) }
        return ok
    }

    @TargetApi(24)
    private fun point(x: Float, y: Float) = Path().apply { moveTo(clampX(x), clampY(y)) }

    fun tap(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(GestureDescription.StrokeDescription(point(x, y), 0, 45))
        latchAfter(45)
    }

    fun doubleTap(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(
            GestureDescription.StrokeDescription(point(x, y), 0, 40),
            GestureDescription.StrokeDescription(point(x, y), 140, 40),
        )
        latchAfter(180)
    }

    fun longPress(x: Float, y: Float) {
        if (!canGesture) return
        endStream()
        dispatch(GestureDescription.StrokeDescription(point(x, y), 0, 650))
        latchAfter(650)
    }

    /** Готовый свайп одним штрихом; done — когда система его доиграла (или отказалась). */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long, done: (() -> Unit)? = null) {
        if (!canGesture) { done?.invoke(); return }
        endStream()
        val dur = durMs.coerceIn(20, 5000)
        val p = Path().apply { moveTo(clampX(x1), clampY(y1)); lineTo(clampX(x2), clampY(y2)) }
        dispatch(GestureDescription.StrokeDescription(p, 0, dur), done = done)
        latchAfter(dur)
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
        latchAfter(300)
    }

    // ---- живое касание (прокрутка, перетаскивание, режим «Экран»)

    fun streamDown(x: Float, y: Float) {
        if (!canGesture) return
        endStream(keepClosing = true)
        if (!canStream) { stream = RecordedStream(clampX(x), clampY(y)); return }
        val s = LiveStream(clampX(x), clampY(y))
        stream = s
        // Предыдущее касание ещё отпускается (быстрый двойной тап, команды пришли пачкой): новое начнём,
        // когда оно закончится. Иначе система оборвала бы первое, и вместо двух тапов вышел бы один.
        val prev = closing as? LiveStream
        if (prev != null && !prev.done) {
            prev.onDone = { s.start() }
            main.postDelayed({ s.start() }, 160)
        } else s.start()
    }

    /** dtMs — сколько шёл палец на пульте до этой точки (0 — неизвестно): так скорость на экране та же. */
    fun streamTo(x: Float, y: Float, dtMs: Int = 0) { stream?.to(clampX(x), clampY(y), dtMs) }

    fun streamUp() {
        val s = stream ?: return
        stream = null
        s.up()
        closing = s
        latchAfter(0)
    }

    /** Убрать палец так, чтобы приложение не посчитало это нажатием или броском ленты. */
    fun streamCancel() {
        val s = stream ?: return
        stream = null
        s.cancel()
        latchAfter(0)
    }

    val streaming: Boolean get() = stream != null

    fun streamPoint(): FloatArray? = stream?.let { floatArrayOf(it.tx, it.ty) }

    /**
     * Перед новым жестом: прежнее касание просто бросаем. Новый жест система начинает с отмены старого,
     * а догонять его своим «отпусканием» нельзя — опоздавшая команда оборвала бы уже новый жест.
     */
    private fun endStream(keepClosing: Boolean = false) {
        main.removeCallbacks(relatch)
        stream?.abandon(); stream = null
        if (!keepClosing) { closing?.abandon(); closing = null }
        dropLatchStream()
    }

    /** Палец «×2» убираем сами (новый жест) — это не «сорвало». */
    private fun dropLatchStream() {
        val ls = latchStream ?: return
        latchStream = null
        ls.abandon()
        latch?.let { p -> onLatch?.invoke(p[0], p[1], false) }
    }

    /** Всё отпустить: связь пропала или пульт сменился. Касание отменяется, а не «отпускается». */
    fun reset() {
        main.removeCallbacks(relatch)
        stream?.cancel(); stream = null
        closing = null
        latchOff()
    }

    // ---- «×2»: палец у края экрана

    val latched: Boolean get() = latch != null

    /** Прижать палец в точке и держать; после любого другого жеста он возвращается сам. */
    fun latchOn(x: Float, y: Float) {
        if (!canStream) return
        latch = floatArrayOf(clampX(x), clampY(y))
        main.removeCallbacks(relatch)
        if (stream == null) engageLatch()
    }

    fun latchOff() {
        val p = latch ?: return
        latch = null
        main.removeCallbacks(relatch)
        latchStream?.let { latchStream = null; it.up(); closing = it }
        onLatch?.invoke(p[0], p[1], false)
    }

    /** Вернуть палец «×2» после жеста длиной durMs: даём приложению закончить движение и отпустить. */
    private fun latchAfter(durMs: Long) {
        if (latch == null) return
        main.removeCallbacks(relatch)
        main.postDelayed(relatch, durMs + LATCH_BACK_MS)
    }

    /** То же снаружи: после действия, которое меняет окно (например, «Назад»). */
    fun latchPause(ms: Long) {
        if (latch == null) return
        main.removeCallbacks(relatch)
        latchStream?.let { latchStream = null; it.cancel(); latch?.let { p -> onLatch?.invoke(p[0], p[1], false) } }
        main.postDelayed(relatch, ms)
    }

    private fun engageLatch() {
        val p = latch ?: return
        if (stream != null || latchStream != null || !canStream) return
        closing?.abandon(); closing = null
        val ls = LiveStream(p[0], p[1])
        latchStream = ls
        // касание «×2» оборвалось само и не поднимается — значит, экрана касается человек: выключаем
        ls.onDone = {
            if (latchStream === ls) {
                latchStream = null
                val q = latch
                latch = null
                main.removeCallbacks(relatch)
                if (q != null) onLatch?.invoke(q[0], q[1], false)
                onLatchLost?.invoke()
            }
        }
        ls.start()
        onLatch?.invoke(p[0], p[1], true)
    }

    private abstract inner class Stream(var tx: Float, var ty: Float) {
        abstract fun to(x: Float, y: Float, dtMs: Int)
        abstract fun up()
        /** Отменить касание: не «отпустили», а «отмена». */
        abstract fun cancel()
        /** Забыть касание, ничего не отправляя: его отменит следующий жест. */
        abstract fun abandon()
    }

    /**
     * Android 8+: штрих продолжается кусочками по мере прихода движения. Пока палец стоит, ничего не
     * отправляется: система сама держит его прижатым. Длительность кусочка — время, за которое палец
     * прошёл этот путь на пульте, поэтому скорость (и докрутка ленты) та же, что у пальца.
     * Касание начинается по start(): до этого движения и отпускание только запоминаются.
     */
    @TargetApi(26)
    private inner class LiveStream(x: Float, y: Float) : Stream(x, y) {
        private var stroke: GestureDescription.StrokeDescription? = null
        private var lx = x
        private var ly = y
        private var started = false
        private var inFlight = false
        private var ending = false
        private var finished = false
        private var everMoved = false
        private var downAt = 0L
        private var lastDispatch = 0L
        private var pendingDt = 0
        private var restarts = 0
        /** Касание полностью закончено: последний кусочек дошёл (или оно брошено). */
        var done = false
            private set
        var onDone: (() -> Unit)? = null

        fun start() {
            if (started) return
            started = true
            if (finished) { finish(); return }
            downAt = SystemClock.uptimeMillis()
            lastDispatch = downAt
            val s = GestureDescription.StrokeDescription(point(lx, ly), 0, 10, true)
            stroke = s
            send(s, false)
        }

        private fun finish() {
            finished = true
            if (done) return
            done = true
            val f = onDone
            onDone = null
            f?.invoke()
        }

        override fun to(x: Float, y: Float, dtMs: Int) {
            tx = x; ty = y
            pendingDt += dtMs
            if (!inFlight) next()
        }

        override fun up() {
            ending = true
            if (!inFlight) next()
        }

        override fun abandon() = finish()

        /**
         * Продолжение, которое начинается не там, где остановился палец, система не принимает и при этом
         * отменяет само касание — приложение получает «отмену». Если отменить не вышло, просто отпускаем.
         */
        override fun cancel() {
            if (finished) return
            finished = true
            val prev = stroke
            if (prev != null && started) {
                val off = Path().apply { moveTo(lx + (if (lx > 40f) -13f else 13f), ly + (if (ly > 40f) -7f else 7f)) }
                val ok = try {
                    svc.dispatchGesture(GestureDescription.Builder().addStroke(prev.continueStroke(off, 0, 10, false)).build(), null, null)
                } catch (_: Exception) { false }
                if (!ok) try {
                    svc.dispatchGesture(GestureDescription.Builder().addStroke(prev.continueStroke(point(lx, ly), 0, 10, false)).build(), null, null)
                } catch (_: Exception) {}
            }
            finish()
        }

        private fun next() {
            if (finished || !started) return
            val prev = stroke ?: return
            val moved = tx != lx || ty != ly
            // палец стоит — ничего не шлём: система держит его сама
            if (!moved && !ending) return
            val now = SystemClock.uptimeMillis()
            val dur: Long = when {
                // время пальца на пульте; если его нет (старый пульт) — время между командами
                moved -> (if (pendingDt > 0) pendingDt.toLong() else now - lastDispatch).coerceIn(6, 40)
                // тап: касание не короче 45 мс, даже если команды пришли пачкой
                !everMoved -> (45 - (now - downAt)).coerceIn(1, 45)
                // свайп: отпускаем сразу, без паузы — иначе приложение решит, что палец остановился, и не докрутит
                else -> 1L
            }
            if (moved) everMoved = true
            pendingDt = 0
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
                        if (last) finish() else if (!finished) next()
                    }

                    override fun onCancelled(g: GestureDescription?) {
                        inFlight = false
                        if (last) finish() else if (!finished) restart()
                    }
                }, main)
            } catch (_: Exception) { false }
            if (!ok) { inFlight = false; finish() }
        }

        /**
         * Касание прервала система (сменилось окно, экрана коснулся человек) — ставим палец заново в текущей
         * точке. Не больше двух раз за касание: если обрывают снова и снова, не спорим.
         */
        private fun restart() {
            if (finished) return
            if (ending || ++restarts > 2) { finish(); return }
            lx = tx; ly = ty
            pendingDt = 0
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

        override fun to(x: Float, y: Float, dtMs: Int) { tx = x; ty = y; path.lineTo(x, y); moved = true }

        override fun up() {
            val dur = (SystemClock.uptimeMillis() - t0).coerceIn(if (moved) 60 else 40, 10_000)
            dispatch(GestureDescription.StrokeDescription(path, 0, dur))
        }

        override fun cancel() {}
        override fun abandon() {}
    }

    private companion object {
        /**
         * Через сколько после жеста палец «×2» возвращается на край. Не раньше, чем лента докрутится:
         * касание посреди перелистывания остановило бы её между двумя видео.
         */
        const val LATCH_BACK_MS = 700L
    }
}
