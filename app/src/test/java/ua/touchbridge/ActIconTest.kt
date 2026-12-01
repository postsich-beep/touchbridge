package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.core.Gest
import ua.touchbridge.core.L
import ua.touchbridge.ui.IconSet
import ua.touchbridge.ui.Seg
import ua.touchbridge.ui.SvgPath

/** Действия (плитки, жесты, голос) и значки: то, что хранится в настройках и рисуется на кнопках. */
class ActIconTest {
    private fun <T> inLang(lang: String, f: () -> T): T {
        val was = L.lang
        L.apply(lang)
        try { return f() } finally { L.apply(was) }
    }

    /**
     * id хранятся в настройках (плитки, жесты) и идут по протоколу — переименовать нельзя.
     * Особенно "tiktok": для Play хочется убрать слово TikTok, но менять можно только подпись/имя константы.
     */
    @Test fun actIdsAreUniqueAndFrozen() {
        val ids = Act.values().map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("[a-z][a-z0-9_]*")) })
        val frozen = listOf("voice", "mode1", "mode2", "tiktok", "speed", "back", "forward", "home", "recents", "screen", "mute",
            "vol_down", "vol_up", "keyboard", "apps", "notifications", "quick", "play", "next_track", "prev_track", "swipe_up",
            "swipe_down", "tap_center", "like", "click", "long_press", "cursor_center", "screenshot", "assistant", "power_menu",
            "swipe_left", "swipe_right", "preview", "night", "rotate", "dim", "none")
        val missing = frozen - ids.toSet()
        assertTrue("пропали/переименованы id (старые настройки потеряют плитки): $missing", missing.isEmpty())
        for (a in Act.values()) assertEquals(a, Act.of(a.id))
        assertNull(Act.of(null)); assertNull(Act.of("")); assertNull(Act.of("TikTok"))
        val gids = Gest.values().map { it.id }
        assertEquals(gids.size, gids.toSet().size)
        assertEquals(listOf("two_tap", "two_right", "two_left", "three_tap", "three_up", "three_down", "three_left", "three_right"), gids)
    }

    /** Подпись есть на всех трёх языках; подсказка — либо на всех, либо ни на одном. */
    @Test fun everyActHasTitleAndConsistentHintInAllLanguages() {
        val langs = listOf("ru", "uk", "en")
        val noHint = ArrayList<Act>()
        for (a in Act.values()) {
            val titles = langs.map { inLang(it) { a.title } }
            assertTrue("$a: пустая подпись $titles", titles.all { it.isNotBlank() })
            val hints = langs.map { inLang(it) { a.hint } }
            assertTrue("$a: подсказка есть не на всех языках $hints", hints.all { it.isBlank() } || hints.all { it.isNotBlank() })
            if (hints.all { it.isBlank() } && a != Act.NONE) noHint.add(a)
            // подпись плитки: до 16 символов (иначе обрежется на узкой плитке) — для ru/uk/en
            if (a in Act.tileChoices) titles.forEach { t -> assertTrue("$a: длинная подпись «$t»", t.length <= 16) }
        }
        for (g in Gest.values()) assertTrue(langs.map { inLang(it) { g.title } }.all { it.isNotBlank() })
        // язык правда переключается (иначе проверка выше ничего не стоит)
        assertEquals(listOf("Назад", "Назад", "Back"), langs.map { inLang(it) { Act.BACK.title } })
        println("    INFO без подсказки (${noHint.size}): ${noHint.joinToString { it.id }}")
    }

    @Test fun defaultsAreAllowedChoices() {
        assertTrue(Act.tileChoices.containsAll(Act.defaultTiles))
        assertTrue(Act.tileChoices.containsAll(Act.defaultBottomTiles))
        assertTrue((Act.defaultTiles intersect Act.defaultBottomTiles.toSet()).isEmpty())
        for (g in Gest.values()) assertTrue("$g → ${g.default}", g.default in Act.gestureChoices)
        assertTrue(Act.NONE in Act.gestureChoices) // «нет действия» для жеста должно быть доступно
    }

    /** IconSet.spec() молча подставляет «none» вместо отсутствующего значка — проверяем, что подставлять не приходится. */
    @Test fun everyActIconExists() {
        val missing = Act.values().filter { it.icon !in IconSet.all }.map { "${it.id}→${it.icon}" }
        assertTrue("нет значков: $missing", missing.isEmpty())
    }

    /** Имена значков, записанные строкой в коде экранов (Ui.row, Ui.icon, barIcon, roleCard, icon = …), есть в IconSet. */
    @Test fun iconNamesUsedInSourcesExist() {
        val pats = listOf(
            Regex("""Ui\.(?:row|icon)\(\w+,\s*"(\w+)""""),
            Regex("""Ui\.(?:row|icon)\(\w+,\s*if \([^)]*\) "(\w+)" else "(\w+)""""),
            Regex("""(?:barIcon|roleCard|icon|key)\("(\w+)""""),
            Regex("""\bicon = "(\w+)""""),
            Regex("""IconDrawable\(\w+,\s*"(\w+)""""),
        )
        val used = HashMap<String, String>()
        for (f in SrcTree.kotlinFiles().filter { it.path.contains("/ui/") || it.path.contains("/screen/") || it.path.contains("/pad/") }) {
            f.readLines().forEachIndexed { n, line ->
                for (p in pats) for (m in p.findAll(line)) for (g in m.groupValues.drop(1)) if (g.isNotEmpty()) used.putIfAbsent(g, "${SrcTree.rel(f)}:${n + 1}")
            }
        }
        // key("…") в HidActivity — значки; в других местах key() — не значок, отфильтровываем по словарю
        val notIcons = used.filterKeys { it !in IconSet.all }
        assertTrue("найдено слишком мало имён значков: ${used.keys}", used.size >= 25)
        assertTrue("нет значков: $notIcons", notIcons.isEmpty())
    }

    /** Значок — на сетке 24×24: точки вне [-0.5; 24.5] — опечатка в пути (значок «уедет» за кнопку). */
    @Test fun allIconsStayOnTheGrid() {
        val bad = ArrayList<String>()
        for ((name, spec) in IconSet.all) for (layer in spec.split('|')) {
            assertTrue("$name: слой «${layer.take(2)}»", layer.length > 2 && layer[1] == ':' && layer[0] in "sfk")
            val d = layer.substring(2)
            val cmds = d.filter { it.isLetter() && it != 'e' && it != 'E' }.toSet()
            assertTrue("$name: неподдерживаемые команды ${cmds - "MmLlHhVvCcQqAaZz".toSet()}", "MmLlHhVvCcQqAaZz".toSet().containsAll(cmds))
            for (s in SvgPath.parse(d)) {
                val pts = when (s) {
                    is Seg.Move -> listOf(s.x to s.y); is Seg.Line -> listOf(s.x to s.y)
                    is Seg.Cubic -> listOf(s.x to s.y); is Seg.Quad -> listOf(s.x to s.y); else -> emptyList()
                }
                for ((x, y) in pts) if (x !in -0.5f..24.5f || y !in -0.5f..24.5f || x.isNaN() || y.isNaN()) bad.add("$name ($x,$y)")
            }
        }
        assertTrue(bad.take(10).toString(), bad.isEmpty())
    }

    /** Разбор SVG: сокращённые записи, которые встречаются при перерисовке значков из чужих редакторов. */
    @Test fun svgShorthands() {
        fun pts(d: String) = SvgPath.parse(d).map { s ->
            when (s) { is Seg.Move -> "M${s.x},${s.y}"; is Seg.Line -> "L${s.x},${s.y}"; is Seg.Cubic -> "C${s.x},${s.y}"; is Seg.Quad -> "Q${s.x},${s.y}"; else -> "Z" }
        }
        // неявное повторение команды и «M → дальше линии»
        assertEquals(listOf("M1.0,1.0", "L2.0,2.0", "L3.0,3.0"), pts("M1,1 2,2 3,3"))
        // слитные числа: «.5.5», «10-5», экспонента
        assertEquals(listOf("M0.5,0.5", "L10.0,-5.0", "L0.001,2.0"), pts("M.5.5L10-5L1e-3,2"))
        // относительные команды и возврат к началу контура после z
        assertEquals(listOf("M10.0,10.0", "L12.0,10.0", "L12.0,13.0", "Z", "M11.0,11.0"), pts("m10,10 h2 v3 z m1,1"))
        // дуга нулевого радиуса — прямая, дуга в ту же точку — ничего
        assertEquals(listOf("M0.0,0.0", "L5.0,5.0"), pts("M0,0 A0,0 0 0 1 5,5"))
        assertEquals(listOf("M3.0,3.0"), pts("M3,3 A2,2 0 0 1 3,3"))
        // окружность из двух полудуг заканчивается там, где началась
        val circle = SvgPath.parse("M2,12 a10,10 0 1 0 20,0 a10,10 0 1 0 -20,0 Z")
        val last = circle.filterIsInstance<Seg.Cubic>().last()
        assertEquals(2f, last.x, 1e-4f); assertEquals(12f, last.y, 1e-4f)
    }
}
