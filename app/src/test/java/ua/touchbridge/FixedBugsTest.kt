package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class FixedBugsTest {
    /**
     * Link.assemble (Link.kt:226-246) не сверяет собранное с объявленным total: кадр «обещал» 10 байт,
     * а дошёл 4000-байтный; поток без «последней» части растёт без предела (каждая часть до 8 МБ).
     * Связь шифрована, но ещё ДО входа (AUTH/PAIR): любое устройство рядом после анонимного ECDH
     * может так съесть память службы экрана.
     */
    @Test fun bulkLargerThanDeclaredTotalIsRejected() {
        val l = LinkPair()
        try {
            l.chunk(7, 1, total = 10, type = P.APPS, body = ByteArray(2000))
            l.chunk(7, 2, body = ByteArray(2000))
            val f = l.got.poll(2, TimeUnit.SECONDS)
            val closed = l.screenClosedLatch.await(1, TimeUnit.SECONDS)
            assertTrue("собран кадр ${f?.second?.size} байт при объявленных 10; связь закрыта: $closed",
                (f == null || f.second.size <= 10) && closed)
        } finally { l.close() }
    }

    /** Украинский повтор: «гучніше три рази» — replace(" раз") срабатывает раньше " рази" (VoiceCommands.kt:90-91) → «трии». */
    @Test fun ukrainianRepeatCount() {
        fun c(s: String) = (VoiceCommands.parse(s) as? Cmd.Do)?.let { it.act to it.times }
        val bad = listOf(
            "гучніше три рази" to (Act.VOL_UP to 3),
            "тихіше два рази" to (Act.VOL_DOWN to 2),
            "гучніше дві" to (Act.VOL_UP to 2),       // «дві» нет в numbers
            "тихіше двічі" to (Act.VOL_DOWN to 2),     // «двічі», «тричі» нет
            "гучніше тричі" to (Act.VOL_UP to 3),
        ).filter { (s, want) -> c(s) != want }.map { (s, want) -> "«$s» → ${c(s)}, ждали $want" }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** Для англоязычного рынка: «next video» / «previous video» не узнаются, хотя «следующее видео» есть. */
    @Test fun englishVideoPhrases() {
        fun a(s: String) = (VoiceCommands.parse(s) as? Cmd.Do)?.act
        val bad = listOf("next video" to Act.SWIPE_UP, "previous video" to Act.SWIPE_DOWN, "go forward" to Act.FORWARD)
            .filter { (s, want) -> a(s) != want }.map { "«${it.first}» → ${a(it.first)}" }
        assertTrue(bad.toString(), bad.isEmpty())
    }

    /**
     * HidKeymap.key(c, "ru"/"uk") для символа, которого нет в ЙЦУКЕН, молча берёт клавишу из US-таблицы
     * (HidKeymap.kt:65), а компьютер в русской раскладке печатает по ней ДРУГОЙ символ: '/' → '.', '@' → '"',
     * 'a' → 'ф'. Hid.type (Hid.kt:147) это печатает. Правильно: null (пропуск/предупреждение) вместо подмены.
     */
    @Test fun cyrillicLayoutDoesNotSubstituteCharacters() {
        for (lang in listOf("ru", "uk")) {
            val seen = HashMap<Pair<Int, Int>, Char>()
            val clash = ArrayList<String>()
            for (c in (' '..'~') + "абвгдеєжзиіїйклмнопрстуфхцчшщьюяыэъё№".toList()) {
                val k = HidKeymap.key(c, lang) ?: continue
                val prev = seen.put(k.mod to k.code, c)
                if (prev != null && prev != c) clash.add("'$prev'/'$c'")
            }
            assertTrue("$lang: одна клавиша для разных символов (${clash.size}): ${clash.take(12)}", clash.isEmpty())
        }
    }

    /** «Открой ватсап» не находит WhatsApp: norm даёт «vhatsapp» vs «vatsap», порог AppCatalog.kt:63 не проходит. */
    @Test fun whatsappByRussianName() {
        val miss = ArrayList<String>()
        for ((label, spoken) in listOf("WhatsApp" to "ватсап", "WhatsApp" to "вотсап", "Facebook" to "фейсбук", "Gmail" to "джимейл")) {
            val l = AppCatalog.norm(label); val q = AppCatalog.query(spoken)
            val score = AppCatalog.score(l, q)
            if (score == 0) miss.add("«$spoken» ≠ $label ($q / $l)")
        }
        assertTrue(miss.toString(), miss.isEmpty())
    }
}
