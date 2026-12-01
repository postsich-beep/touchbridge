package ua.touchbridge.pad

/**
 * Перевод символов в коды клавиш USB HID. Компьютер сам решает, какую букву печатать по коду клавиши,
 * поэтому для кириллицы выбираем раскладку, включённую на компьютере: ЙЦУКЕН (ru) или украинскую (uk).
 */
object HidKeymap {
    const val SHIFT = 0x02
    const val ENTER = 0x28
    const val BACKSPACE = 0x2A
    const val TAB = 0x2B
    const val SPACE = 0x2C
    const val ESC = 0x29

    class Key(val mod: Int, val code: Int)

    private val us = HashMap<Char, Key>().apply {
        for (i in 0 until 26) {
            put('a' + i, Key(0, 0x04 + i))
            put('A' + i, Key(SHIFT, 0x04 + i))
        }
        for (i in 1..9) put('0' + i, Key(0, 0x1E + i - 1))
        put('0', Key(0, 0x27))
        put(' ', Key(0, SPACE)); put('\n', Key(0, ENTER)); put('\t', Key(0, TAB))
        put('-', Key(0, 0x2D)); put('=', Key(0, 0x2E)); put('[', Key(0, 0x2F)); put(']', Key(0, 0x30))
        put('\\', Key(0, 0x31)); put(';', Key(0, 0x33)); put('\'', Key(0, 0x34)); put('`', Key(0, 0x35))
        put(',', Key(0, 0x36)); put('.', Key(0, 0x37)); put('/', Key(0, 0x38))
        val shifted = "!@#$%^&*()"
        for (i in shifted.indices) put(shifted[i], Key(SHIFT, if (i < 9) 0x1E + i else 0x27))
        put('_', Key(SHIFT, 0x2D)); put('+', Key(SHIFT, 0x2E)); put('{', Key(SHIFT, 0x2F)); put('}', Key(SHIFT, 0x30))
        put('|', Key(SHIFT, 0x31)); put(':', Key(SHIFT, 0x33)); put('"', Key(SHIFT, 0x34)); put('~', Key(SHIFT, 0x35))
        put('<', Key(SHIFT, 0x36)); put('>', Key(SHIFT, 0x37)); put('?', Key(SHIFT, 0x38))
    }

