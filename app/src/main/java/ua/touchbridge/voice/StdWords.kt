package ua.touchbridge.voice

/**
 * Стандартные голосовые команды вкладки ④ «Голос» (1.9): вниз, вверх, влево, вправо, ввод, назад — на всех
 * 17 языках приложения, с частыми вариантами распознавания («в низ», «угору», «okay», «向下»). Слова любого
 * языка узнаются всегда: распознавание может услышать английское «down» и у немца. Своё слово (команда,
 * набранная хозяином) важнее стандартного.
 *
 * Где слова пишутся через пробел — команда должна быть отдельным словом («внизу» — не «вниз»);
 * в китайском, японском и тайском (без пробелов) — частью текста («下一个» — «вниз»).
 *
 * Чистая логика без Android — проверяется тестами.
 */
object StdWords {
    const val DOWN = "down"
    const val UP = "up"
    const val LEFT = "left"
    const val RIGHT = "right"
    const val OK = "ok"
    const val BACK = "back"
    val IDS = listOf(DOWN, UP, LEFT, RIGHT, OK, BACK)

    /** Слово по умолчанию для показа: язык → слова в порядке [IDS]. */
    private val shown: Map<String, List<String>> = mapOf(
        "ru" to listOf("вниз", "вверх", "влево", "вправо", "ввод", "назад"),
        "uk" to listOf("вниз", "вгору", "ліворуч", "праворуч", "ввід", "назад"),
        "en" to listOf("down", "up", "left", "right", "enter", "back"),
        "de" to listOf("runter", "hoch", "links", "rechts", "okay", "zurück"),
        "es" to listOf("abajo", "arriba", "izquierda", "derecha", "aceptar", "atrás"),
        "fr" to listOf("bas", "haut", "gauche", "droite", "entrée", "retour"),
        "it" to listOf("giù", "su", "sinistra", "destra", "invio", "indietro"),
        "pt" to listOf("baixo", "cima", "esquerda", "direita", "ok", "voltar"),
        "pl" to listOf("w dół", "w górę", "w lewo", "w prawo", "enter", "wstecz"),
        "tr" to listOf("aşağı", "yukarı", "sola", "sağa", "tamam", "geri"),
        "id" to listOf("bawah", "atas", "kiri", "kanan", "oke", "kembali"),
        "vi" to listOf("xuống", "lên", "trái", "phải", "ok", "quay lại"),
        "hi" to listOf("नीचे", "ऊपर", "बाएं", "दाएं", "ओके", "वापस"),
        "th" to listOf("ลง", "ขึ้น", "ซ้าย", "ขวา", "ตกลง", "กลับ"),
        "ja" to listOf("下", "上", "左", "右", "決定", "戻る"),
        "ko" to listOf("아래", "위", "왼쪽", "오른쪽", "확인", "뒤로"),
        "zh" to listOf("向下", "向上", "向左", "向右", "确定", "返回"),
        "zh-TW" to listOf("向下", "向上", "向左", "向右", "確定", "返回"),
    )

    /** Ещё варианты (кроме показываемых слов всех языков). */
    private val extra: Map<String, List<String>> = mapOf(
        DOWN to listOf("в низ", "низ", "униз", "у низ", "дальше", "далі", "следующее", "наступне", "next", "nach unten",
            "en bas", "para baixo", "dół", "turun", "下一个", "下一個", "往下", "下", "した", "ダウン", "다음", "아래로", "ถัดไป", "आगे"),
        UP to listOf("в верх", "верх", "наверх", "в гору", "угору", "предыдущее", "попереднє", "previous", "nach oben", "en haut",
            "para cima", "górę", "naik", "上一个", "上一個", "往上", "上", "うえ", "アップ", "이전", "위로", "ก่อนหน้า", "पीछे"),
        LEFT to listOf("в лево", "налево", "вліво", "наліво", "lewo", "à gauche", "kiri", "sol", "左边", "左邊", "ひだり", "왼쪽으로"),
        RIGHT to listOf("в право", "направо", "вправо", "prawo", "à droite", "kanan", "sağ", "右边", "右邊", "みぎ", "오른쪽으로"),
        OK to listOf("ок", "окей", "ok", "okay", "ввод", "ввід", "enter", "пауза", "pause", "eingabe", "intro", "entrar", "tamam",
            "enter", "好的", "好", "オーケー", "エンター", "엔터", "오케이", "โอเค", "एंटर"),
        BACK to listOf("обратно", "back", "zurueck", "atras", "voltar", "cofnij", "kembali", "もどる", "후퇴", "ย้อนกลับ", "पीछे जाओ"),
    )

