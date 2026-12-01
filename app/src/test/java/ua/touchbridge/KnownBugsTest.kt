package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.P
import ua.touchbridge.core.SessionKeys
import ua.touchbridge.pad.Cmd
import ua.touchbridge.pad.HidKeymap
import ua.touchbridge.pad.VoiceCommands
import ua.touchbridge.screen.AppCatalog
import java.util.concurrent.TimeUnit

/**
 * Настоящие ошибки, найденные тестами консилиума 01.12.2026. Красные, пока не исправлены;
 * в общий список запуска класс не входит — гоняется отдельно (после исправления тест переезжает в обычный класс).
 */
/**
 * Известное, но не исправленное в 1.2: активный «человек посередине» во время первого сопряжения может
 * перебрать код офлайн по доказательству пульта. Лечится PAKE (SPAKE2/CPace) — план на следующую версию.
 * Запуск вручную: EXTRA_TESTS=ua.touchbridge.KnownBugsTest.
 */
class KnownBugsTest {
    /**
     * Протокол сопряжения: пульт присылает HMAC(«tb pair »+код, transcript). Кто сидит посередине (подменил экран
     * в списке Wi-Fi/Bluetooth), получает это доказательство и перебирает ВСЕ коды офлайн — 10^3 за миллисекунды,
     * 10^6 (code6) за ~1-2 с, — после чего с первой попытки сопрягается с настоящим экраном.
     * 6 цифр от этого не спасают; нужен PAKE (SPAKE2) или сравнение кода, выведенного из transcript (SAS).
     */
    @Ignore("план: PAKE при сопряжении") @Test fun codeProofResistsOfflineGuessing() {
        val mitmTranscript = Crypto.random(32)
        val secret = "%06d".format(java.security.SecureRandom().nextInt(1_000_000))
        val proof = SessionKeys(Crypto.random(32), mitmTranscript).codeProof(secret)
        val keys = SessionKeys(ByteArray(32), mitmTranscript)
        val t0 = System.nanoTime()
        var found: String? = null
        for (i in 0 until 1_000_000) {
            val c = "%06d".format(i)
            if (Crypto.eq(keys.codeProof(c), proof)) { found = c; break }
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("    перебор 6-значного кода по перехваченному доказательству: ${found ?: "не найден"} за $ms мс")
        assertEquals("код восстановлен офлайн за $ms мс", null, found)
    }
}
