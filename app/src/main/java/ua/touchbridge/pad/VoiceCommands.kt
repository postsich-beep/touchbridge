package ua.touchbridge.pad

import ua.touchbridge.core.Act

/** Результат разбора голосовой команды. */
sealed class Cmd {
    class Do(val act: Act, val times: Int = 1) : Cmd()
    class Open(val app: String) : Cmd()
    class Type(val text: String) : Cmd()
}

/**
 * Голосовые команды на русском, украинском и английском:
 * «назад», «громче три раза», «следующее», «открой тикток», «напиши привет» и т. п.
 */
object VoiceCommands {
    private val phrases: List<Pair<String, Act>> = listOf(
        "назад" to Act.BACK, "вернись" to Act.BACK, "вернуться" to Act.BACK, "back" to Act.BACK, "go back" to Act.BACK,
        "влево" to Act.SWIPE_LEFT, "свайп влево" to Act.SWIPE_LEFT, "листай влево" to Act.SWIPE_LEFT,
        "ліворуч" to Act.SWIPE_LEFT, "swipe left" to Act.SWIPE_LEFT,
        "вправо" to Act.SWIPE_RIGHT, "свайп вправо" to Act.SWIPE_RIGHT, "листай вправо" to Act.SWIPE_RIGHT,
        "праворуч" to Act.SWIPE_RIGHT, "swipe right" to Act.SWIPE_RIGHT,
        "вперед" to Act.FORWARD, "уперед" to Act.FORWARD, "forward" to Act.FORWARD, "go forward" to Act.FORWARD,
        "домой" to Act.HOME, "на главный экран" to Act.HOME, "главный экран" to Act.HOME, "додому" to Act.HOME,
        "на головну" to Act.HOME, "головний екран" to Act.HOME, "home" to Act.HOME, "go home" to Act.HOME,
        "недавние" to Act.RECENTS, "последние приложения" to Act.RECENTS, "недавні" to Act.RECENTS,
        "recent apps" to Act.RECENTS, "recents" to Act.RECENTS,
        "уведомления" to Act.NOTIFICATIONS, "шторка" to Act.NOTIFICATIONS, "сповіщення" to Act.NOTIFICATIONS,
        "notifications" to Act.NOTIFICATIONS,
        "быстрые настройки" to Act.QUICK, "швидкі налаштування" to Act.QUICK, "quick settings" to Act.QUICK,
        "громче" to Act.VOL_UP, "погромче" to Act.VOL_UP, "сделай громче" to Act.VOL_UP, "гучніше" to Act.VOL_UP,
        "louder" to Act.VOL_UP, "volume up" to Act.VOL_UP,
        "тише" to Act.VOL_DOWN, "потише" to Act.VOL_DOWN, "сделай тише" to Act.VOL_DOWN, "тихіше" to Act.VOL_DOWN,
        "quieter" to Act.VOL_DOWN, "volume down" to Act.VOL_DOWN,
        "без звука" to Act.MUTE, "выключи звук" to Act.MUTE, "отключи звук" to Act.MUTE, "включи звук" to Act.MUTE,
        "вимкни звук" to Act.MUTE, "увімкни звук" to Act.MUTE, "беззвучно" to Act.MUTE, "mute" to Act.MUTE, "unmute" to Act.MUTE,
        "пауза" to Act.PLAY, "стоп" to Act.PLAY, "продолжи" to Act.PLAY, "плей" to Act.PLAY, "play" to Act.PLAY,
        "pause" to Act.PLAY, "resume" to Act.PLAY, "продовжи" to Act.PLAY,
        "следующее" to Act.SWIPE_UP, "следующий" to Act.SWIPE_UP, "дальше" to Act.SWIPE_UP, "листай" to Act.SWIPE_UP,
        "следующее видео" to Act.SWIPE_UP, "наступне" to Act.SWIPE_UP, "далі" to Act.SWIPE_UP, "next" to Act.SWIPE_UP,
        "next video" to Act.SWIPE_UP, "наступне відео" to Act.SWIPE_UP, "skip" to Act.SWIPE_UP,
        "предыдущее" to Act.SWIPE_DOWN, "предыдущий" to Act.SWIPE_DOWN, "предыдущее видео" to Act.SWIPE_DOWN,
        "попереднє" to Act.SWIPE_DOWN, "previous" to Act.SWIPE_DOWN, "previous video" to Act.SWIPE_DOWN,
        "попереднє відео" to Act.SWIPE_DOWN, "go back one" to Act.SWIPE_DOWN,
        "лайк" to Act.LIKE, "поставь лайк" to Act.LIKE, "нравится" to Act.LIKE, "вподобати" to Act.LIKE, "like" to Act.LIKE,
        "ускорь" to Act.SPEED, "ускорение" to Act.SPEED, "скорость" to Act.SPEED, "быстрее" to Act.SPEED,
        "прискор" to Act.SPEED, "швидкість" to Act.SPEED, "швидше" to Act.SPEED, "speed" to Act.SPEED, "faster" to Act.SPEED,
        "скриншот" to Act.SCREENSHOT, "снимок экрана" to Act.SCREENSHOT, "знімок екрана" to Act.SCREENSHOT,
        "screenshot" to Act.SCREENSHOT,
        "выключи экран" to Act.SCREEN, "погаси экран" to Act.SCREEN, "включи экран" to Act.SCREEN,
        "вимкни екран" to Act.SCREEN, "увімкни екран" to Act.SCREEN, "screen off" to Act.SCREEN, "screen on" to Act.SCREEN,
        "нажми" to Act.CLICK, "клик" to Act.CLICK, "натисни" to Act.CLICK, "click" to Act.CLICK, "tap" to Act.CLICK,
        "ассистент" to Act.ASSISTANT, "асистент" to Act.ASSISTANT, "assistant" to Act.ASSISTANT,
        "курсор в центр" to Act.CURSOR_CENTER, "курсор у центр" to Act.CURSOR_CENTER, "center cursor" to Act.CURSOR_CENTER,
    ).sortedByDescending { it.first.length }

