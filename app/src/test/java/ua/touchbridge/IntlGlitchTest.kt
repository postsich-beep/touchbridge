package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.L
import ua.touchbridge.core.SessionKeys
import ua.touchbridge.core.hex
import ua.touchbridge.core.tr
import ua.touchbridge.pad.VoiceCommands
import java.util.Locale

/** Глюки у пользователей в других странах (консилиум 2, «охотник за глюками»). */
class IntlGlitchTest {
    private fun <T> withLocale(tag: String, f: () -> T): T {
        val old = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(tag))
        try { return f() } finally { Locale.setDefault(old) }
    }

    /** Код сопряжения на экране должен быть из ASCII-цифр: пульт вводит их кнопками "0".."9". */
    @Test fun pairCodeAsciiInAnyLocale() {
        for (tag in listOf("ar-EG", "fa-IR", "bn-BD", "mr-IN", "ne-NP", "my-MM", "ar-u-nu-arab", "hi-IN-u-nu-deva")) {
            repeat(30) {
                val code = withLocale(tag) { Crypto.code() }
                assertTrue("$tag: код «$code» не из ASCII-цифр — пульт никогда не совпадёт", code.matches(Regex("[0-9]{6}")))
            }
        }
    }

    /** Следствие: доказательство кода от пульта ("007") не совпадает с ожидаемым экраном ("٠٠٧"). */
    @Test fun proofMismatchDemo() {
        val k = SessionKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val screenSide = withLocale("ar-EG") { "%03d".format(7) }
        val same = Crypto.eq(k.codeProof(screenSide), k.codeProof("007"))
        // фиксирует сам механизм: если формат локализован, совпадения нет
        assertEquals(screenSide == "007", same)
    }

    /** %x не локализуется — hex() безопасен (проверка, что не ложная тревога). */
    @Test fun hexStaysAscii() {
        val h = withLocale("ar-EG") { byteArrayOf(0x0a, 0x7f, -1).hex() }
        assertEquals("0a7fff", h)
    }

    /** Турецкая İ: lowercase() (Locale.ROOT) даёт "i̇" (i + U+0307) — поиск/команды «iş» не находят «İş». */
    @Test fun turkishDottedI() {
        val label = "İş Bankası"
        // как сейчас в PadPanels.kt:381/385 — не находит
        assertTrue(!label.lowercase().contains("iş"))
        // предложенное L.fold на обеих сторонах — находит; заодно «cafe» находит «Café»
        assertTrue(L.fold(label).contains(L.fold("iş")))
        assertTrue(L.fold("Café Mobile").contains(L.fold("cafe")))
        assertEquals("हिंदी", L.fold("हिंदी"))   // деванагари не калечим
        assertEquals("ガイド", L.fold("ガイド"))
    }

    @Test fun turkishUppercaseTitle() {
        // Base.sectionTitle: s.uppercase() без локали; для tr нужно «BİLGİ»
        assertEquals("BILGI", "bilgi".uppercase())          // сейчас: Base.kt:101
        val f = L::class.java.getDeclaredField("lang").apply { isAccessible = true }
        val old = L.lang
        try { f.set(L, "tr"); assertEquals("BİLGİ", L.upper("bilgi")) } finally { f.set(L, old) }
    }

    @Test fun voiceNormalizeTurkish() {
        assertEquals("ileri", VoiceCommands.normalize("İleri"))
    }

    /** Если добавить язык в L, но забыть строку tr(), пользователь должен увидеть английский, не русский. */
    @Test fun trFallbackIsEnglish() {
        val f = L::class.java.getDeclaredField("lang").apply { isAccessible = true }
        val old = L.lang
        try {
            f.set(L, "es")
            assertEquals("Cancel", tr("Отмена", "Скасувати", "Cancel"))
            assertTrue("распознавание речи для es: ${L.speechTag()}", !L.speechTag().startsWith("ru"))
        } finally { f.set(L, old) }
    }
}
