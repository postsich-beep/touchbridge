package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.EventLog
import ua.touchbridge.ui.PictoSet
import ua.touchbridge.ui.SvgPath

/** Журнал событий 1.6: файл переживает перезапуск, выгрузка — правильный JSON, личного в нём нет. */
class EventLogTest {
    @Test fun lineRoundTripKeepsTabsNewlinesAndBackslashes() {
        val e = EventLog.E(1_765_000_000_123L, "hid", "error\tline\nnext \\ end", listOf("what" to "adv 3", "path" to "C:\\x\ty"))
        val back = EventLog.fromLine(EventLog.toLine(e))
        assertNotNull(back)
        back!!
        assertEquals(e.t, back.t)
        assertEquals(e.cat, back.cat)
        assertEquals(e.msg, back.msg)
        assertEquals(e.data, back.data)
        // одна строка файла — одно событие
        assertFalse(EventLog.toLine(e).contains('\n'))
    }

    @Test fun brokenLinesAreSkipped() {
        assertEquals(null, EventLog.fromLine(""))
        assertEquals(null, EventLog.fromLine("abc\thid\tx"))
    }

    @Test fun ringKeepsLastEvents() {
        val log = EventLog(max = 5)
        for (i in 1..12) log.add(EventLog.E(i.toLong(), "c", "m$i"))
        assertEquals(listOf("m8", "m9", "m10", "m11", "m12"), log.all().map { it.msg })
        // старые события из файла встают перед новыми и не вытесняют их
        val log2 = EventLog(max = 4)
        log2.add(EventLog.E(10, "c", "new1"))
        log2.add(EventLog.E(11, "c", "new2"))
        log2.addOld((1..5).map { EventLog.E(it.toLong(), "c", "old$it") })
        assertEquals(listOf("old4", "old5", "new1", "new2"), log2.all().map { it.msg })
    }

    @Test fun macShowsOnlyLastTwoPairs() {
        assertEquals("…:E5:F6", EventLog.mac("a1:b2:c3:d4:e5:f6"))
        assertEquals("", EventLog.mac(null))
        assertEquals("…", EventLog.mac("garbage"))
    }

    @Test fun clipLimitsLongValues() {
        val v = EventLog.clip("x".repeat(EventLog.VALUE_MAX + 50))
        assertEquals(EventLog.VALUE_MAX + 1, v.length)
        assertEquals("abc", EventLog.clip("  abc \n"))
    }

    @Test fun exportIsValidJson() {
        val log = EventLog()
        log.add(EventLog.E(1, "app", "start", listOf("version" to "1.6", "device" to "Pixel \"8\"")))
        log.add(EventLog.E(2, "crash", "java.lang.IllegalStateException", listOf("text" to "line1\nline2\t\u0001")))
        val head = EventLog.Obj().put("format", "too-touch-log/1").put("code", 160L).put("ok", true)
            .put("none", null).put("nested", EventLog.Obj().put("sdk", 34).put("android", "14"))
        val json = log.export(head) { "T$it" }
        Json(json).parseAll()
        assertTrue(json.contains("\"events\": ["))
        assertTrue(json.contains("\"time\":\"T1\""))
        assertTrue(json.contains("Pixel \\\"8\\\""))
        // пустой журнал и пустая шапка — тоже правильный JSON
        Json(EventLog().export(EventLog.Obj()) { "" }).parseAll()
    }

    @Test fun pictogramsParse() {
        assertTrue(PictoSet.all.size >= 10)
        for ((name, layers) in PictoSet.all) {
            assertTrue(name, layers.isNotEmpty())
            for (l in layers) {
                assertTrue("$name: ${l.kind}", l.kind == 'f' || l.kind == 's')
                assertTrue("$name: ${l.color}", l.color in "wbogk")
                assertTrue("$name: ${l.d}", SvgPath.parse(l.d).isNotEmpty())
                if (l.kind == 's') assertTrue(name, l.width > 0f)
            }
        }
        for (n in listOf("nearby", "bt", "notify", "mic", "computer", "remote", "screen_role", "pair", "done"))
            assertTrue(n, PictoSet.all.containsKey(n))
    }

    /** Маленький строгий разбор JSON — только чтобы проверить, что выгрузка правильная. */
    private class Json(val s: String) {
        var i = 0
        fun parseAll() { ws(); value(); ws(); assertEquals("trailing data at $i", s.length, i) }
        fun ws() { while (i < s.length && s[i] in " \n\r\t") i++ }
        fun value() {
            ws()
            when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true")
                'f' -> lit("false")
                'n' -> lit("null")
                else -> if (c == '-' || c.isDigit()) num() else throw AssertionError("bad value at $i: '$c'")
            }
        }
        fun lit(w: String) { assertTrue("expected $w at $i", s.startsWith(w, i)); i += w.length }
        fun num() { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "-+.eE")) i++; assertTrue(i > st) }
        fun str() {
            i++
            while (true) {
                val c = s[i]
                assertTrue("raw control char at $i", c >= ' ')
                if (c == '"') { i++; return }
                if (c == '\\') { i++; val e = s[i]; assertTrue("bad escape at $i", e in "\"\\/bfnrtu"); if (e == 'u') i += 4 }
                i++
            }
        }
        fun obj() {
            i++; ws()
            if (s[i] == '}') { i++; return }
            while (true) {
                ws(); str(); ws(); assertEquals(':', s[i]); i++; value(); ws()
                if (s[i] == ',') { i++; continue }
                assertEquals('}', s[i]); i++; return
            }
        }
        fun arr() {
            i++; ws()
            if (s[i] == ']') { i++; return }
            while (true) {
                value(); ws()
                if (s[i] == ',') { i++; continue }
                assertEquals(']', s[i]); i++; return
            }
        }
    }
}
