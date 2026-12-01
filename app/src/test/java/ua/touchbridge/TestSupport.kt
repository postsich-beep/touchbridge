package ua.touchbridge

import java.io.File

/** Где лежат исходники: тесты запускаются из корня репозитория (kt_test_copy.sh делает cd $REPO). */
object SrcTree {
    val root: File by lazy {
        val cands = listOfNotNull(System.getenv("REPO"), System.getProperty("user.dir"), ".")
        for (c in cands) {
            var d: File? = File(c).absoluteFile
            while (d != null) {
                if (File(d, "app/src/main/java/ua/touchbridge").isDirectory) return@lazy d
                d = d.parentFile
            }
        }
        throw AssertionError("не нашёл app/src/main/java/ua/touchbridge (cwd=${System.getProperty("user.dir")})")
    }
    val main: File get() = File(root, "app/src/main/java/ua/touchbridge")
    val assets: File get() = File(root, "app/src/main/assets")
    fun kotlinFiles(): List<File> = main.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.sortedBy { it.path }.toList()
    fun rel(f: File): String = f.absolutePath.removePrefix(root.absolutePath + "/")
}

/**
 * Разбор вызовов tr("рус", "укр", "eng") прямо из исходников Kotlin (без компилятора).
 * Понимает "…" и """…""", экранирование, шаблоны $x и ${…} (с вложенными строками), склейку "a" + "b",
 * комментарии и висячую запятую. Шаблон заменяется на {0}, {1}… в порядке появления в английском тексте.
 */
object TrScan {
    /** Строковый литерал: текст с маркерами шаблонов \u0000k\u0000 и сами выражения шаблонов. */
    class Lit(val text: String, val templates: List<String>)

    /** Аргумент: склейка литералов (lit != null) или что-то вычисляемое (lit == null, raw — исходный текст). */
    class Arg(val lit: Lit?, val raw: String)

    class Call(val file: String, val line: Int, val fn: String, val args: List<Arg>) {
        val where get() = "$file:$line"
        val allLiteral get() = args.size == 3 && args.all { it.lit != null }
        fun lang(i: Int): Lit = args[i].lit!!
        /** Ключ каталога: английский текст, шаблоны → {0}, {1}… */
        val key: String get() = render(lang(2), lang(2).templates)
        fun render(l: Lit, order: List<String>): String {
            val sb = StringBuilder()
            var i = 0
            val t = l.text
            while (i < t.length) {
                if (t[i] == '\u0000') {
                    val j = t.indexOf('\u0000', i + 1)
                    val idx = t.substring(i + 1, j).toInt()
                    val expr = l.templates[idx]
                    val k = order.indexOf(expr)
                    sb.append(if (k >= 0) "{$k}" else "{?$expr}")
                    i = j + 1
                } else { sb.append(t[i]); i++ }
            }
            return sb.toString()
        }
    }

    private class P(val s: String) {
        var i = 0
        fun peek(off: Int = 0) = if (i + off < s.length) s[i + off] else '\u0000'
        fun starts(x: String) = s.startsWith(x, i)
        fun skipWsAndComments() {
            while (i < s.length) {
                when {
                    s[i].isWhitespace() -> i++
                    starts("//") -> { while (i < s.length && s[i] != '\n') i++ }
                    starts("/*") -> { val e = s.indexOf("*/", i + 2); i = if (e < 0) s.length else e + 2 }
                    else -> return
                }
            }
        }

        /** Строка начинается в позиции i (на кавычке). */
        fun string(): Lit {
            val raw = starts("\"\"\"")
            i += if (raw) 3 else 1
            val sb = StringBuilder()
            val tpl = ArrayList<String>()
            while (true) {
                if (i >= s.length) throw IllegalStateException("незакрытая строка")
                val c = s[i]
                if (raw && starts("\"\"\"")) {
                    // """ может быть продолжен кавычками: """a"""" — берём последние три
                    while (starts("\"\"\"\"")) { sb.append('"'); i++ }
                    i += 3; break
                }
                if (!raw && c == '"') { i++; break }
                if (!raw && c == '\\') {
                    val n = s[i + 1]
                    when (n) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b')
                        '"' -> sb.append('"'); '\'' -> sb.append('\''); '\\' -> sb.append('\\'); '$' -> sb.append('$')
                        'u' -> { sb.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                        else -> throw IllegalStateException("экранирование \\$n")
                    }
                    i += 2; continue
                }
                if (c == '$' && peek(1) == '{') {
                    i += 2
                    val start = i
                    var depth = 1
                    while (depth > 0) {
                        when {
                            s[i] == '"' -> string()
                            s[i] == '{' -> { depth++; i++ }
                            s[i] == '}' -> { depth--; i++ }
                            else -> i++
                        }
                    }
                    tpl.add(s.substring(start, i - 1).trim())
                    sb.append('\u0000').append(tpl.size - 1).append('\u0000')
                    continue
                }
                if (c == '$' && (peek(1).isLetter() || peek(1) == '_')) {
                    i++
                    val start = i
                    while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                    tpl.add(s.substring(start, i))
                    sb.append('\u0000').append(tpl.size - 1).append('\u0000')
                    continue
                }
                sb.append(c); i++
            }
            return Lit(sb.toString(), tpl)
        }

