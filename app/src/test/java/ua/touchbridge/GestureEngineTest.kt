package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Gest
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.GestureOut
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.Sched

/** Ручные часы для таймеров движка. */
class FakeSched : Sched {
    var now = 0L
    private val tasks = ArrayList<Triple<Long, Int, () -> Unit>>()
    private var seq = 0
    override fun post(delayMs: Long, r: () -> Unit): Any { val id = ++seq; tasks.add(Triple(now + delayMs, id, r)); return id }
    override fun cancel(token: Any?) { tasks.removeAll { it.second == token } }
    fun advance(to: Long) {
        while (true) {
            val next = tasks.filter { it.first <= to }.minByOrNull { it.first } ?: break
            tasks.remove(next)
            now = next.first
            next.third()
        }
        now = to
    }
}

class Rec : GestureOut {
    val log = ArrayList<String>()
    var moved = 0f
    var movedY = 0f
    var scrolled = 0f
    var scrolledX = 0f
    var flicked = 0f
    var lastAnchored = floatArrayOf(0f, 0f)
    var lastDirect = floatArrayOf(0f, 0f)
    var directMoves = 0
    override fun begin() { log.add("begin") }
    override fun rewind() { moved = 0f; movedY = 0f; log.add("rewind") }
    override fun move(dx: Float, dy: Float, dtMs: Long) { moved += dx; movedY += dy; log.add("move") }
    override fun click() { log.add("click") }
    override fun longPress() { log.add("long") }
    override fun dragStart() { log.add("dragStart") }
    override fun dragMove(dx: Float, dy: Float) { log.add("dragMove") }
    override fun dragEnd() { log.add("dragEnd") }
    override fun scrollStart(x: Float, y: Float) { log.add("scrollStart") }
    override fun flick(alongX: Boolean, d: Float, ms: Long, x: Float, y: Float) { flicked = d; log.add(if (alongX) "flickX" else "flick") }
    override fun step(dir: Int) { log.add("step$dir") }
    override fun scroll(dx: Float, dy: Float) { scrolled += dy; scrolledX += dx; log.add("scroll") }
    override fun scrollEnd() { log.add("scrollEnd") }
    override fun pinch(scale: Float) { log.add("pinch") }
    override fun gesture(g: Gest) { log.add(g.id) }
    override fun direct(phase: Int, x: Float, y: Float) { lastDirect = floatArrayOf(x, y); if (phase == 1) directMoves++; log.add("direct$phase") }
    override fun anchored(phase: Int, kind: Int, x: Float, y: Float) { lastAnchored = floatArrayOf(x, y); log.add("a$phase:$kind") }
    override fun feedback(kind: Int) {}
    /** Без промежуточных движений. */
    fun events() = log.filter { it != "move" && it != "scroll" && it != "dragMove" && it != "direct1" && it != "begin" && it != "rewind" }
}

class GestureEngineTest {
    private val s = FakeSched()
    private val r = Rec()
    private val e = GestureEngine(s, r)

    private fun at(t: Long) { s.advance(t) }
    private fun one(x: Float, y: Float) = listOf(Ptr(0, x, y))
    private fun two(x: Float, y: Float, gap: Float = 40f) = listOf(Ptr(0, x, y), Ptr(1, x + gap, y))
    private fun three(x: Float, y: Float) = listOf(Ptr(0, x, y), Ptr(1, x + 30, y), Ptr(2, x + 60, y))

    private fun tap(t: Long, x: Float = 100f, y: Float = 100f) {
        at(t); e.onDown(t, x, y)
        at(t + 60); e.onUp(t + 60, x, y)
    }

    @Test fun singleTapDoesNothing() {
        tap(0)
        at(1000)
        assertEquals(listOf<String>(), r.events())
    }

    @Test fun singleTapClicksWhenEnabled() {
        e.tapToClick = true
        tap(0)
        assertEquals(listOf("click"), r.events())
    }

    @Test fun doubleTapClicksOnce() {
        tap(0); tap(150)
        at(1000)
        assertEquals(listOf("click"), r.events())
    }

    @Test fun tripleTapGivesDoubleClick() {
        tap(0); tap(150); tap(300)
        at(1000)
        assertEquals(listOf("click", "click"), r.events())
    }

    @Test fun holdIsLongPress() {
        at(0); e.onDown(0, 50f, 50f)
        at(700); e.onUp(700, 50f, 50f)
        assertEquals(listOf("long"), r.events())
    }

