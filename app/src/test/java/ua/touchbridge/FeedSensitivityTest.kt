package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Ptr
import ua.touchbridge.screen.StepStats

/**
 * 1.8, жалоба 07.12.2026: в ③ «Ленте» свайп иногда не срабатывает и листает с задержкой.
 * Здесь — то, что проверяется без телефона: правила жестов на пульте и сводка шагов для журнала.
 */
class FeedSensitivityTest {
    /** Записывает и шаги, и заметки для журнала (feedNote). */
    private class NoteRec {
        val r = Rec()
        val notes = ArrayList<Int>()
        val out = object : ua.touchbridge.pad.GestureOut by r {
            override fun feedNote(how: Int, ms: Long, dx: Float, dy: Float) { notes.add(how) }
        }
    }

    private class Rig {
        val s = FakeSched()
        val n = NoteRec()
        val e = GestureEngine(s, n.out).apply { mode = GestureEngine.MODE_FEED }
        fun down(t: Long, x: Float, y: Float) { s.advance(t); e.onDown(t, x, y) }
        fun mv(t: Long, x: Float, y: Float) { s.advance(t); e.onMove(t, listOf(Ptr(0, x, y))) }
        fun up(t: Long, x: Float, y: Float) { s.advance(t); e.onMove(t, listOf(Ptr(0, x, y))); e.onUp(t, x, y) }
        fun events() = n.r.events()
    }

    // Палец лёг, постоял (×2 включился), через 1,5 с его медленно повели вверх — раньше шага не было вовсе.
    @Test fun slowSwipeAfterLongHoldSteps() {
        val g = Rig()
        g.down(0, 200f, 400f)
        var t = 16L
        while (t < 1500) { g.mv(t, 200f, 400f); t += 16 }
        // 0,05 dp/мс — медленнее, чем «быстрое движение» во время ×2 (8 dp за 150 мс)
        var y = 400f
        while (t < 3200) { y -= 0.8f; g.mv(t, 200f, y); t += 16 }
        g.up(3200, 200f, y)
        assertEquals(listOf("a0:5", "a3:5", "step1"), g.events())
        assertTrue(g.n.notes.toString(), GestureEngine.HOW_HOLD_FAR in g.n.notes)
    }

    // То же вниз — предыдущее видео; и вбок — шаг вбок.
    @Test fun slowSwipeAfterLongHoldStepsDownAndSideways() {
        for ((dx, dy, want) in listOf(Triple(0f, 1f, "step2"), Triple(-1f, 0f, "step3"))) {
            val g = Rig()
            g.down(0, 200f, 400f)
            var t = 16L
            while (t < 1200) { g.mv(t, 200f, 400f); t += 16 }
            var x = 200f; var y = 400f
            while (t < 3200) { x += dx * 0.8f; y += dy * 0.8f; g.mv(t, x, y); t += 16 }
            g.up(3200, x, y)
            assertEquals("$dx,$dy", listOf("a0:5", "a3:5", want), g.events())
        }
    }

    // ×2 держат, палец сползает на 20 dp за 3 с — это не свайп (36 dp за 1,5 с), ×2 не сорван; в журнал — «вёл при ×2».
    @Test fun holdCreepBelowFarIsNoStep() {
        val g = Rig()
        g.down(0, 200f, 400f)
        var t = 16L
        while (t < 1000) { g.mv(t, 200f, 400f); t += 16 }
        var y = 400f
        while (t < 4000) { y -= 0.11f; g.mv(t, 200f, y); t += 16 }
        g.up(4000, 200f, y)
        assertEquals(listOf("a0:5", "a2:5"), g.events())
        assertEquals(listOf(GestureEngine.NOTE_HOLD_MOVED), g.n.notes)
    }

    // ×2 держат минуту, палец за это время уполз на 60 dp (по 1 dp в секунду) — видео не листается.
    @Test fun veryLongHoldCreepIsNoStep() {
        val g = Rig()
        g.down(0, 200f, 400f)
        var t = 16L
        var y = 400f
        while (t < 60_000) { if (t > 1000) y -= 0.016f; g.mv(t, 200f, y); t += 16 }
        g.up(60_000, 200f, y)
        assertEquals(listOf("a0:5", "a2:5"), g.events())
    }

