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

    private fun cyr(ukrainian: Boolean): Map<Char, Key> {
        val m = HashMap<Char, Key>()
        val letters = if (ukrainian) RU_LETTERS.replace('ы', 'і').replace('ъ', 'ї').replace('э', 'є') else RU_LETTERS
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

    private val ru = cyr(false)
    private val uk = cyr(true)

    /** Клавиша для символа или null, если такой нет. Цифры, пробел, Enter — как на английской раскладке. */
    fun key(c: Char, layout: String): Key? {
        val table = when (layout) { "ru" -> ru; "uk" -> uk; else -> null }
        return table?.get(c) ?: us[c]
    }
}
