package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.screen.FeedText

/** 1.1.13: «подпись» экрана для проверки шага ленты — счётчики и номер фото в карусели её не меняют. */
class FeedTextTest {
    @Test fun countersAndCarouselIndexAreIgnored() {
        assertEquals(null, FeedText.norm("12.3K"))
        assertEquals(null, FeedText.norm("2/5"))
        assertEquals(null, FeedText.norm("0:15"))
        assertEquals("Photo of", FeedText.norm("Photo 2 of 5"))
        assertEquals("@cat_lover", FeedText.norm("@cat_lover"))
        assertEquals("Подробнее", FeedText.norm(" Подробнее "))
    }

    @Test fun sameVideoSameSignatureNextVideoDifferent() {
        fun sig(vararg t: String) = FeedText.join("com.zhiliaoapp.musically", t.mapNotNull { FeedText.norm(it) }.toSortedSet())
        // карусель перелистнула фото, счётчик лайков вырос — это всё ещё тот же пост
        val a = sig("@cat_lover", "Мой кот утром", "оригинальный звук", "Photo 1 of 5", "12.3K")
        val b = sig("@cat_lover", "Мой кот утром", "оригинальный звук", "Photo 2 of 5", "12.4K")
        assertEquals(a, b)
        assertTrue(!FeedText.moved(a, b, sawScroll = false))
        // следующий пост
        val c = sig("@dog_daily", "Прогулка", "оригинальный звук")
        assertTrue(FeedText.moved(a, c, sawScroll = false))
        // лента прокрутилась — сдвинулась, даже если надписи не успели смениться
        assertTrue(FeedText.moved(a, a, sawScroll = true))
        // надписи не прочитать — не перепроверяем (никакого второго свайпа)
        assertTrue(FeedText.moved(null, a, sawScroll = false))
        assertTrue(FeedText.moved(a, null, sawScroll = false))
        assertEquals(null, FeedText.join("pkg", emptyList()))
    }
}
