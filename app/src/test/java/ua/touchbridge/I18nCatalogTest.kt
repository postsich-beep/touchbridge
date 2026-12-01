package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Полнота переводов (заготовка к 1.2). Каталог: app/src/main/assets/i18n/<lang>.txt, строка —
 * «английский_текст TAB перевод», \n, \t и \\ экранированы, # — комментарий. Шаблоны $x / ${…} в английском
 * тексте превращаются в {0}, {1}… по порядку появления. Каталогов пока нет — тогда проверка пропускается.
 */
class I18nCatalogTest {
    companion object {
        val calls: List<TrScan.Call> by lazy { TrScan.scanTree() }

        class Problem(val lang: String, val what: String)

        /** Проверить один каталог против списка вызовов. Пустой список — всё хорошо. */
        fun checkCatalog(lang: String, catalog: File, calls: List<TrScan.Call>): List<Problem> {
            val bad = ArrayList<Problem>()
            val map = LinkedHashMap<String, String>()
            catalog.readLines(Charsets.UTF_8).forEachIndexed { n, line ->
                if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
                val tab = line.indexOf('\t')
                if (tab < 0) { bad.add(Problem(lang, "${catalog.name}:${n + 1}: нет TAB")); return@forEachIndexed }
                val k = TrScan.unescape(line.substring(0, tab))
                val v = TrScan.unescape(line.substring(tab + 1))
                if (map.containsKey(k)) bad.add(Problem(lang, "${catalog.name}:${n + 1}: ключ повторяется: ${TrScan.escape(k)}"))
                map[k] = v
            }
            val need = calls.filter { it.allLiteral }.groupBy { it.key }
            for ((key, where) in need) {
                val v = map[key]
                when {
                    v == null -> bad.add(Problem(lang, "нет перевода (${where.first().where}): ${TrScan.escape(key)}"))
                    v.isBlank() && key.isNotBlank() -> bad.add(Problem(lang, "пустой перевод (${where.first().where}): ${TrScan.escape(key)}"))
                    TrScan.placeholders(v) != TrScan.placeholders(key) ->
                        bad.add(Problem(lang, "плейсхолдеры ${TrScan.placeholders(key)} ≠ ${TrScan.placeholders(v)} (${where.first().where}): ${TrScan.escape(key)}"))
                }
            }
            val stale = map.keys - need.keys
            if (stale.isNotEmpty()) println("    INFO i18n/$lang.txt: ${stale.size} лишних ключей (в коде уже нет), напр. ${TrScan.escape(stale.first())}")
            return bad
        }
    }

    /** Разборщик видит все tr(): если он сломается, проверка переводов молча станет пустой. */
    @Test fun extractorFindsAllTrCalls() {
        val grep = SrcTree.kotlinFiles().sumOf { f ->
            Regex("(?<![\\w.])tr2?\\(").findAll(f.readText()).count() - Regex("fun tr2?\\(").findAll(f.readText()).count()
        }
        assertTrue("найдено ${calls.size} вызовов, ожидалось > 350", calls.size > 350)
        // grep считает и «tr(» внутри строк/комментариев, поэтому разборщик может найти чуть меньше, но не больше
        assertTrue("разборщик ${calls.size}, grep $grep", calls.size <= grep && grep - calls.size <= 5)
        println("    INFO tr(): ${calls.size} вызовов в ${calls.map { it.file }.distinct().size} файлах (grep: $grep)")
        val notThree = calls.filter { it.args.size != 3 }
        assertTrue("tr() не с тремя аргументами: " + notThree.joinToString { it.where }, notThree.isEmpty())
    }

    /** В каталог попадёт только текст-литерал: tr(x, y, z) с переменными перевести по каталогу нельзя. */
    @Test fun everyTrArgumentIsALiteral() {
        // core/L.kt — сами определения tr()/trf(), там аргументы — параметры
        val dyn = calls.filter { !it.allLiteral && !it.where.contains("core/L.kt") }
        assertTrue("не литералы: " + dyn.joinToString { "${it.where} ${it.args.map { a -> a.raw.take(30) }}" }, dyn.isEmpty())
    }

    /** Подстановки ($n, ${…}) одинаковы во всех трёх языках — иначе перевод теряет или выдумывает число/имя. */
    @Test fun templatesMatchAcrossLanguages() {
        val bad = calls.filter { it.allLiteral }.filter { c ->
            val t = (0..2).map { c.lang(it).templates.sorted() }
            t[0] != t[2] || t[1] != t[2]
        }
        assertTrue(bad.joinToString("\n") { "${it.where}: ru=${it.lang(0).templates} uk=${it.lang(1).templates} en=${it.lang(2).templates}" }, bad.isEmpty())
    }

    @Test fun noEmptyTexts() {
        val bad = calls.filter { it.allLiteral && (0..2).any { i -> it.lang(i).text.isBlank() } }
        assertTrue(bad.joinToString { it.where }, bad.isEmpty())
    }

