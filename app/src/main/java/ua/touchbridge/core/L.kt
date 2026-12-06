package ua.touchbridge.core

import java.util.Locale

/**
 * Язык интерфейса. Русский, украинский и английский пишутся прямо в коде тройками (вызов tr с тремя строками) —
 * так перевод всегда рядом с местом использования. Остальные языки (1.2) — каталоги assets/i18n/<код>.txt:
 * строка «английский_текст TAB перевод» (\n, \t, \\ экранированы). Нет перевода — показывается английский.
 * Вставки — trf("… {0} …", значение): в каталоге хранится шаблон, а не готовая строка. Инструмент:
 * tools/i18n.py (извлечь строки, найти недостающие, добавить переводы).
 */
object L {
    /** Языки интерфейса: код → самоназвание. Порядок — как в настройках. */
    val LANGS: LinkedHashMap<String, String> = linkedMapOf(
        "en" to "English",
        "es" to "Español",
        "pt" to "Português (Brasil)",
        "de" to "Deutsch",
        "fr" to "Français",
        "it" to "Italiano",
        "pl" to "Polski",
        "uk" to "Українська",
        "ru" to "Русский",
        "tr" to "Türkçe",
        "id" to "Bahasa Indonesia",
        "vi" to "Tiếng Việt",
        "hi" to "हिन्दी",
        "ja" to "日本語",
        "ko" to "한국어",
        "zh" to "简体中文",
        "zh-TW" to "繁體中文",
        "th" to "ไทย",
    )

    /** Эти три — прямо в коде, без каталога. */
    private val BUILT_IN = setOf("ru", "uk", "en")

    @Volatile
    var lang: String = "ru"
        private set

    @Volatile
    private var table: Map<String, String> = emptyMap()

    /** Откуда брать каталог языка (App задаёт чтение из assets). */
    @Volatile
    private var loader: ((String) -> String?)? = null

    fun init(load: (String) -> String?) { loader = load }

    fun apply(setting: String) {
        lang = if (setting in LANGS) setting else detect()
        table = if (lang in BUILT_IN) emptyMap() else parse(try { loader?.invoke(lang) } catch (_: Exception) { null })
    }

    fun detect(): String = detect(Locale.getDefault())

    fun detect(loc: Locale): String = when (val l = loc.language) {
        "ru", "be", "kk" -> "ru"
        "uk" -> "uk"
        // старый код индонезийского в Java — "in"
        "in", "id" -> "id"
        // традиционные иероглифы — Тайвань, Гонконг, Макао (там Play есть и платят хорошо)
        "zh" -> if (loc.country in setOf("TW", "HK", "MO") || loc.script == "Hant") "zh-TW" else "zh"
        else -> if (l in LANGS) l else "en"
    }

    /** Перевод английской строки для текущего языка из каталога (нет — сама строка). */
    fun lookup(en: String): String = table[en] ?: en

    /** Каталог: «английский TAB перевод», # — комментарий. */
    fun parse(text: String?): Map<String, String> {
        if (text.isNullOrEmpty()) return emptyMap()
        val m = HashMap<String, String>(512)
        for (line in text.lineSequence()) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            m[unesc(line.substring(0, tab))] = unesc(line.substring(tab + 1))
        }
        return m
    }

    fun unesc(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> b.append('\n')
                    't' -> b.append('\t')
                    else -> b.append(n)
                }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    /** Подставить значения вместо {0}, {1}… */
    fun fill(t: String, a: Array<out Any?>): String {
        if (a.isEmpty() || t.indexOf('{') < 0) return t
        var r = t
        for (i in a.indices) r = r.replace("{$i}", a[i].toString())
        return r
    }

    /** Локаль языка интерфейса — для чисел и регистра. */
    val locale: Locale get() = when (lang) {
        "pt" -> Locale("pt", "BR"); "zh" -> Locale.SIMPLIFIED_CHINESE; "zh-TW" -> Locale.TRADITIONAL_CHINESE; else -> Locale(lang)
    }

    /** ЗАГЛАВНЫЕ по правилам языка (турецкое «bilgi» → «BİLGİ»). */
    fun upper(s: String): String = s.uppercase(locale)

    /**
     * Обычный регистр: первая буква заглавная, остальные строчные по правилам языка («МЫШЬ» → «Мышь»,
     * «İKİ BÖLGE» → «İki bölge»). Система стиля 1.5 — без КАПСА; у слов без регистра ничего не меняется.
     */
    fun sentence(s: String): String {
        if (s.isEmpty()) return s
        val low = s.lowercase(locale)
        return low.substring(0, 1).uppercase(locale) + low.substring(1)
    }

    /** Для поиска: без регистра и акцентов («İş» находится по «is», «Café» — по «cafe»). */
    fun fold(s: String): String {
        val low = s.lowercase(Locale.ROOT).replace("i\u0307", "i").replace('ı', 'i')
        val nfd = java.text.Normalizer.normalize(low, java.text.Normalizer.Form.NFD)
        return java.text.Normalizer.normalize(nfd.replace(Regex("[\u0300-\u036f]"), ""), java.text.Normalizer.Form.NFC)
    }

    /** Тег языка для распознавания речи по умолчанию. */
    fun speechTag(): String = when (lang) {
        "uk" -> "uk-UA"
        "ru" -> "ru-RU"
        "es" -> "es-ES"
        "pt" -> "pt-BR"
        "de" -> "de-DE"
        "fr" -> "fr-FR"
        "it" -> "it-IT"
        "pl" -> "pl-PL"
        "tr" -> "tr-TR"
        "id" -> "id-ID"
        "vi" -> "vi-VN"
        "hi" -> "hi-IN"
        "ja" -> "ja-JP"
        "ko" -> "ko-KR"
        "zh" -> "zh-CN"
        "zh-TW" -> "zh-TW"
        "th" -> "th-TH"
        else -> "en-US"
    }
}

fun tr(ru: String, uk: String, en: String): String = when (L.lang) {
    "ru" -> ru
    "uk" -> uk
    "en" -> en
    else -> L.lookup(en)
}

/** Строка со вставками: во всех трёх текстах {0}, {1}… на месте значений. */
fun trf(ru: String, uk: String, en: String, vararg a: Any?): String = L.fill(tr(ru, uk, en), a)