        /** Символьный литерал 'a', '\\'', '\\u0000' (i — на открывающей кавычке). */
        fun skipChar() {
            i++
            while (i < s.length && s[i] != '\'') { if (s[i] == '\\') i++; i++ }
            i++
        }

        /** Пропустить выражение до запятой или ')' верхнего уровня; вернуть его текст. */
        fun skipExpr(): String {
            val start = i
            var depth = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '"' -> { string(); continue }
                    c == '\'' -> { skipChar(); continue }
                    starts("//") || starts("/*") -> { skipWsAndComments(); continue }
                    c == '(' || c == '[' || c == '{' -> depth++
                    c == ')' || c == ']' || c == '}' -> { if (depth == 0) return s.substring(start, i).trim(); depth-- }
                    c == ',' && depth == 0 -> return s.substring(start, i).trim()
                }
                i++
            }
            return s.substring(start).trim()
        }

        /** Аргумент: "a" + "b" + … или вычисляемое выражение. */
        fun arg(): Arg {
            skipWsAndComments()
            val start = i
            if (peek() != '"') return Arg(null, skipExpr())
            val parts = ArrayList<Lit>()
            while (true) {
                skipWsAndComments()
                if (peek() != '"') { i = start; return Arg(null, skipExpr()) }
                parts.add(string())
                skipWsAndComments()
                if (peek() == '+') { i++; continue }
                if (peek() == ',' || peek() == ')') break
                i = start; return Arg(null, skipExpr())
            }
            val sb = StringBuilder(); val tpl = ArrayList<String>()
            for (p in parts) {
                // перенумеровать маркеры шаблонов склеенных частей
                var k = 0
                while (k < p.text.length) {
                    if (p.text[k] == '\u0000') {
                        val j = p.text.indexOf('\u0000', k + 1)
                        tpl.add(p.templates[p.text.substring(k + 1, j).toInt()])
                        sb.append('\u0000').append(tpl.size - 1).append('\u0000'); k = j + 1
                    } else { sb.append(p.text[k]); k++ }
                }
            }
            return Arg(Lit(sb.toString(), tpl), s.substring(start, i).trim())
        }
    }

    private val names = listOf("tr", "tr2")

    fun scan(file: String, src: String): List<Call> {
        val out = ArrayList<Call>()
        val p = P(src)
        while (p.i < src.length) {
            val c = src[p.i]
            when {
                c == '"' -> { p.string(); continue }
                p.starts("//") || p.starts("/*") -> { p.skipWsAndComments(); continue }
                c == '\'' -> { p.skipChar(); continue }
            }
            val fn = names.firstOrNull { n ->
                p.starts("$n(") && (p.i == 0 || !(src[p.i - 1].isLetterOrDigit() || src[p.i - 1] == '_' || src[p.i - 1] == '.')) &&
                    !src.substring(maxOf(0, p.i - 4), p.i).endsWith("fun ")
            }
            if (fn == null) { p.i++; continue }
            val line = src.substring(0, p.i).count { it == '\n' } + 1
            p.i += fn.length + 1
            val args = ArrayList<Arg>()
            while (true) {
                p.skipWsAndComments()
                if (p.peek() == ')') { p.i++; break }
                args.add(p.arg())
                p.skipWsAndComments()
                if (p.peek() == ',') p.i++
            }
            out.add(Call(file, line, fn, args))
        }
        return out
    }

    fun scanTree(): List<Call> = SrcTree.kotlinFiles().flatMap { scan(SrcTree.rel(it), it.readText()) }

    /** Плейсхолдеры {0}, {1}… в строке каталога. */
    fun placeholders(s: String): List<String> = Regex("\\{\\d+}").findAll(s).map { it.value }.sorted().toList()

    fun unescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); '\\' -> sb.append('\\')
                    else -> { sb.append(s[i]); sb.append(s[i + 1]) }
                }
                i += 2
            } else { sb.append(s[i]); i++ }
        }
        return sb.toString()
    }

    fun escape(s: String): String = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
}