    private val openWords = listOf("открой", "открыть", "запусти", "запустить", "відкрий", "відкрити", "open", "launch", "start")
    private val typeWords = listOf("напиши", "напечатай", "введи", "набери", "напиши текст", "введи текст", "type", "write")

    private val numbers = mapOf(
        "два" to 2, "две" to 2, "дважды" to 2, "три" to 3, "трижды" to 3, "четыре" to 4, "пять" to 5,
        "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10,
        "дві" to 2, "двічі" to 2, "тричі" to 3, "чотири" to 4, "п'ять" to 5, "шість" to 6, "сім" to 7, "вісім" to 8, "дев'ять" to 9, "десять" to 10,
        "two" to 2, "twice" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10,
    )

    fun normalize(s: String): String = s.lowercase(java.util.Locale.ROOT).replace("i\u0307", "i")
        .replace('ё', 'е')
        .replace(Regex("[.,!?;:«»\"“”]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun parse(raw: String): Cmd? {
        val n = normalize(raw)
        if (n.isEmpty()) return null
        for (w in typeWords.sortedByDescending { it.length }) {
            if (n.startsWith("$w ")) {
                val text = afterWords(raw, w.split(' ').size)
                if (text.isNotBlank()) return Cmd.Type(text)
            }
        }
        for (w in openWords) {
            if (n.startsWith("$w ")) {
                val app = n.substring(w.length + 1).removePrefix("приложение ").removePrefix("застосунок ").trim()
                if (app.isNotEmpty()) return Cmd.Open(app)
            }
        }
        for ((p, a) in phrases) {
            if (n == p) return Cmd.Do(a)
            if (n.startsWith("$p ")) {
                val rest = (" " + n.substring(p.length + 1)).replace(" раза", "").replace(" рази", "").replace(" разів", "")
                    .replace(" раз", "").replace(" times", "").trim()
                val times = rest.toIntOrNull() ?: numbers[rest]
                if (times != null) return Cmd.Do(a, times.coerceIn(1, 10))
                // «громче громче громче»
                val words = n.split(' ')
                if (words.all { it == p }) return Cmd.Do(a, words.size.coerceIn(1, 10))
            }
        }
        // повтор одного слова: «тише тише»
        val words = n.split(' ')
        if (words.size in 2..10 && words.toSet().size == 1) {
            phrases.firstOrNull { it.first == words[0] }?.let { return Cmd.Do(it.second, words.size) }
        }
        return null
    }

    /** Текст исходной фразы после первых n слов (с сохранением регистра и знаков). */
    private fun afterWords(raw: String, n: Int): String {
        var rest = raw.trim()
        repeat(n) {
            val i = rest.indexOf(' ')
            rest = if (i < 0) "" else rest.substring(i + 1).trimStart()
        }
        return rest.trimStart(':', ' ')
    }
}
