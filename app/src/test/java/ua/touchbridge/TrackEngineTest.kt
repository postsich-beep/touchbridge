package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.Computer
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.pad.TrackOut

/** Тачпад компьютера «как у MacBook» (1.2): клики, перетаскивание, прокрутка с инерцией, щипок, жесты 3/4 пальцами. */
class TrackEngineTest {
    class Out : TrackOut {
        val log = ArrayList<String>()
        var mx = 0f
        var my = 0f
        var wx = 0f
        var wy = 0f
        var scrolls = 0
        override fun move(dx: Float, dy: Float) { mx += dx; my += dy }
        override fun button(b: Int, down: Boolean) { log.add((if (down) "down" else "up") + b) }
        override fun scroll(wx: Float, wy: Float) { this.wx += wx; this.wy += wy; scrolls++ }
        override fun zoom(step: Int) { log.add("zoom$step") }
        override fun swipe(fingers: Int, dir: Int) { log.add("swipe$fingers:$dir") }
        override fun tap(fingers: Int) { log.add("tap$fingers") }
        override fun proOnly(what: Int) { log.add("pro$what") }
    }

    private fun eng(pro: Boolean = true): Triple<TrackEngine, Out, FakeSched> {
        val s = FakeSched()
        val o = Out()
        val e = TrackEngine(s, o).apply { this.pro = pro }
        return Triple(e, o, s)
    }

    private fun p(id: Int, x: Float, y: Float) = Ptr(id, x, y)

    /** Один палец ведём по прямой за ms миллисекунд шагами по 8 мс. */
    private fun drag1(e: TrackEngine, s: FakeSched, x0: Float, y0: Float, x1: Float, y1: Float, t0: Long, ms: Long): Long {
        e.down(t0, p(0, x0, y0))
        val n = (ms / 8).toInt().coerceAtLeast(1)
        for (i in 1..n) {
            val t = t0 + i * 8
            s.advance(t)
            e.move(t, listOf(p(0, x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n)))
        }
        val tEnd = t0 + n * 8 + 4
        s.advance(tEnd)
        e.up(tEnd, p(0, x1, y1))
        return tEnd
    }

