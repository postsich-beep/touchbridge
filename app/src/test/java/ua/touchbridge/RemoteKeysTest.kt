package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Orient
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.KeyStepper

/** 1.1.8–1.1.9: громкость при погашенном экране пульта и поворот пульта кнопкой ⟳. */
class RemoteKeysTest {
    private val next = GestureEngine.A_UP
    private val prev = GestureEngine.A_DOWN

    /** Нажатия «тише» / «громче» с отпусканиями (так их отдаёт Android): каждое — один шаг. */
    @Test fun eachPressIsOneStep() {
        val k = KeyStepper()
        assertEquals(next, k.press(0, -1)); assertEquals(-1, k.press(90, 0))
        assertEquals(prev, k.press(300, 1)); assertEquals(-1, k.press(380, 0))
        // быстро дважды подряд — два шага
        assertEquals(next, k.press(1000, -1)); assertEquals(-1, k.press(1060, 0))
        assertEquals(next, k.press(1140, -1)); assertEquals(-1, k.press(1200, 0))
    }

    /** Кнопку держат две секунды (повторы каждые 50 мс) — один шаг, а не пролистанная лента. */
    @Test fun holdingIsOneStep() {
        val k = KeyStepper()
        val got = ArrayList<Int>()
        got.add(k.press(0, -1))
        var t = 500L
        while (t < 2500) { got.add(k.press(t, -1)); t += 50 }
        got.add(k.press(2510, 0))
        assertEquals(listOf(next), got.filter { it >= 0 })
        assertEquals(next, k.press(2700, -1))
    }

    /** Прошивка не присылает отпусканий: отдельные нажатия узнаются по паузе, дребезг — нет. */
    @Test fun withoutReleasesPauseSeparatesPresses() {
        val k = KeyStepper()
        assertEquals(next, k.press(0, -1))
        assertEquals(-1, k.press(120, -1))
        assertEquals(next, k.press(800, -1))
        assertEquals(prev, k.press(1500, 1))
    }

    /** Кнопки наоборот (настройка «Громче — следующее видео»). */
    @Test fun swappedKeys() {
        val k = KeyStepper().apply { swap = true }
        assertEquals(next, k.press(0, 1)); k.press(80, 0)
        assertEquals(prev, k.press(300, -1)); k.press(380, 0)
    }

    /** Запасной путь — по громкости музыки: отпусканий нет, нажатия раз в 0,4 с — каждое шаг. */
    @Test fun volumeFallbackCountsEachPress() {
        val k = KeyStepper(300L)
        val got = (0 until 5).map { k.press(it * 400L, -1) }
        assertEquals(List(5) { next }, got)
        // дребезг (два изменения громкости за 60 мс) — один шаг
        assertEquals(next, k.press(5000, -1)); assertEquals(-1, k.press(5060, -1))
    }

    @Test fun rotateButton() {
        // из горизонтали — всегда вертикаль
        assertEquals("portrait", Orient.next(true, 270, "landscape"))
        assertEquals("portrait", Orient.next(true, -1, "landscape_rev"))
        // в горизонталь — той стороной, куда наклонён телефон (270° — правый край вверху)
        assertEquals("landscape", Orient.next(false, 270, "landscape_rev"))
        assertEquals("landscape_rev", Orient.next(false, 90, "landscape"))
        // плашмя, лёжа или держат вертикально — как в прошлый раз
        assertEquals("landscape_rev", Orient.next(false, -1, "landscape_rev"))
        assertEquals("landscape", Orient.next(false, 0, "landscape"))
        assertEquals("landscape_rev", Orient.next(false, 180, "landscape_rev"))
        assertTrue(Orient.isLand("landscape_rev") && Orient.isLand("landscape"))
        assertTrue(!Orient.isLand("portrait") && !Orient.isLand("auto"))
    }
}
