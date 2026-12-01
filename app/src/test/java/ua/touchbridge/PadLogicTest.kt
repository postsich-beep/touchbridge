package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.core.Orient
import ua.touchbridge.pad.Cmd
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.GestureLog
import ua.touchbridge.pad.HidKeymap
import ua.touchbridge.pad.KeyStepper
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.VoiceCommands
import ua.touchbridge.screen.AppCatalog

/** Чистая логика пульта, не покрытая другими тестами: запись жестов, голос, HID-раскладки, поиск приложений. */
class PadLogicTest {
    /** «Чёрный ящик»: запись → dump → parse даёт те же события (до 0,1 dp), заголовок и старые строки отбрасываются. */
    @Test fun gestureLogRecordDumpParseRoundTrip() {
        GestureLog.clear(); GestureLog.enabled = false
        try {
            GestureLog.record(0, 1, 5, 'D', listOf(Ptr(0, 1f, 1f)))
            assertEquals(0, GestureLog.size) // выключено — не пишем
            GestureLog.enabled = true
            GestureLog.record(0, 1, 1000, 'D', listOf(Ptr(0, 100.04f, 299.96f)))
            GestureLog.record(1, 2, 1016, 'P', listOf(Ptr(0, 100f, 300f), Ptr(3, -2.26f, 12345.5f)))
            GestureLog.record(1, 2, 1032, 'C', emptyList())
            val ev = GestureLog.parse(GestureLog.dump("1.1.13 Test sdk=34"))
            assertEquals(listOf('D', 'P', 'C'), ev.map { it.kind })
            assertEquals(listOf(0, 1, 1), ev.map { it.zone }); assertEquals(listOf(1, 2, 2), ev.map { it.mode })
            assertEquals(listOf(1000L, 1016L, 1032L), ev.map { it.t })
            assertEquals(100.0f, ev[0].ptrs[0].x, 1e-4f); assertEquals(300.0f, ev[0].ptrs[0].y, 1e-4f)
            assertEquals(3, ev[1].ptrs[1].id); assertEquals(-2.3f, ev[1].ptrs[1].x, 1e-4f); assertEquals(12345.5f, ev[1].ptrs[1].y, 1e-3f)
            assertEquals(0, ev[2].ptrs.size)
            // хранится только последняя минута
            GestureLog.record(0, 1, 61_017, 'M', listOf(Ptr(0, 1f, 1f)))
            assertEquals(listOf(1032L, 61_017L), GestureLog.parse(GestureLog.dump("")).map { it.t })
        } finally { GestureLog.enabled = false; GestureLog.clear() }
    }

    private fun act(s: String) = (VoiceCommands.parse(s) as? Cmd.Do)?.let { it.act to it.times }

    @Test fun voiceCommandsMoreForms() {
        assertEquals(Act.VOL_UP to 3, act("Громче 3 раза!"))
        assertEquals(Act.VOL_DOWN to 5, act("тише пять раз"))
        assertEquals(Act.VOL_UP to 10, act("громче 50 раз")) // не больше 10
        assertEquals(Act.VOL_UP to 2, act("louder twice"))
        assertEquals(Act.VOL_UP to 3, act("volume up 3 times"))
        assertEquals(Act.VOL_UP to 3, act("громче громче громче"))
        assertEquals(Act.FORWARD to 1, act("Вперёд."))   // ё → е, точка
        assertEquals(Act.SWIPE_LEFT to 1, act("свайп влево")) // длинная фраза важнее «влево»
        assertEquals(Act.CURSOR_CENTER to 1, act("курсор в центр"))
        assertEquals(Act.HOME to 1, act("на головну"))
        assertNull(VoiceCommands.parse("")); assertNull(VoiceCommands.parse("  ,.!  "))
        assertNull(VoiceCommands.parse("назадник")) // часть слова — не команда
        // набор текста сохраняет регистр и знаки; «напиши текст …» — без слова «текст»
        assertEquals("Привет, Мир!", (VoiceCommands.parse("напиши текст Привет, Мир!") as Cmd.Type).text)
        assertEquals("Hello", (VoiceCommands.parse("Type: Hello") as Cmd.Type).text)
        assertNull(VoiceCommands.parse("напиши") as? Cmd.Type)
        // «открой приложение …» / «відкрий застосунок …»
        assertEquals("телеграм", (VoiceCommands.parse("Открой приложение Телеграм") as Cmd.Open).app)
        assertEquals("вайбер", (VoiceCommands.parse("відкрий застосунок вайбер") as Cmd.Open).app)
        // все действия из голоса — существующие и назначаемые
        for (s in listOf("назад", "домой", "громче", "лайк", "скриншот", "ускорь", "нажми", "ассистент")) {
            val a = act(s)!!.first
            assertTrue("$s → $a", a in Act.gestureChoices || a == Act.SPEED)
        }
    }