    @Test fun moveMovesCursor() {
        at(0); e.onDown(0, 0f, 0f)
        for (i in 1..10) { at(i * 16L); e.onMove(i * 16L, one(i * 5f, 0f)) }
        at(200); e.onUp(200, 50f, 0f)
        at(2000)
        assertEquals(40f, r.moved, 0.01f) // первые 10 dp (до порога) не отправляются — без рывка на старте
        assertEquals(listOf<String>(), r.events())
    }

    @Test fun doubleTapHoldDrags() {
        tap(0)
        at(150); e.onDown(150, 100f, 100f)
        at(400)
        at(410); e.onMove(410, one(140f, 100f))
        at(500); e.onUp(500, 140f, 100f)
        assertEquals(listOf("dragStart", "dragEnd"), r.events())
    }

    @Test fun twoFingerVerticalScrolls() {
        at(0); e.onDown(0, 100f, 300f)
        at(20); e.onPointerDown(20, two(100f, 300f))
        for (i in 1..10) { at(20 + i * 16L); e.onMove(20 + i * 16L, two(100f, 300f - i * 10f)) }
        at(300); e.onPointerUp(300, one(100f, 200f))
        at(320); e.onUp(320, 100f, 200f)
        assertEquals(listOf("scrollStart", "scrollEnd"), r.events())
        assertEquals(-100f, r.scrolled, 0.01f)
    }

    @Test fun twoFingerRightIsBackGesture() {
        e.panHorizontal = false
        at(0); e.onDown(0, 100f, 300f)
        at(20); e.onPointerDown(20, two(100f, 300f))
        for (i in 1..6) { at(20 + i * 16L); e.onMove(20 + i * 16L, two(100f + i * 12f, 300f)) }
        at(200); e.onPointerUp(200, one(170f, 300f))
        at(210); e.onUp(210, 170f, 300f)
        assertEquals(listOf("two_right"), r.events())
    }

    @Test fun twoFingerLeftIsForwardGesture() {
        e.panHorizontal = false
        at(0); e.onDown(0, 300f, 300f)
        at(10); e.onPointerDown(10, two(300f, 300f))
        for (i in 1..6) { at(10 + i * 16L); e.onMove(10 + i * 16L, two(300f - i * 12f, 302f)) }
        at(200); e.onPointerUp(200, one(230f, 300f)); e.onUp(210, 230f, 300f)
        assertEquals(listOf("two_left"), r.events())
    }

    @Test fun twoFingerTap() {
        at(0); e.onDown(0, 100f, 100f)
        at(30); e.onPointerDown(30, two(100f, 100f))
        at(120); e.onPointerUp(120, one(100f, 100f))
        at(130); e.onUp(130, 100f, 100f)
        at(1000)
        assertEquals(listOf("two_tap"), r.events())
    }

    @Test fun pinch() {
        at(0); e.onDown(0, 100f, 100f)
        at(10); e.onPointerDown(10, two(100f, 100f, 40f))
        for (i in 1..8) { at(10 + i * 16L); e.onMove(10 + i * 16L, listOf(Ptr(0, 100f - i * 6f, 100f), Ptr(1, 140f + i * 6f, 100f))) }
        at(200); e.onPointerUp(200, one(52f, 100f)); e.onUp(210, 52f, 100f)
        assertEquals(listOf("pinch"), r.events())
    }

    @Test fun threeFingerGesturesAreOffByDefault() {
        at(0); e.onDown(0, 100f, 300f)
        at(10); e.onPointerDown(10, two(100f, 300f, 30f))
        at(20); e.onPointerDown(20, three(100f, 300f))
        at(150); e.onPointerUp(150, two(100f, 300f)); e.onPointerUp(155, one(100f, 300f)); e.onUp(160, 100f, 300f)
        assertEquals(listOf<String>(), r.events())
    }

    @Test fun threeFingerUpAndTap() {
        e.threeFingers = true
        at(0); e.onDown(0, 100f, 300f)
        at(10); e.onPointerDown(10, two(100f, 300f, 30f))
        at(20); e.onPointerDown(20, three(100f, 300f))
        for (i in 1..5) { at(20 + i * 16L); e.onMove(20 + i * 16L, three(100f, 300f - i * 10f)) }
        at(200); e.onPointerUp(200, two(100f, 250f)); e.onPointerUp(205, one(100f, 250f)); e.onUp(210, 100f, 250f)
        assertEquals(listOf("three_up"), r.events())

        r.log.clear()
        at(1000); e.onDown(1000, 100f, 300f)
        at(1010); e.onPointerDown(1010, two(100f, 300f, 30f))
        at(1020); e.onPointerDown(1020, three(100f, 300f))
        at(1150); e.onPointerUp(1150, two(100f, 300f)); e.onPointerUp(1155, one(100f, 300f)); e.onUp(1160, 100f, 300f)
        assertEquals(listOf("three_tap"), r.events())
    }