    // Обычный свайп — один шаг, в журнал «как»: вёл пальцем.
    @Test fun normalSwipeNotesHowItStepped() {
        val g = Rig()
        g.down(0, 200f, 400f)
        for (i in 1..6) g.mv(i * 16L, 200f, 400f - i * 6f)
        g.up(120, 200f, 364f)
        assertEquals(listOf("step1"), g.events())
        assertEquals(listOf(GestureEngine.HOW_MOVE), g.n.notes)
    }

    // Палец поёрзал на 7 dp наискосок и отпущен через 0,6 с: ни шага, ни тапа, ни ×2 — промах, он пишется в журнал.
    @Test fun moveWithoutResultIsNotedAsMiss() {
        val g = Rig()
        g.down(0, 200f, 400f)
        g.mv(50, 202f, 399f); g.mv(100, 204f, 398f); g.mv(150, 205f, 397f)
        g.mv(300, 206f, 396.5f)            // 7,2 dp от начала — больше 6: ×2 сразу не включается
        g.mv(450, 204f, 397.5f)            // и палец не замер — «расплющился и стоит» тоже нет
        g.up(600, 204f, 397.5f)
        assertEquals(listOf<String>(), g.events())
        assertEquals(listOf(GestureEngine.NOTE_MISS), g.n.notes)
    }

    // Тап — не промах: журнал о нём молчит.
    @Test fun tapIsNotAMiss() {
        val g = Rig()
        g.down(0, 200f, 400f); g.up(80, 201f, 400f)
        assertEquals(listOf("a0:0", "a2:0"), g.events())
        assertEquals(listOf<Int>(), g.n.notes)
    }

    // 1.8.1 (консилиум): большой палец полежал 0,2–0,55 с и пошёл вверх — сразу шаг; ×2 на экране не включался
    // (раньше ×2 включался с 0,35 с, и экран сначала снимал его, а уже потом листал).
    @Test fun restingThumbThenSwipeIsJustAStep() {
        for (rest in listOf(200L, 400L, 550L)) {
            val g = Rig()
            g.down(0, 200f, 400f)
            var t = 16L
            while (t < rest) { g.mv(t, 200f, 400.5f); t += 16 }
            for (i in 1..8) g.mv(rest + i * 16L, 200f, 400f - i * 6f)
            g.up(rest + 150, 200f, 352f)
            assertEquals("$rest", listOf("step1"), g.events())
        }
    }

    // Палец простоял 0,6 с — ×2, как и было; держим дальше — держится.
    @Test fun holdStartsAtSixHundredMs() {
        val g = Rig()
        g.down(0, 200f, 400f)
        g.s.advance(590)
        assertEquals(listOf<String>(), g.events())
        g.s.advance(610)
        assertEquals(listOf("a0:5"), g.events())
        g.up(2000, 200f, 400f)
        assertEquals(listOf("a0:5", "a2:5"), g.events())
    }

    // Флаги касания: бит «призрак пальца» — прежний (старые экраны читают только его), бит «Ленты» — новый.
    @Test fun touchFlagsKeepOldGhostBit() {
        assertEquals(1, ua.touchbridge.core.TouchFlag.GHOST)
        assertEquals(2, ua.touchbridge.core.TouchFlag.FEED)
    }

    // Сводка шагов телефона-экрана: раз в N шагов, потом с нуля.
    @Test fun stepStatsSummaryEveryN() {
        val st = StepStats(every = 3)
        assertNull(st.step(10, StepStats.PRE_SNAP, 0))
        st.result(StepStats.RES_TEXT)
        assertNull(st.step(400, StepStats.PRE_SYNC, 120))
        st.result(StepStats.RES_SWIPE2)
        val sum = st.step(40, StepStats.PRE_NONE, 0)
        assertNotNull(sum)
        val m = sum!!.toMap()
        assertEquals(3, m["n"])
        assertEquals(150L, m["wait_avg_ms"])
        assertEquals(400L, m["wait_max_ms"])
        assertEquals(120L, m["read_max_ms"])
        assertEquals(1, m["pre_snap"]); assertEquals(1, m["pre_read"]); assertEquals(1, m["pre_none"])
        assertEquals(1, m["moved_text"]); assertEquals(1, m["retry_swipe"])
        // после сводки — заново
        assertNull(st.step(1, StepStats.PRE_SNAP, 0))
        assertNull(st.step(1, StepStats.PRE_SNAP, 0))
        assertEquals(0, st.step(1, StepStats.PRE_SNAP, 0)!!.toMap()["retry_swipe"])
    }
}