    @Test fun tapIsClickAndDoesNotMovePointer() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f))
        s.advance(40); e.move(40, listOf(p(0, 103f, 102f)))
        s.advance(90); e.up(90, p(0, 103f, 102f))
        assertEquals(listOf("down1", "up1"), o.log)
        assertEquals(0f, o.mx, 0.001f)
    }

    @Test fun pointerCatchesUpAfterSlop() {
        val (e, o, s) = eng()
        drag1(e, s, 100f, 100f, 160f, 100f, 0, 200)
        assertTrue("курсор прошёл весь путь (с ускорением): ${o.mx}", o.mx >= 60f * e.baseGain * 0.99f)
        assertTrue(o.log.isEmpty())
    }

    @Test fun fastSwipeGoesFurtherThanSlow() {
        val (e1, o1, s1) = eng()
        drag1(e1, s1, 0f, 0f, 100f, 0f, 0, 800)
        val (e2, o2, s2) = eng()
        drag1(e2, s2, 0f, 0f, 100f, 0f, 0, 80)
        assertTrue("быстро ${o2.mx} > медленно ${o1.mx}", o2.mx > o1.mx * 1.3f)
    }

    @Test fun noAccelerationIsLinear() {
        val (e1, o1, s1) = eng()
        e1.accel = 0f
        drag1(e1, s1, 0f, 0f, 100f, 0f, 0, 800)
        val (e2, o2, s2) = eng()
        e2.accel = 0f
        drag1(e2, s2, 0f, 0f, 100f, 0f, 0, 80)
        // фильтр дрожания чуть отстаёт в момент отрыва пальца — на несколько пикселей, не больше
        assertEquals(o1.mx, o2.mx, 6f)
    }

    @Test fun doubleTapIsDoubleClick() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f)); s.advance(60); e.up(60, p(0, 100f, 100f))
        s.advance(180); e.down(180, p(0, 104f, 101f)); s.advance(240); e.up(240, p(0, 104f, 101f))
        assertEquals(listOf("down1", "up1", "down1", "up1"), o.log)
    }

    @Test fun tapThenTouchAndSlideDrags() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f)); s.advance(60); e.up(60, p(0, 100f, 100f))
        s.advance(200); e.down(200, p(0, 100f, 100f))
        for (i in 1..20) { val t = 200L + i * 10; s.advance(t); e.move(t, listOf(p(0, 100f + i * 4, 100f))) }
        assertEquals(listOf("down1", "up1", "down1"), o.log)
        assertTrue("кнопка зажата и курсор едет", o.mx > 60f)
        s.advance(500); e.up(500, p(0, 180f, 100f))
        assertEquals("up1", o.log.last())
    }

    @Test fun longPressIsRightClick() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f))
        s.advance(600)
        assertEquals(listOf("down2", "up2"), o.log)
        e.up(700, p(0, 100f, 100f))
        assertEquals(2, o.log.size)
    }

    @Test fun longPressOffDoesNothing() {
        val (e, o, s) = eng()
        e.longPressRight = false
        e.down(0, p(0, 100f, 100f)); s.advance(800); e.up(800, p(0, 100f, 100f))
        assertTrue(o.log.isEmpty())
    }

    @Test fun twoFingerTapIsRightClick() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f))
        s.advance(30); e.pointerDown(30, listOf(p(0, 100f, 100f), p(1, 140f, 100f)))
        s.advance(110); e.pointerUp(110, listOf(p(1, 140f, 100f)))
        s.advance(130); e.up(130, p(1, 140f, 100f))
        assertEquals(listOf("down2", "up2"), o.log)
    }

    private fun twoFingerScroll(e: TrackEngine, s: FakeSched, dy: Float, ms: Long, t0: Long = 0): Long {
        e.down(t0, p(0, 100f, 200f))
        s.advance(t0 + 20); e.pointerDown(t0 + 20, listOf(p(0, 100f, 200f), p(1, 140f, 200f)))
        val n = (ms / 8).toInt()
        for (i in 1..n) {
            val t = t0 + 20 + i * 8
            s.advance(t)
            e.move(t, listOf(p(0, 100f, 200f + dy * i / n), p(1, 140f, 200f + dy * i / n)))
        }
        val tu = t0 + 20 + n * 8 + 2
        s.advance(tu)
        e.pointerUp(tu, listOf(p(1, 140f, 200f + dy)))
        e.up(tu + 1, p(1, 140f, 200f + dy))
        return tu + 1
    }

    @Test fun naturalScrollFollowsFingers() {
        val (e, o, s) = eng()
        e.momentum = false
        twoFingerScroll(e, s, 100f, 300)
        // пальцы вниз → страница вниз → колесо «вверх» (> 0)
        assertTrue("wy=${o.wy}", o.wy > 90f)
        assertEquals(0f, o.wx, 0.01f)
        assertTrue(o.log.isEmpty())
    }

    @Test fun classicScrollIsReversed() {
        val (e, o, s) = eng()
        e.natural = false
        e.momentum = false
        twoFingerScroll(e, s, 100f, 300)
        assertTrue(o.wy < -90f)
    }

    @Test fun momentumKeepsScrollingAndStops() {
        val (e, o, s) = eng()
        val end = twoFingerScroll(e, s, -150f, 120)
        val atLift = o.wy
        s.advance(end + 400)
        assertTrue("после отпускания докатывается: ${o.wy} vs $atLift", o.wy < atLift - 20f)
        s.advance(end + 5000)
        val settled = o.wy
        s.advance(end + 6000)
        assertEquals(settled, o.wy, 0.001f)
    }

    @Test fun touchStopsMomentum() {
        val (e, o, s) = eng()
        val end = twoFingerScroll(e, s, -150f, 120)
        s.advance(end + 50)
        e.down(end + 50, p(0, 10f, 10f))
        val v = o.wy
        s.advance(end + 1000)
        assertEquals(v, o.wy, 0.001f)
        e.up(end + 1010, p(0, 10f, 10f))
    }

    @Test fun noMomentumWithoutPro() {
        val (e, o, s) = eng(pro = false)
        val end = twoFingerScroll(e, s, -150f, 120)
        val v = o.wy
        s.advance(end + 1000)
        assertEquals(v, o.wy, 0.001f)
    }

    @Test fun slowLiftHasNoMomentum() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 200f)); s.advance(20); e.pointerDown(20, listOf(p(0, 100f, 200f), p(1, 140f, 200f)))
        for (i in 1..20) { val t = 20L + i * 8; s.advance(t); e.move(t, listOf(p(0, 100f, 200f - i * 5), p(1, 140f, 200f - i * 5))) }
        // пальцы остановились и только потом поднялись
        s.advance(400); e.pointerUp(400, listOf(p(1, 140f, 100f))); e.up(401, p(1, 140f, 100f))
        val v = o.wy
        s.advance(2000)
        assertEquals(v, o.wy, 0.001f)
    }

    @Test fun pinchZoomsInSteps() {
        val (e, o, s) = eng()
        e.down(0, p(0, 150f, 200f)); s.advance(10); e.pointerDown(10, listOf(p(0, 150f, 200f), p(1, 170f, 200f)))
        for (i in 1..30) { val t = 10L + i * 10; s.advance(t); e.move(t, listOf(p(0, 150f - i * 3, 200f), p(1, 170f + i * 3, 200f))) }
        val ins = o.log.count { it == "zoom1" }
        assertTrue("приблизить несколько раз: ${o.log}", ins >= 3)
        assertTrue(o.log.none { it == "zoom-1" })
        assertEquals(0f, o.wy, 3f)
        e.pointerUp(400, listOf(p(1, 260f, 200f))); e.up(401, p(1, 260f, 200f))
        assertTrue("щипок — не правый клик", o.log.none { it.startsWith("down") })
    }

    @Test fun pinchWithoutProOnlyHints() {
        val (e, o, s) = eng(pro = false)
        e.down(0, p(0, 150f, 200f)); s.advance(10); e.pointerDown(10, listOf(p(0, 150f, 200f), p(1, 170f, 200f)))
        for (i in 1..30) { val t = 10L + i * 10; s.advance(t); e.move(t, listOf(p(0, 150f - i * 3, 200f), p(1, 170f + i * 3, 200f))) }
        assertTrue(o.log.none { it.startsWith("zoom") })
        assertEquals(1, o.log.count { it == "pro${TrackEngine.PRO_PINCH}" })
    }

    private fun swipeN(e: TrackEngine, s: FakeSched, n: Int, dx: Float, dy: Float) {
        e.down(0, p(0, 100f, 200f))
        val ps = (0 until n).map { p(it, 100f + it * 30, 200f) }
        s.advance(30); e.pointerDown(30, ps)
        for (i in 1..12) {
            val t = 30L + i * 10
            s.advance(t)
            e.move(t, ps.map { p(it.id, it.x + dx * i / 12, it.y + dy * i / 12) })
        }
        e.pointerUp(200, ps.drop(1).map { p(it.id, it.x + dx, it.y + dy) })
        e.up(201, p(n - 1, 0f, 0f))
    }

    @Test fun threeFingerSwipeUpOnce() {
        val (e, o, s) = eng()
        swipeN(e, s, 3, 0f, -90f)
        assertEquals(listOf("swipe3:${TrackEngine.DIR_UP}"), o.log)
    }

    @Test fun fourFingerSwipeLeft() {
        val (e, o, s) = eng()
        swipeN(e, s, 4, -90f, 0f)
        assertEquals(listOf("swipe4:${TrackEngine.DIR_LEFT}"), o.log)
    }

    @Test fun threeFingerSwipeWithoutProHints() {
        val (e, o, s) = eng(pro = false)
        swipeN(e, s, 3, 0f, -90f)
        assertEquals(listOf("pro${TrackEngine.PRO_SWIPE}"), o.log)
    }

    @Test fun threeFingerDragHoldsButton() {
        val (e, o, s) = eng()
        e.threeDrag = true
        swipeN(e, s, 3, 90f, 0f)
        assertEquals(listOf("down1", "up1"), o.log)
        assertTrue(o.mx > 80f)
    }

    @Test fun threeFingerTapIsMiddle() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f))
        s.advance(20); e.pointerDown(20, listOf(p(0, 100f, 100f), p(1, 130f, 100f)))
        s.advance(40); e.pointerDown(40, listOf(p(0, 100f, 100f), p(1, 130f, 100f), p(2, 160f, 100f)))
        s.advance(150); e.pointerUp(150, listOf(p(1, 130f, 100f), p(2, 160f, 100f)))
        e.pointerUp(155, listOf(p(2, 160f, 100f)))
        e.up(160, p(2, 160f, 100f))
        assertEquals(listOf("tap3"), o.log)
    }

    @Test fun cancelReleasesButton() {
        val (e, o, s) = eng()
        e.down(0, p(0, 100f, 100f)); s.advance(60); e.up(60, p(0, 100f, 100f))
        s.advance(200); e.down(200, p(0, 100f, 100f))
        e.cancel()
        assertEquals("up1", o.log.last())
    }

    @Test fun fuzzNeverLeavesButtonHeld() {
        val r = java.util.Random(7)
        repeat(300) {
            val (e, o, s) = eng(pro = r.nextBoolean())
            e.threeDrag = r.nextBoolean()
            var t = 0L
            val ids = ArrayList<Int>()
            fun ptrs() = ids.map { p(it, 50f + r.nextFloat() * 200, 50f + r.nextFloat() * 300) }
            ids.add(0); e.down(t, ptrs()[0])
            repeat(40) {
                t += 5 + r.nextInt(40); s.advance(t)
                when (r.nextInt(6)) {
                    0 -> if (ids.size < 4) { ids.add(ids.size); e.pointerDown(t, ptrs()) }
                    1 -> if (ids.size > 1) { ids.removeAt(ids.size - 1); e.pointerUp(t, ptrs()) }
                    else -> e.move(t, ptrs())
                }
            }
            while (ids.size > 1) { ids.removeAt(ids.size - 1); t += 5; e.pointerUp(t, ptrs()) }
            t += 5; e.up(t, p(0, 0f, 0f))
            s.advance(t + 10_000)
            val downs = o.log.count { it.startsWith("down") }
            val ups = o.log.count { it.startsWith("up") }
            assertEquals("нажатия и отпускания парные: ${o.log}", downs, ups)
        }
    }

    // ------------------------------------------------------------------ профили ОС

    @Test fun macGesturesAreMacShortcuts() {
        assertEquals(Computer.Chord(Computer.CTRL, Computer.K_UP), Computer.chord(Computer.MAC, Computer.action(Computer.MAC, emptyMap(), 3, TrackEngine.DIR_UP, false).let { it }))
        assertEquals(Computer.A.DESK_NEXT, Computer.action(Computer.MAC, emptyMap(), 3, TrackEngine.DIR_LEFT, false))
        // с перетаскиванием тремя пальцами четыре пальца берут жесты трёх
        assertEquals(Computer.A.OVERVIEW, Computer.action(Computer.MAC, emptyMap(), 4, TrackEngine.DIR_UP, true))
    }

    @Test fun windowsGestures() {
        assertEquals(Computer.Chord(Computer.GUI, Computer.K_TAB), Computer.chord(Computer.WIN, Computer.A.OVERVIEW))
        assertEquals(Computer.Chord(Computer.GUI, Computer.K_D), Computer.chord(Computer.WIN, Computer.A.SHOW_DESKTOP))
        assertEquals(Computer.Chord(Computer.CTRL or Computer.GUI, Computer.K_RIGHT), Computer.chord(Computer.WIN, Computer.A.DESK_NEXT))
    }

    @Test fun everyDefaultHasAShortcut() {
        for (os in Computer.OSES) for ((k, a) in Computer.defaults(os)) {
            assertTrue("$os $k → $a без сочетания", a == Computer.A.NONE || Computer.chord(os, a) != null)
            assertTrue("$os $k → $a нет в списке выбора", a in Computer.choices(os))
        }
    }

    @Test fun customOverridesSurviveRoundTrip() {
        val m = mapOf("3u" to Computer.A.BACK, "4l" to Computer.A.SEARCH)
        assertEquals(m, Computer.parse(Computer.format(m)))
        assertEquals(Computer.A.BACK, Computer.action(Computer.WIN, Computer.parse("3u=BACK;bad=ZZZ;4l"), 3, TrackEngine.DIR_UP, false))
    }

    @Test fun guessOsFromName() {
        assertEquals(Computer.MAC, Computer.guess("Aleksey's MacBook Pro"))
        assertEquals(Computer.MAC, Computer.guess("iMac"))
        assertEquals(Computer.TV, Computer.guess("[TV] Samsung 7 Series"))
        assertEquals(Computer.TV, Computer.guess("BRAVIA 4K"))
        assertEquals(Computer.WIN, Computer.guess("DESKTOP-7Q2LM3F"))
        assertEquals(Computer.LINUX, Computer.guess("ubuntu-laptop"))
        assertEquals(null, Computer.guess("JBL Flip 5"))
        assertEquals(Computer.WIN, Computer.effective("auto", "JBL Flip 5"))
        assertEquals(Computer.LINUX, Computer.effective("linux", "MacBook"))
    }

    @Test fun shortcutsPerOs() {
        assertEquals(Computer.Chord(Computer.GUI, Computer.K_C), Computer.keyChord(Computer.MAC, Computer.Key.COPY))
        assertEquals(Computer.Chord(Computer.CTRL, Computer.K_C), Computer.keyChord(Computer.WIN, Computer.Key.COPY))
        assertEquals(Computer.Chord(Computer.CTRL, Computer.K_Y), Computer.keyChord(Computer.WIN, Computer.Key.REDO))
        assertTrue(Computer.Key.COPY !in Computer.keys(Computer.TV))
        assertTrue(Computer.Key.UP in Computer.keys(Computer.TV))
    }

    @Test fun zoomPerOs() {
        assertEquals(Computer.Chord(Computer.GUI, Computer.K_EQUAL), Computer.zoomChord(Computer.MAC, 1))
        assertEquals(Computer.Chord(Computer.CTRL), Computer.zoomChord(Computer.WIN, -1))
        assertEquals(null, Computer.zoomChord(Computer.TV, 1))
    }
}