    /**
     * Ключ каталога — английский текст. Если один английский текст значит разное (разный русский),
     * перевести его по-разному будет нельзя. Сейчас — только отчёт (INFO), не ошибка.
     */
    @Test fun englishKeyCollisionsReport() {
        val groups = calls.filter { it.allLiteral }.groupBy { it.key }
            .filter { (_, cs) -> cs.map { it.lang(0).text }.distinct().size > 1 }
        for ((k, cs) in groups) println("    INFO один английский ключ, разный смысл: \"${TrScan.escape(k)}\" ← " +
            cs.distinctBy { it.lang(0).text }.joinToString { "${it.where} «${it.lang(0).text.take(30)}»" })
        println("    INFO уникальных английских строк: ${calls.filter { it.allLiteral }.map { it.key }.distinct().size}")
    }

    /** Главная проверка: для каждого существующего каталога — полнота и одинаковые плейсхолдеры. */
    @Test fun catalogsAreComplete() {
        val dir = File(SrcTree.assets, "i18n")
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) { println("    SKIP каталогов ${SrcTree.rel(dir)}/*.txt нет — проверка полноты пропущена"); return }
        val all = files.flatMap { checkCatalog(it.name.removeSuffix(".txt"), it, calls) }
        val byLang = all.groupBy { it.lang }
        assertTrue(byLang.entries.joinToString("\n") { (l, ps) -> "$l: ${ps.size} ошибок, напр.:\n  " + ps.take(8).joinToString("\n  ") { it.what } }, all.isEmpty())
    }

    /**
     * TB_I18N_TEMPLATE=путь — записать заготовку каталога для переводчика: все английские строки (с экранированием),
     * перевод пустой, над строкой — где она в коде. Без переменной тест ничего не делает.
     */
    @Test fun writeTemplateIfAsked() {
        val path = System.getenv("TB_I18N_TEMPLATE") ?: return
        val sb = StringBuilder("# TouchBridge i18n: english<TAB>translation; \\n \\t \\\\ экранированы; {0}, {1} — подстановки\n")
        for ((key, cs) in calls.filter { it.allLiteral }.groupBy { it.key }) {
            sb.append("# ").append(cs.joinToString(" ") { it.where }).append('\n')
            sb.append(TrScan.escape(key)).append('\t').append('\n')
        }
        File(path).apply { parentFile?.mkdirs() }.writeText(sb.toString())
        println("    INFO заготовка каталога записана: $path")
    }

    /** Сама проверка каталога работает: ловит пропуск, пустой перевод, чужие плейсхолдеры, повтор ключа. */
    @Test fun catalogCheckerSelfTest() {
        // D — знак доллара в исходнике проверяемого «файла» (в строке Kotlin его пришлось бы экранировать)
        val src = """
            fun a() = tr("Привет", "Привіт", "Hello")
            fun b(n: Int, name: String) = tr("Осталось Dn попыток у «D{name}»", "Лишилось Dn спроб у «D{name}»", "Attempts left: Dn for “D{name}”")
            fun c() = tr(
                "Строка 1\n" +
                    "строка 2",
                "Рядок 1\n" + "рядок 2", // комментарий
                "Line 1\n" +
                    "line 2",
            )
            val s = "tr(\"не вызов\")" + 'x' + '\'' + "${'$'}{tr("Да", "Так", "Yes")}"
        """.trimIndent().replace('D', '$')
        val cs = TrScan.scan("Self.kt", src).take(3)
        // четвёртый — tr() внутри шаблона ${…}: разборщик его пропускает (строка целиком — литерал), это допустимо
        assertEquals(3, cs.size)
        assertEquals("Hello", cs[0].key)
        assertEquals("Attempts left: {0} for “{1}”", cs[1].key)
        assertEquals(listOf("n", "name"), cs[1].lang(0).templates)
        assertEquals("Line 1\nline 2", cs[2].key)
        assertEquals("Рядок 1\nрядок 2", cs[2].lang(1).text)

        val tmp = File.createTempFile("tb-i18n", ".txt")
        try {
            tmp.writeText("# es\nHello\tHola\nLine 1\\nline 2\tLínea 1\\nlínea 2\n")
            val p1 = checkCatalog("es", tmp, cs)
            assertEquals(1, p1.size) // нет «Attempts left…»
            assertTrue(p1[0].what.startsWith("нет перевода (Self.kt:2)"))

            tmp.writeText("Hello\tHola\nAttempts left: {0} for “{1}”\tQuedan {0} intentos\nLine 1\\nline 2\t\nHello\tHola\n")
            val p2 = checkCatalog("es", tmp, cs).map { it.what }
            assertTrue(p2.toString(), p2.any { it.startsWith("плейсхолдеры [{0}, {1}] ≠ [{0}]") })
            assertTrue(p2.toString(), p2.any { it.startsWith("пустой перевод") })
            assertTrue(p2.toString(), p2.any { it.contains("ключ повторяется") })

            tmp.writeText("Hello\tHola\nAttempts left: {0} for “{1}”\tA «{1}» le quedan {0} intentos\nLine 1\\nline 2\tLínea 1\\nlínea 2\n")
            assertTrue(checkCatalog("es", tmp, cs).isEmpty())
        } finally { tmp.delete() }
    }
}
