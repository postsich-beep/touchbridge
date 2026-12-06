package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.ConnectFlow
import ua.touchbridge.pad.ConnectFlow.Ev
import ua.touchbridge.pad.ConnectFlow.Hint
import ua.touchbridge.pad.ConnectFlow.Stage

/** 1.7: этапы подключения компьютера — только по событиям, подсказка при затянувшемся этапе, строки журнала. */
class ConnectFlowTest {
    private fun flow(at: Long = 1_000L) = ConnectFlow().apply { start(at) }

    @Test fun knownComputerGoesStraightToReady() {
        val f = flow()
        assertEquals(Stage.STARTING, f.stage)
        assertTrue(f.on(Ev.SERVICES, 1_100).log)
        assertEquals(Stage.STARTING, f.stage)
        assertTrue(f.on(Ev.ADVERTISING, 1_150).changed)
        assertEquals(Stage.VISIBLE, f.stage)
        assertTrue(f.on(Ev.LINK_UP, 2_300).changed)
        assertTrue(f.on(Ev.HOST, 2_310).changed)
        assertEquals(Stage.READY, f.stage)
        assertEquals(1_310L, f.elapsed(2_310))
        // после подключения этап не откатывается от чтений и подписок
        assertFalse(f.on(Ev.SUBSCRIBED, 2_400).changed)
        assertFalse(f.on(Ev.ADVERTISING, 2_500).changed)
        assertEquals(Stage.READY, f.stage)
    }

    @Test fun newComputerWalksAllStages() {
        val f = flow()
        f.on(Ev.ADVERTISING, 1_100)
        f.on(Ev.LINK_UP, 5_000)
        assertEquals(Stage.LINKED, f.stage)
        f.on(Ev.BONDING, 6_000)
        assertEquals(Stage.SECURING, f.stage)
        f.on(Ev.BONDED, 8_000)
        assertEquals(Stage.SETTING_UP, f.stage)
        f.on(Ev.HID_READ, 8_100)
        f.on(Ev.SUBSCRIBED, 8_500)
        assertEquals(Stage.SETTING_UP, f.stage)
        f.on(Ev.HOST, 8_600)
        assertEquals(Stage.READY, f.stage)
    }

    @Test fun neverGoesBackwardsWithoutLinkLoss() {
        val f = flow()
        f.on(Ev.ADVERTISING, 1_100)
        f.on(Ev.HID_READ, 2_000)
        assertEquals(Stage.SETTING_UP, f.stage)
        // запоздалые события более ранних этапов не тянут назад
        assertFalse(f.on(Ev.LINK_UP, 2_100).changed)
        assertFalse(f.on(Ev.BONDING, 2_200).changed)
        assertEquals(Stage.SETTING_UP, f.stage)
        // связь оборвалась — снова ждём
        assertTrue(f.on(Ev.LINK_DOWN, 2_300).changed)
        assertEquals(Stage.VISIBLE, f.stage)
        // и та же попытка снова попадёт в журнал
        assertTrue(f.on(Ev.LINK_UP, 3_000).log)
    }

    @Test fun hostLostReturnsToWaiting() {
        val f = flow()
        f.on(Ev.ADVERTISING, 1_100)
        f.on(Ev.HOST, 1_200)
        assertFalse(f.on(Ev.LINK_DOWN, 1_300).changed)
        assertTrue(f.on(Ev.HOST_LOST, 1_400).changed)
        assertEquals(Stage.VISIBLE, f.stage)
    }

    @Test fun closedScreenIgnoresEvents() {
        val f = ConnectFlow()
        assertEquals(Stage.IDLE, f.stage)
        f.on(Ev.LINK_UP, 10)
        f.on(Ev.HID_READ, 20)
        assertEquals(Stage.IDLE, f.stage)
        f.on(Ev.START, 30)
        assertEquals(Stage.STARTING, f.stage)
        f.on(Ev.STOP, 40)
        assertEquals(Stage.IDLE, f.stage)
    }

