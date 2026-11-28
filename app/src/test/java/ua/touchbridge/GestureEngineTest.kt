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
    var scrolled = 0f
    override fun move(dx: Float, dy: Float, dtMs: Long) { moved += dx; log.add("move") }
    override fun click() { log.add("click") }
    override fun longPress() { log.add("long") }
    override fun dragStart() { log.add("dragStart") }
    override fun dragMove(dx: Float, dy: Float) { log.add("dragMove") }
    override fun dragEnd() { log.add("dragEnd") }
    override fun scrollStart() { log.add("scrollStart") }
    override fun scroll(dx: Float, dy: Float) { scrolled += dy; log.add("scroll") }
    override fun scrollEnd() { log.add("scrollEnd") }
    override fun pinch(scale: Float) { log.add("pinch") }
    override fun gesture(g: Gest) { log.add(g.id) }
    override fun direct(phase: Int, x: Float, y: Float) { log.add("direct$phase") }
    override fun feed(kind: Int) { log.add("feed$kind") }
    override fun feedback(kind: Int) {}
    fun events() = log.filter { it != "move" && it != "scroll" && it != "dragMove" && !it.startsWith("direct1") }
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
        assertEquals(50f, r.moved, 0.01f)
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
        at(0); e.onDown(0, 100f, 300f)
        at(20); e.onPointerDown(20, two(100f, 300f))
        for (i in 1..6) { at(20 + i * 16L); e.onMove(20 + i * 16L, two(100f + i * 12f, 300f)) }
        at(200); e.onPointerUp(200, one(170f, 300f))
        at(210); e.onUp(210, 170f, 300f)
        assertEquals(listOf("two_right"), r.events())
    }

    @Test fun twoFingerLeftIsForwardGesture() {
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

    @Test fun threeFingerUpAndTap() {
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

    @Test fun directModeStreamsTouch() {
        e.directMode = true
        at(0); e.onDown(0, 10f, 10f)
        at(100)
        at(110); e.onMove(110, one(10f, 60f))
        at(200); e.onUp(200, 10f, 60f)
        assertEquals(listOf("direct0", "direct2"), r.events())

        r.log.clear()
        at(1000); e.onDown(1000, 10f, 10f)
        at(1030); e.onUp(1030, 10f, 10f)
        assertTrue(r.log == listOf("direct0", "direct2"))
    }

    @Test fun scrollThenThirdFingerEndsScroll() {
        at(0); e.onDown(0, 100f, 300f)
        at(10); e.onPointerDown(10, two(100f, 300f))
        at(30); e.onMove(30, two(100f, 280f))
        at(40); e.onPointerDown(40, three(100f, 280f))
        at(60); e.onPointerUp(60, two(100f, 280f)); e.onPointerUp(70, one(100f, 280f)); e.onUp(80, 100f, 280f)
        assertEquals("scrollStart", r.events().first())
        assertTrue(r.events().contains("scrollEnd"))
    }

    @Test fun feedModeLikeTikTok() {
        e.feedMode = true
        // палец вверх — следующее видео
        at(0); e.onDown(0, 100f, 300f)
        for (i in 1..5) { at(i * 16L); e.onMove(i * 16L, one(100f, 300f - i * 15f)) }
        at(120); e.onUp(120, 100f, 225f)
        // палец вниз — предыдущее
        at(1000); e.onDown(1000, 100f, 200f)
        for (i in 1..5) { at(1000 + i * 16L); e.onMove(1000 + i * 16L, one(102f, 200f + i * 15f)) }
        at(1120); e.onUp(1120, 102f, 275f)
        // тап — пауза, два тапа — два нажатия (на экране это лайк)
        tap(2000); tap(2150)
        // удержание
        at(3000); e.onDown(3000, 50f, 50f); at(3700); e.onUp(3700, 50f, 50f)
        // вправо — назад
        at(4000); e.onDown(4000, 50f, 300f)
        for (i in 1..5) { at(4000 + i * 16L); e.onMove(4000 + i * 16L, one(50f + i * 20f, 302f)) }
        at(4120); e.onUp(4120, 150f, 302f)
        assertEquals(listOf("feed1", "feed2", "feed0", "feed0", "feed5", "feed4"), r.events())
    }
}
