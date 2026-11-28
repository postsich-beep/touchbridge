package ua.touchbridge.core

import java.util.Locale

/**
 * Язык интерфейса. Строки пишутся прямо в коде тройками: tr("рус", "укр", "eng").
 * Так перевод всегда рядом с местом использования и не расходится с ним.
 */
object L {
    @Volatile
    var lang: String = "ru"
        private set

    fun apply(setting: String) {
        lang = if (setting == "ru" || setting == "uk" || setting == "en") setting else detect()
    }

    fun detect(): String = when (Locale.getDefault().language) {
        "ru", "be", "kk" -> "ru"
        "uk" -> "uk"
        else -> "en"
    }

    /** Тег языка для распознавания речи по умолчанию. */
    fun speechTag(): String = when (lang) {
        "uk" -> "uk-UA"
        "en" -> "en-US"
        else -> "ru-RU"
    }
}

fun tr(ru: String, uk: String, en: String): String = when (L.lang) {
    "uk" -> uk
    "en" -> en
    else -> ru
}
