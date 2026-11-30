package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.GestureLog
import ua.touchbridge.pad.Ptr

/** Консилиум 30.11: гипотезы инженера жестов. Каждый тест печатает, что вышло на самом деле. */
class ConsGestTest {
    private class Rig(mode: Int) {
        val s = FakeSched()
        val r = Rec()
        val e = GestureEngine(s, r).apply { this.mode = mode }
        fun at(t: Long) = s.advance(t)
        fun down(t: Long, x: Float, y: Float) { at(t); e.onDown(t, x, y) }
        fun mv(t: Long, x: Float, y: Float) { at(t); e.onMove(t, listOf(Ptr(0, x, y))) }
        fun up(t: Long, x: Float, y: Float) { at(t); e.onMove(t, listOf(Ptr(0, x, y))); e.onUp(t, x, y) }
    }

    private fun show(name: String, ev: List<String>) = println("    [$name] $ev")

    // H1. ③ ×2: палец держат 3 с и он медленно сползает на ~1,5 мм (10 dp) — ×2 сорван и видео перелистнуто
    @Test fun feedHoldSlowDriftDoesNotFlip() {
        val g = Rig(GestureEngine.MODE_FEED)
        g.down(0, 300f, 250f)
        var t = 16L; var y = 250f
        while (t < 1000) { g.mv(t, 300f, 250f); t += 16 }
        while (t < 3000) { y -= 0.08f; g.mv(t, 300f, y); t += 16 }   // ~10 dp за 2 с
        g.up(3000, 300f, y)
        show("H1 hold drift", g.r.events())
        assertEquals(listOf("a0:5", "a2:5"), g.r.events())
    }

    // H2. ③ палец лёг и «расплющился» на 7 dp (центр касания сместился), дальше стоит — ни ×2, ни тапа: мёртвое касание
    @Test fun feedSettledFingerStillHolds() {
        for ((dx, dy) in listOf(0f to 7f, 7f to 0f, 5f to -5f)) {
            val g = Rig(GestureEngine.MODE_FEED)
            g.down(0, 180f, 225f)
            g.mv(16, 180f + dx / 2, 225f + dy / 2); g.mv(32, 180f + dx, 225f + dy)
            var t = 48L
            while (t < 1500) { g.mv(t, 180f + dx, 225f + dy); t += 16 }
            g.up(1500, 180f + dx, 225f + dy)
            show("H2 settle ($dx,$dy)", g.r.events())
            assertEquals("($dx,$dy)", listOf("a0:5", "a2:5"), g.r.events())
        }
    }

    // H3. ③ «медленный» тап 300–350 мс — ни паузы, ни ×2
    @Test fun feedSlowTapIsATap() {
        for (dur in listOf(310L, 340L)) {
            val g = Rig(GestureEngine.MODE_FEED)
            g.down(0, 180f, 225f); g.mv(100, 181f, 226f); g.up(dur, 181f, 226f)
            g.at(2000)
            show("H3 tap $dur ms", g.r.events())
            assertEquals("$dur", listOf("a0:0", "a2:0"), g.r.events())
        }
    }

    // H4. ② короткое касание-«поправка» (3 dp), сразу за ним обычное ведение курсора — вместо курсора перетаскивание (свайп на экране)
    @Test fun mouseNudgeThenStrokeMovesCursor() {
        val g = Rig(GestureEngine.MODE_MOUSE)
        g.down(0, 100f, 100f); g.mv(40, 103f, 100f); g.up(80, 103f, 100f)
        g.down(250, 110f, 110f)
        for (i in 1..12) g.mv(250 + i * 16L, 110f + i * 5f, 110f)
        g.up(450, 170f, 110f)
        g.at(2000)
        show("H4 nudge+stroke", g.r.log.filter { it != "begin" })
        assertTrue(g.r.events().toString(), "dragStart" !in g.r.events())
        assertTrue("курсор ${g.r.moved}", g.r.moved > 40f)
    }

    // H5. ① держу палец (×2 в TikTok), второй палец случайно коснулся на 0,1 с — ×2 снят и «тап двумя» = долгое нажатие
    //     (на экране — в точке курсора, который в ① не двигается: не там, где пальцы)
    @Test fun touchHoldPlusStrayFingerIsNoLongPress() {
        val g = Rig(GestureEngine.MODE_TOUCH)
        g.down(0, 60f, 200f)
        g.at(800); g.e.onPointerDown(800, listOf(Ptr(0, 60f, 200f), Ptr(1, 250f, 300f)))
        g.at(900); g.e.onMove(900, listOf(Ptr(0, 60f, 200f), Ptr(1, 250f, 300f)))
        g.e.onPointerUp(900, listOf(Ptr(0, 60f, 200f)))
        g.at(3000); g.e.onUp(3000, 60f, 200f)
        show("H5 ① hold+stray", g.r.events())
        assertTrue(g.r.events().toString(), "two_tap" !in g.r.events())
    }

    // H7. «Чёрный ящик»: смена режима посреди касания (в приложении — onCancel) в записи не видна,
    //     replay меняет mode без отмены — ×2 из ③ «зависает» в проигрывании
    @Test fun replayModeSwitchMidTouchReleasesHold() {
        val text = """
            0 2 1000 D 0:100.0:300.0
            0 2 1100 M 0:100.0:300.0
            0 0 1500 M 0:100.0:300.0
            0 0 1600 M 0:100.0:300.0
            0 0 1600 E 0:100.0:300.0
        """.trimIndent()
        val s = FakeSched(); val r = Rec(); val e = GestureEngine(s, r)
        GestureLog.replay(GestureLog.parse(text), 0, e) { s.advance(it) }
        s.advance(5000)
        show("H7 replay", r.events())
        val c = r.events()
        assertEquals("×2 нажат ${c.count { it == "a0:5" }}, отпущен ${c.count { it == "a2:5" || it == "a3:5" }}",
            c.count { it == "a0:5" }, c.count { it == "a2:5" || it == "a3:5" })
    }

    // H8. ① второй палец лёг поздно (170 мс), первый успел сдвинуться на 7 dp — на экране «отпускание» короткого
    //     сдвига = тап (пауза в TikTok), а не отмена
    @Test fun touchLateSecondFingerAfterTinyMoveCancels() {
        val g = Rig(GestureEngine.MODE_TOUCH)
        g.down(0, 160f, 300f)
        for (i in 1..10) g.mv(i * 16L, 160f, 300f - i * 0.7f)
        g.at(170); g.e.onPointerDown(170, listOf(Ptr(0, 160f, 293f), Ptr(1, 200f, 293f)))
        show("H8 ① late 2nd", g.r.events())
        assertTrue(g.r.events().toString(), "direct2" !in g.r.events())
    }
}
