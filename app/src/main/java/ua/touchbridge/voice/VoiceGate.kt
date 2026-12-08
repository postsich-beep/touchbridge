package ua.touchbridge.voice

/**
 * Фильтр перед командой своего голоса (1.9, 08.12 вечер, жалоба: «реагирует на любой звук»): похожесть на образец —
 * ещё не команда. Слово должно быть голосом (тон 70–400 Гц, энергия внизу — не щелчок кнопки гарнитуры, шипение,
 * писк, звонкий лязг) и не намного тише, чем хозяин говорил при записи (далёкий разговор, телевизор, звук ленты
 * с другого телефона). Низкий гул станка и глухой стук с тоном голосом считаются — их отсекает сравнение
 * с образцами (Matcher).
 *
 * Чистая логика без Android — проверяется тестами.
 */
object VoiceGate {
    enum class Why { OK, NOT_VOICE, QUIET }

    /** Голосовых (с тоном) кадров хотя бы столько и такая доля от громких. Подобрано по записям 08.12. */
    const val MIN_VOICED = 2
    const val MIN_FRAC = 0.1f

    fun voice(p: Pitch.Info): Boolean = Pitch.isVoice(p, MIN_VOICED, MIN_FRAC)

    /**
     * enrolledDb — громкость голоса хозяина при записи образцов команды (NaN — неизвестна: образцы старые или
     * записаны другим микрофоном, — громкость не сравнивается); tolDb — [Sensitivity.levelTol].
     */
    fun check(p: Pitch.Info, enrolledDb: Float, tolDb: Float): Why = when {
        !voice(p) -> Why.NOT_VOICE
        !enrolledDb.isNaN() && p.db < enrolledDb - tolDb -> Why.QUIET
        else -> Why.OK
    }

    /** Громкость команды по образцам — середина (одна громкая или тихая запись не сдвигает). */
    fun level(dbs: List<Float>): Float {
        val v = dbs.filter { !it.isNaN() }.sorted()
        return if (v.isEmpty()) Float.NaN else v[v.size / 2]
    }
}