    /** Английская раскладка: каждый печатный символ ASCII набирается, и разные символы — разные клавиши. */
    @Test fun hidUsLayoutCoversAsciiInjectively() {
        val seen = HashMap<Pair<Int, Int>, Char>()
        for (c in ' '..'~') {
            val k = HidKeymap.key(c, "en") ?: throw AssertionError("нет клавиши для '$c'")
            val prev = seen.put(k.mod to k.code, c)
            assertTrue("'$c' и '$prev' — одна клавиша", prev == null)
            assertTrue(k.code in 0x04..0x38 && (k.mod == 0 || k.mod == HidKeymap.SHIFT))
        }
        assertEquals(HidKeymap.ENTER, HidKeymap.key('\n', "en")!!.code)
        assertNull(HidKeymap.key('ж', "en")) // кириллицы в en нет — пропускается, а не печатается мусор
    }

    /** Кириллица: все буквы русского и украинского алфавита (обоих регистров) есть в своей раскладке. */
    @Test fun hidCyrillicLayoutsCoverAlphabets() {
        val ru = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        val uk = "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя"
        for ((lang, abc) in listOf("ru" to ru, "uk" to uk)) {
            val keys = HashMap<Pair<Int, Int>, Char>()
            for (c in abc + abc.uppercase()) {
                val k = HidKeymap.key(c, lang) ?: throw AssertionError("$lang: нет '$c'")
                val prev = keys.put(k.mod to k.code, c)
                assertTrue("$lang: '$c' и '$prev' — одна клавиша", prev == null)
                assertEquals("$lang '$c'", if (c.isUpperCase()) HidKeymap.SHIFT else 0, k.mod)
            }
        }
        // знаки ЙЦУКЕН: точка — на месте «/», запятая — Shift+«/», «№» — Shift+3
        assertEquals(0x38, HidKeymap.key('.', "uk")!!.code)
        assertEquals(HidKeymap.SHIFT to 0x38, HidKeymap.key(',', "ru")!!.let { it.mod to it.code })
        assertEquals(HidKeymap.SHIFT to 0x20, HidKeymap.key('№', "ru")!!.let { it.mod to it.code })
        assertEquals(0x35, HidKeymap.key('’', "uk")!!.code) // апостроф в «п’ять»
    }

    @Test fun appNameNormalizationAndDistance() {
        // латиница и кириллица сводятся к одному
        for ((a, b) in listOf("Instagram" to "инстаграм", "Netflix" to "нетфликс", "Spotify" to "спотифай", "Chrome" to "хром")) {
            val na = AppCatalog.norm(a); val nb = AppCatalog.norm(b)
            assertTrue("$a=$na / $b=$nb", na == nb || na.contains(nb) || nb.contains(na) || AppCatalog.distance(na, nb) <= maxOf(1, nb.length / 4))
        }
        assertEquals("", AppCatalog.norm("  !!! "))
        assertEquals("ok2", AppCatalog.norm("O.K. 2"))
        // расстояние Левенштейна: симметрично, 0 для равных, длина для пустой
        for ((a, b) in listOf("kitten" to "sitting", "" to "abc", "flaw" to "lawn", "tiktok" to "tiktok")) {
            assertEquals(AppCatalog.distance(a, b), AppCatalog.distance(b, a))
        }
        assertEquals(3, AppCatalog.distance("kitten", "sitting"))
        assertEquals(3, AppCatalog.distance("", "abc"))
        assertEquals(0, AppCatalog.distance("tiktok", "tiktok"))
    }

    /** Кнопка ⟳: границы секторов наклона (OrientationEventListener 0..359, -1 — неизвестно). */
    @Test fun orientSectorEdges() {
        assertEquals("landscape_rev", Orient.next(false, 60, "landscape"))
        assertEquals("landscape_rev", Orient.next(false, 120, "landscape"))
        assertEquals("landscape", Orient.next(false, 59, "landscape"))
        assertEquals("landscape", Orient.next(false, 121, "landscape"))
        assertEquals("landscape", Orient.next(false, 240, "landscape_rev"))
        assertEquals("landscape", Orient.next(false, 300, "landscape_rev"))
        assertEquals("landscape_rev", Orient.next(false, 239, "landscape_rev"))
        assertEquals("landscape_rev", Orient.next(false, 301, "landscape_rev"))
        assertEquals("landscape", Orient.next(false, 359, "garbage")) // мусор в прошлой стороне → обычная
    }

    /** KeyStepper: отпускание без нажатия, смена swap посреди, очень большие времена. */
    @Test fun keyStepperEdges() {
        val k = KeyStepper()
        assertEquals(-1, k.press(0, 0))                     // отпускание первым — не шаг
        assertEquals(GestureEngine.A_UP, k.press(10, -1))
        k.swap = true                                        // смена настройки при удержании
        assertEquals(-1, k.press(60, -1))
        assertEquals(-1, k.press(100, 0))
        assertEquals(GestureEngine.A_DOWN, k.press(200, -1)) // теперь «тише» — предыдущее
        val big = Long.MAX_VALUE / 2
        assertEquals(GestureEngine.A_DOWN, k.press(big, -1))  // нет переполнения при больших t
        assertEquals(-1, k.press(big + 50, -1))
    }
}
