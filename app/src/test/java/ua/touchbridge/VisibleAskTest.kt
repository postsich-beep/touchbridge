package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.VisibleAsk

/** 1.8: классический способ сам просит Android сделать телефон видимым — вместо шага «Нажмите «Сделать видимым»». */
class VisibleAskTest {
    private val lap = VisibleAsk.DURATION_S * 1000L

    @Test fun asksOnceWhenStepsShownAndPhoneHidden() {
        val v = VisibleAsk()
        // профиль ещё не готов или шагов нет — не спрашиваем
        assertFalse(v.shouldAuto(need = false, visible = false, now = 1_000))
        // уже видим (например, открыты настройки Bluetooth) — не спрашиваем
        assertFalse(v.shouldAuto(need = true, visible = true, now = 1_000))
        // до первого вопроса кнопки нет — она мелькала бы перед окном Android
        assertFalse(v.showButton(need = true, visible = false))
        assertTrue(v.shouldAuto(need = true, visible = false, now = 1_000))
        v.asking(1_000, auto = true)
        // окно открыто — второй раз не спрашиваем и кнопку не показываем
        assertTrue(v.pending)
        assertFalse(v.shouldAuto(need = true, visible = false, now = 1_100))
        assertFalse(v.showButton(need = true, visible = false))
        v.answered(allowed = true)
        assertFalse(v.declined)
        // видимость включилась — ни вопроса, ни кнопки
        assertFalse(v.shouldAuto(need = true, visible = true, now = 2_000))
        assertFalse(v.showButton(need = true, visible = true))
    }

    @Test fun visibilityEndedAsksAgainAfterLapThenStops() {
        val v = VisibleAsk()
        var t = 1_000L
        repeat(VisibleAsk.AUTO_MAX) {
            assertTrue("попытка ${it + 1}", v.shouldAuto(need = true, visible = false, now = t))
            v.asking(t, auto = true)
            v.answered(allowed = true)
            // видимость кончилась раньше срока — до конца круга сами не спрашиваем, но кнопка есть
            assertFalse(v.shouldAuto(need = true, visible = false, now = t + lap - 1))
            assertTrue(v.showButton(need = true, visible = false))
            t += lap
        }
        assertEquals(VisibleAsk.AUTO_MAX, v.autos)
        // лимит: телефон оставили на шагах — окно больше само не выскакивает, остаётся кнопка
        assertFalse(v.shouldAuto(need = true, visible = false, now = t + 10 * lap))
        assertTrue(v.showButton(need = true, visible = false))
        // экран открыли заново — снова спрашиваем сами
        v.opened()
        assertTrue(v.shouldAuto(need = true, visible = false, now = t + 10 * lap))
    }

    @Test fun declineStopsAutoUntilReopenOrButton() {
        val v = VisibleAsk()
        v.asking(1_000, auto = true)
        v.answered(allowed = false)
        assertTrue(v.declined)
        assertFalse(v.shouldAuto(need = true, visible = false, now = 1_000 + 2 * lap))
        assertTrue(v.showButton(need = true, visible = false))
        // кнопка — человек передумал: отказ больше не в силе
        v.asking(1_000 + 2 * lap, auto = false)
        assertFalse(v.declined)
        assertEquals(1, v.autos)
        v.answered(allowed = false)
        // новое открытие экрана снимает отказ
        v.opened()
        assertFalse(v.declined)
        assertEquals(0, v.autos)
        assertTrue(v.shouldAuto(need = true, visible = false, now = 1_000 + 3 * lap))
    }

    @Test fun returnFromSystemWindowIsNotANewOpening() {
        val v = VisibleAsk()
        v.asking(1_000, auto = true)
        // на части прошивок окно Android останавливает экран: onStart до ответа — не сбрасывать
        v.opened()
        assertTrue(v.pending)
        assertEquals(1, v.autos)
        v.answered(allowed = false)
        assertTrue(v.declined)
        // и сразу после ответа не спрашивать снова
        assertFalse(v.shouldAuto(need = true, visible = false, now = 1_200))
    }
}