    private val synonyms: Map<String, List<String>> = IDS.withIndex().associate { (i, id) ->
        id to (shown.values.map { it[i] } + (extra[id] ?: emptyList())).map { normalize(it) }.filter { it.isNotEmpty() }.distinct()
    }

    /** Слово команды для показа на языке приложения (нет языка — английское). */
    fun word(id: String, lang: String): String {
        val i = IDS.indexOf(id)
        if (i < 0) return ""
        return (shown[lang] ?: shown.getValue("en"))[i]
    }

    /** Слова и фразы для подсказки распознавателю (biasing). */
    val all: List<String> get() = synonyms.values.flatten().distinct()

    /** Строчные буквы, «ё» → «е», «ґ» → «г», всё кроме букв, цифр и знаков письма (тайский, деванагари) — пробел. */
    fun normalize(s: String): String {
        val b = StringBuilder(s.length)
        for (ch in s.lowercase()) {
            val c = when (ch) { 'ё' -> 'е'; 'ґ' -> 'г'; else -> ch }
            if (c == '’' || c == '\'' || c == 'ʼ') continue
            val t = Character.getType(c)
            val keep = c.isLetterOrDigit() || t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()
            b.append(if (keep) c else ' ')
        }
        return b.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** Письмо без пробелов между словами: китайский, японский, тайский (корейский пишется через пробел). */
    private fun unspaced(c: Char): Boolean {
        val b = Character.UnicodeBlock.of(c)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA || b == Character.UnicodeBlock.THAI ||
            b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
    }

    /**
     * Команды в распознанном тексте по порядку: id стандартной или своей команды на каждое найденное слово.
     * custom — свои команды (id → слово или фраза); они важнее стандартных. Сначала ищется самая длинная фраза.
     */
    fun find(text: String, custom: List<Pair<String, String>> = emptyList()): List<String> {
        val t = normalize(text)
        if (t.isEmpty()) return emptyList()
        val phrases = ArrayList<Pair<String, String>>()
        for ((id, w) in custom) normalize(w).takeIf { it.isNotEmpty() }?.let { phrases.add(it to id) }
        val customN = phrases.size
        for ((id, list) in synonyms) for (w in list) phrases.add(w to id)
        // длиннее — раньше; при равной длине свои — раньше стандартных
        val order = phrases.withIndex().sortedWith(compareBy({ -it.value.first.length }, { if (it.index < customN) 0 else 1 })).map { it.value }
        val out = ArrayList<String>()
        var i = 0
        while (i < t.length) {
            if (t[i] == ' ') { i++; continue }
            var hit: Pair<String, String>? = null
            for (p in order) {
                val w = p.first
                if (!t.startsWith(w, i)) continue
                val e = i + w.length
                // слово целиком — там, где слова разделены пробелами
                val startOk = i == 0 || t[i - 1] == ' ' || unspaced(t[i - 1]) || unspaced(w[0])
                val endOk = e == t.length || t[e] == ' ' || unspaced(t[e]) || unspaced(w[w.length - 1])
                if (startOk && endOk) { hit = p; break }
            }
            if (hit != null) { out.add(hit.second); i += hit.first.length }
            else {
                // к следующему слову (или следующему знаку письма без пробелов)
                if (unspaced(t[i])) i++ else { while (i < t.length && t[i] != ' ') i++ }
            }
        }
        return out
    }
}