    @Test fun twoFingerHorizontalFlipsPagesLive() {
        at(0); e.onDown(0, 300f, 300f)
        at(10); e.onPointerDown(10, two(300f, 300f))
        for (i in 1..6) { at(10 + i * 16L); e.onMove(10 + i * 16L, two(300f - i * 12f, 303f)) }
        at(200); e.onPointerUp(200, one(228f, 300f)); e.onUp(210, 228f, 300f)
        assertEquals(listOf("scrollStart", "scrollEnd"), r.events())
        assertEquals(-72f, r.scrolledX, 0.01f)
        assertEquals(0f, r.scrolled, 0.01f) // ось зафиксирована
    }

    // ---- режим ① «Свайпы»: панель — сам экран

    @Test fun touchStartsAtOnceAndFollowsTheFinger() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 100f, 300f)
        assertEquals(listOf("direct0"), r.events())          // касание началось сразу, без ожиданий
        assertEquals(100f, r.lastDirect[0], 0.01f); assertEquals(300f, r.lastDirect[1], 0.01f)
        for (i in 1..6) { at(i * 10L); e.onMove(i * 10L, one(100f, 300f - i * 12f)) }
        at(80); e.onUp(80, 100f, 228f)
        assertEquals(listOf("direct0", "direct2"), r.events())
        assertEquals(6, r.directMoves)
        assertEquals(228f, r.lastDirect[1], 0.01f)
    }

    @Test fun touchSlowDragIsTheSameTouch() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 50f, 50f)
        at(600); e.onMove(600, one(50f, 90f))                // подержал и повёл — то же касание, никаких «режимов»
        at(900); e.onMove(900, one(80f, 140f))
        at(1200); e.onUp(1200, 80f, 140f)
        assertEquals(listOf("direct0", "direct2"), r.events())
        assertEquals(2, r.directMoves)
    }

    @Test fun touchTapIsPressAndReleaseAtTheSamePoint() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 200f, 120f)
        at(30); e.onMove(30, one(202f, 121f))                // дрожание пальца не сдвигает касание
        at(70); e.onUp(70, 203f, 122f)
        assertEquals(listOf("direct0", "direct2"), r.events())
        assertEquals(0, r.directMoves)
        assertEquals(200f, r.lastDirect[0], 0.01f); assertEquals(120f, r.lastDirect[1], 0.01f)
        tap(300, 200f, 120f)                                 // второй тап — на экране получится двойной
        assertEquals(listOf("direct0", "direct2", "direct0", "direct2"), r.events())
    }

    @Test fun touchHoldStaysDownUntilRelease() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 20f, 200f)
        at(1500); e.onMove(1500, one(21f, 202f))
        at(4000)
        assertEquals(listOf("direct0"), r.events())          // держим — палец на экране прижат (TikTok: ×2)
        assertEquals(0, r.directMoves)
        e.onUp(4000, 21f, 202f)
        assertEquals(listOf("direct0", "direct2"), r.events())
    }

    @Test fun touchHoldForgivesFingerDriftButStillDrags() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 20f, 200f)
        at(2000); e.onMove(2000, one(24f, 209f))             // палец сполз на ~10 dp — удержание не сбивается
        at(5000); e.onMove(5000, one(27f, 208f))
        assertEquals(0, r.directMoves)
        at(6000); e.onMove(6000, one(20f, 240f))             // а настоящее движение — перетаскивание
        at(6100); e.onUp(6100, 20f, 260f)
        assertEquals(listOf("direct0", "direct2"), r.events())
        assertEquals(1, r.directMoves)
        assertEquals(260f, r.lastDirect[1], 0.01f)
    }

    @Test fun touchSecondFingerCancelsInsteadOfTapping() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 100f, 300f)
        at(60); e.onPointerDown(60, two(100f, 300f))
        assertEquals(listOf("direct0", "direct3"), r.events()) // отмена, а не нажатие
        at(80); e.onMove(80, two(100f, 280f))
        at(100); e.onMove(100, two(100f, 240f))
        at(120); e.onPointerUp(120, one(100f, 240f)); e.onUp(130, 100f, 240f)
        assertEquals(listOf("direct0", "direct3", "scrollStart", "scrollEnd"), r.events())
    }

    @Test fun touchEarlySecondFingerCancelsEvenAMovedTouch() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 100f, 300f)
        at(20); e.onMove(20, one(100f, 270f))
        at(40); e.onPointerDown(40, two(100f, 270f))
        assertEquals(listOf("direct0", "direct3"), r.events())   // начало жеста двумя пальцами — не свайп
    }

    @Test fun touchLateSecondFingerEndsTheSwipe() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 100f, 300f)
        at(200); e.onMove(200, one(100f, 250f))
        at(400); e.onPointerDown(400, two(100f, 250f))
        assertEquals(listOf("direct0", "direct2"), r.events())
    }

    @Test fun touchIsCancelledWhenThePadLosesIt() {
        e.mode = GestureEngine.MODE_TOUCH
        at(0); e.onDown(0, 100f, 300f)
        at(20); e.onMove(20, one(100f, 270f))
        e.onCancel()
        assertEquals(listOf("direct0", "direct3"), r.events())
        assertTrue(e.isIdle)
    }

    // ---- режим ③ «Лента»

    @Test fun feedSwipesAreOneStepEach() {
        e.mode = GestureEngine.MODE_FEED
        // вверх — следующее видео: шаг сразу, как только палец ушёл на 8 dp, дальше — ничего
        at(0); e.onDown(0, 100f, 300f)
        for (i in 1..5) { at(i * 16L); e.onMove(i * 16L, one(100f, 300f - i * 15f)) }
        at(120); e.onUp(120, 100f, 225f)
        assertEquals(listOf("step1"), r.events())
        // вниз, влево (профиль), вправо (назад)
        r.log.clear()
        at(1000); e.onDown(1000, 100f, 200f)
        for (i in 1..5) { at(1000 + i * 16L); e.onMove(1000 + i * 16L, one(102f, 200f + i * 15f)) }
        at(1120); e.onUp(1120, 102f, 275f)
        at(2000); e.onDown(2000, 300f, 300f)
        for (i in 1..5) { at(2000 + i * 16L); e.onMove(2000 + i * 16L, one(300f - i * 20f, 302f)) }
        at(2120); e.onUp(2120, 200f, 302f)
        at(3000); e.onDown(3000, 50f, 300f)
        for (i in 1..5) { at(3000 + i * 16L); e.onMove(3000 + i * 16L, one(50f + i * 20f, 302f)) }
        at(3120); e.onUp(3120, 150f, 302f)
        assertEquals(listOf("step2", "step3", "step4"), r.events())
    }

    @Test fun feedTapDoubleTapAndHold() {
        e.mode = GestureEngine.MODE_FEED
        tap(0); tap(150)                          // пауза, а два подряд — лайк
        assertEquals(listOf("a0:0", "a2:0", "a0:0", "a2:0"), r.events())
        r.log.clear()
        at(1000); e.onDown(1000, 50f, 50f)        // держим — палец на краю видео (×2), пока не отпустим
        at(1900)
        assertEquals(listOf("a0:5"), r.events())
        assertEquals(50f, r.lastAnchored[0], 0.01f)   // где держим на тачпаде — с той стороны и край видео
        e.onMove(1900, one(53f, 52f))             // дрожание удержание не срывает
        at(2500); e.onUp(2500, 53f, 52f)
        assertEquals(listOf("a0:5", "a2:5"), r.events())
    }

    @Test fun feedHoldThenSwipeReleasesHoldAndSteps() {
        e.mode = GestureEngine.MODE_FEED
        at(0); e.onDown(0, 100f, 300f)
        at(800)
        for (i in 1..4) { at(800 + i * 16L); e.onMove(800 + i * 16L, one(100f, 300f - i * 5f)) }
        at(900); e.onUp(900, 100f, 280f)
        assertEquals(listOf("a0:5", "a3:5", "step1"), r.events())   // ×2 отменён (не нажатие), затем шаг
    }

    @Test fun feedTwoFingersWorkLikeOne() {
        e.mode = GestureEngine.MODE_FEED
        at(0); e.onDown(0, 100f, 300f)
        at(10); e.onPointerDown(10, two(100f, 300f))       // второй палец — точка отсчёта не прыгает
        for (i in 1..4) { at(10 + i * 16L); e.onMove(10 + i * 16L, two(100f, 300f - i * 6f)) }
        at(100); e.onPointerUp(100, one(100f, 276f)); e.onUp(110, 100f, 276f)
        assertEquals(listOf("step1"), r.events())
    }

    @Test fun scrollThenThirdFingerEndsScroll() {
        at(0); e.onDown(0, 100f, 300f)
        at(10); e.onPointerDown(10, two(100f, 300f))
        at(30); e.onMove(30, two(100f, 260f))
        at(40); e.onPointerDown(40, three(100f, 280f))
        at(60); e.onPointerUp(60, two(100f, 280f)); e.onPointerUp(70, one(100f, 280f)); e.onUp(80, 100f, 280f)
        assertEquals("scrollStart", r.events().first())
        assertTrue(r.events().contains("scrollEnd"))
    }
}
