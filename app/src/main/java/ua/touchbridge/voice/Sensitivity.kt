package ua.touchbridge.voice

/**
 * Чувствительность микрофона вкладки ④ (1.9, жалоба 08.12: «с гарнитурой Type-C плохо работает»): микрофон
 * гарнитуры часто тише и «суше» встроенного, слово не начиналось или не узнавалось. Чем выше чувствительность,
 * тем тише может быть слово (порог начала ближе к шуму, ниже абсолютный порог) и тем шире допуск сравнения
 * с образцами (ценой редких лишних срабатываний на похожие слова).
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Sensitivity {
    const val LOW = 0
    const val NORMAL = 1
    const val HIGH = 2
    const val MAX = 3
    /** По умолчанию — высокая (раньше было «обычная»). */
    const val DEFAULT = HIGH

    fun clamp(level: Int) = level.coerceIn(LOW, MAX)

    /** Выделение слова для уровня: насколько громче шума и тише какого уровня — ещё слово. */
    fun vad(level: Int): Vad = when (clamp(level)) {
        LOW -> Vad(onDb = 12f, offDb = 7f, minDb = -50f)
        NORMAL -> Vad()
        HIGH -> Vad(onDb = 8f, offDb = 5f, minDb = -63f)
        else -> Vad(onDb = 6f, offDb = 4f, startFrames = 2, minDb = -72f, voicedFrames = 3)
    }

    /** Множитель порога сравнения с образцами. */
    fun theta(level: Int): Float = when (clamp(level)) {
        LOW -> 0.9f
        NORMAL -> 1f
        HIGH -> 1.1f
        else -> 1.2f
    }
}