    // буквы ЙЦУКЕН на местах латинских клавиш
    private const val RU_LETTERS = "йцукенгшщзхъфывапролджэячсмитьбюё"
    private const val US_KEYS = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`"

    private fun cyr(ukrainian: Boolean): HashMap<Char, Key> {
        val m = HashMap<Char, Key>()
        val letters = if (ukrainian) RU_LETTERS.replace('ы', 'і').replace('ъ', 'ї').replace('э', 'є').dropLast(1) else RU_LETTERS
        for (i in letters.indices) {
            val k = us[US_KEYS[i]] ?: continue
            m[letters[i]] = Key(0, k.code)
            m[letters[i].uppercaseChar()] = Key(SHIFT, k.code)
        }
        if (ukrainian) {
            m['ґ'] = Key(0, 0x31); m['Ґ'] = Key(SHIFT, 0x31)
            m['\''] = Key(0, 0x35); m['’'] = Key(0, 0x35); m['ʼ'] = Key(0, 0x35)
        }
        // знаки препинания в русской и украинской раскладках
        m['.'] = Key(0, 0x38); m[','] = Key(SHIFT, 0x38)
        m['!'] = Key(SHIFT, 0x1E); m['"'] = Key(SHIFT, 0x1F); m['№'] = Key(SHIFT, 0x20)
        m[';'] = Key(SHIFT, 0x21); m['%'] = Key(SHIFT, 0x22); m[':'] = Key(SHIFT, 0x23)
        m['?'] = Key(SHIFT, 0x24); m['*'] = Key(SHIFT, 0x25); m['('] = Key(SHIFT, 0x26); m[')'] = Key(SHIFT, 0x27)
        return m
    }

    private val ru = cyr(false).apply { put('/', Key(SHIFT, 0x31)) }
    private val uk = cyr(true)

    /** Правый Alt — AltGr в европейских раскладках (@ и € в немецкой, @ во французской). */
    const val ALTGR = 0x40

    /** Немецкая QWERTZ (1.2): Y и Z местами, умлауты, свои знаки на цифрах. */
    private val de = HashMap<Char, Key>().apply {
        for (i in 0 until 26) {
            val ch = 'a' + i
            val code = when (ch) { 'y' -> 0x1D; 'z' -> 0x1C; else -> 0x04 + i }
            put(ch, Key(0, code)); put(ch.uppercaseChar(), Key(SHIFT, code))
        }
        for (i in 1..9) put('0' + i, Key(0, 0x1E + i - 1))
        put('0', Key(0, 0x27))
        put(' ', Key(0, SPACE)); put('\n', Key(0, ENTER)); put('\t', Key(0, TAB))
        put('ü', Key(0, 0x2F)); put('Ü', Key(SHIFT, 0x2F)); put('ö', Key(0, 0x33)); put('Ö', Key(SHIFT, 0x33))
        put('ä', Key(0, 0x34)); put('Ä', Key(SHIFT, 0x34)); put('ß', Key(0, 0x2D)); put('?', Key(SHIFT, 0x2D))
        put('!', Key(SHIFT, 0x1E)); put('"', Key(SHIFT, 0x1F)); put('§', Key(SHIFT, 0x20)); put('$', Key(SHIFT, 0x21))
        put('%', Key(SHIFT, 0x22)); put('&', Key(SHIFT, 0x23)); put('/', Key(SHIFT, 0x24)); put('(', Key(SHIFT, 0x25))
        put(')', Key(SHIFT, 0x26)); put('=', Key(SHIFT, 0x27)); put('+', Key(0, 0x30)); put('*', Key(SHIFT, 0x30))
        put(',', Key(0, 0x36)); put(';', Key(SHIFT, 0x36)); put('.', Key(0, 0x37)); put(':', Key(SHIFT, 0x37))
        put('-', Key(0, 0x38)); put('_', Key(SHIFT, 0x38)); put('@', Key(ALTGR, 0x14)); put('€', Key(ALTGR, 0x08))
    }

    /** Французская AZERTY (1.2): A/Q и Z/W местами, M справа, цифры — с Shift. */
    private val fr = HashMap<Char, Key>().apply {
        for (i in 0 until 26) {
            val ch = 'a' + i
            val code = when (ch) { 'a' -> 0x14; 'q' -> 0x04; 'z' -> 0x1A; 'w' -> 0x1D; 'm' -> 0x33; else -> 0x04 + i }
            put(ch, Key(0, code)); put(ch.uppercaseChar(), Key(SHIFT, code))
        }
        for (i in 1..9) put('0' + i, Key(SHIFT, 0x1E + i - 1))
        put('0', Key(SHIFT, 0x27))
        put(' ', Key(0, SPACE)); put('\n', Key(0, ENTER)); put('\t', Key(0, TAB))
        put('&', Key(0, 0x1E)); put('é', Key(0, 0x1F)); put('"', Key(0, 0x20)); put('\'', Key(0, 0x21))
        put('(', Key(0, 0x22)); put('-', Key(0, 0x23)); put('è', Key(0, 0x24)); put('_', Key(0, 0x25))
        put('ç', Key(0, 0x26)); put('à', Key(0, 0x27)); put(')', Key(0, 0x2D)); put('=', Key(0, 0x2E)); put('+', Key(SHIFT, 0x2E))
        put(',', Key(0, 0x10)); put('?', Key(SHIFT, 0x10)); put(';', Key(0, 0x36)); put('.', Key(SHIFT, 0x36))
        put(':', Key(0, 0x37)); put('/', Key(SHIFT, 0x37)); put('!', Key(0, 0x38)); put('ù', Key(0, 0x34)); put('%', Key(SHIFT, 0x34))
        put('@', Key(ALTGR, 0x27)); put('€', Key(ALTGR, 0x08))
    }

    /** Раскладки компьютера, которые умеем: код → самоназвание. */
    val LAYOUTS = linkedMapOf("en" to "English (US)", "de" to "Deutsch (QWERTZ)", "fr" to "Français (AZERTY)", "ru" to "Русская", "uk" to "Українська")

    /** Эти знаки на кириллических раскладках стоят там же, где на английской. */
    private const val NEUTRAL = "0123456789 \n\t-=+_\\"

    /**
     * Клавиша для символа или null, если на этой раскладке его не набрать (тогда символ пропускаем, а не
     * печатаем чужой: раньше в русской «@» печаталась как «"», а латинская «a» — как «ф»).
     */
    fun key(c: Char, layout: String): Key? = when (layout) {
        "ru" -> ru[c] ?: if (c in NEUTRAL) us[c] else null
        "uk" -> uk[c] ?: if (c in NEUTRAL) us[c] else null
        "de" -> de[c]
        "fr" -> fr[c]
        else -> us[c]
    }
}