    @Test fun stallHintsAreAboutTheComputer() {
        val s = ConnectFlow.STALL_MS
        val f = flow(0)
        // пока службы открываются — не «затянулось»
        assertEquals(-1L, f.stallIn(100_000))
        assertEquals(Hint.NONE, f.hint(100_000, known = true))
        f.on(Ev.ADVERTISING, 100)
        assertEquals(s, f.stallIn(100))
        assertEquals(Hint.NONE, f.hint(100 + s - 1, known = true))
        assertEquals(Hint.WAKE, f.hint(100 + s, known = true))
        // новый компьютер: шаги и так на экране — отдельной подсказки нет
        assertEquals(Hint.NONE, f.hint(100 + s, known = false))
        f.on(Ev.LINK_UP, 20_000)
        assertEquals(Hint.NONE, f.hint(20_000 + s - 1, known = false))
        assertEquals(Hint.PICK, f.hint(20_000 + s, known = false))
        assertEquals(Hint.RETRY, f.hint(20_000 + s, known = true))
        f.on(Ev.BONDING, 40_000)
        assertEquals(Hint.CONFIRM, f.hint(40_000 + s, known = false))
        f.on(Ev.HID_READ, 60_000)
        assertEquals(Hint.RETRY, f.hint(60_000 + s, known = false))
        // чтения службы кусками — это движение, подсказку откладывают
        f.on(Ev.HID_READ, 65_000)
        assertEquals(Hint.NONE, f.hint(60_000 + s, known = false))
        assertEquals(4_000L, f.stallIn(70_000))
        f.on(Ev.HOST, 70_000)
        assertEquals(-1L, f.stallIn(200_000))
        assertEquals(Hint.NONE, f.hint(200_000, known = true))
    }

    @Test fun logLinesOnlyForNewThings() {
        val f = flow()
        assertTrue(f.on(Ev.ADVERTISING, 1).log)
        assertFalse(f.on(Ev.ADVERTISING, 2).log)
        f.on(Ev.LINK_UP, 3)
        assertTrue(f.on(Ev.HID_READ, 4).log)
        assertFalse(f.on(Ev.HID_READ, 5).log)
        f.on(Ev.HOST, 6)
        assertTrue(f.on(Ev.INTERVAL, 7).log)
        assertFalse(f.on(Ev.INTERVAL, 8).log)
        assertTrue(f.on(Ev.FIRST_MOVE, 9).log)
        assertFalse(f.on(Ev.FIRST_MOVE, 10).log)
        // новое подключение — первое движение и интервал снова в журнал
        f.on(Ev.HOST_LOST, 11)
        f.on(Ev.HOST, 12)
        assertTrue(f.on(Ev.INTERVAL, 13).log)
        assertTrue(f.on(Ev.FIRST_MOVE, 14).log)
    }

    @Test fun bluetoothBackOnStartsOverKeepingTheClock() {
        val f = flow(1_000)
        f.on(Ev.ADVERTISING, 1_100)
        f.on(Ev.HOST, 2_000)
        f.restart(9_000)
        assertEquals(Stage.STARTING, f.stage)
        assertTrue(f.on(Ev.ADVERTISING, 9_100).log)
        assertEquals(Stage.VISIBLE, f.stage)
        assertEquals(8_100L, f.elapsed(9_100))
        // закрытый экран не оживает
        val idle = ConnectFlow()
        idle.restart(5)
        assertEquals(Stage.IDLE, idle.stage)
    }

    /** Знак во время подключения: точки текут к монитору ровно, без рывка, когда узор повторяется. */
    @Test fun logoFlowIsSeamless() {
        val step = ua.touchbridge.ui.LogoMark.STEP
        val ms = ua.touchbridge.ui.LogoMark.FLOW_STEP_MS
        assertEquals(0f, ua.touchbridge.ui.LogoMark.flow(0), 1e-4f)
        assertEquals(step / 2, ua.touchbridge.ui.LogoMark.flow(ms / 2), 1e-3f)
        assertEquals(0f, ua.touchbridge.ui.LogoMark.flow(ms), 1e-4f)
        // внутри шага — только вперёд (к монитору)
        var prev = -1f
        for (t in 0 until ms step 16) { val f = ua.touchbridge.ui.LogoMark.flow(t); assertTrue(f > prev); prev = f }
        // узор при сдвиге на целый шаг тот же — повтор не виден
        val a = ArrayList<Pair<Float, Float>>(); ua.touchbridge.ui.LogoMark.forEachDash(0f) { x, y -> a.add(x to y) }
        val b = ArrayList<Pair<Float, Float>>(); ua.touchbridge.ui.LogoMark.forEachDash(step) { x, y -> b.add(x to y) }
        assertEquals(a, b)
    }

    @Test fun linkingStagesAnimateFlow() {
        assertFalse(Stage.VISIBLE.linking)
        assertTrue(Stage.LINKED.linking)
        assertTrue(Stage.SECURING.linking)
        assertTrue(Stage.SETTING_UP.linking)
        assertFalse(Stage.READY.linking)
    }
}
