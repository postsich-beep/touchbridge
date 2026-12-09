package ua.touchbridge.voice

import kotlin.math.max

/**
 * Свой голос: решение по каждому услышанному слову (1.9, 09.12: «плохо работает на повторение, даже когда
 * записываешь голос»).
 *
 * Почему плохо было: три образца пишутся подряд, в тишине, с телефоном у рта — они почти одинаковые, и порог
 * по ним узкий; а командуют потом в цеху, с телефоном на столе, под звук ленты — то же слово выходит «дальше»
 * порога. Строгость 1.9.117 сузила порог ещё. Что теперь:
 *  - порог своего голоса не уже Sensitivity.floor (обычное расстояние между повторами одного слова у одного
 *    человека); от чужих звуков защищают фильтры голоса и громкости (VoiceGate), а не глухота к хозяину;
 *  - образцы «примерены» к шуму и расстоянию (Augment) — копии сравниваются вместе с ними;
 *  - **повтор подтверждает**: слово чуть дальше порога («почти»), а через пару секунд то же слово снова «почти»
 *    и два повтора похожи между собой — это команда; так человек и делает, когда его не услышали;
 *  - **учится в работе**: уверенно узнанное слово и подтверждённое повтором «почти» запоминаются как ещё один
 *    образец команды (до [MAX_LEARN], старые уходят) — пульт привыкает к цеху, расстоянию, микрофону. Порог
 *    выученные не расширяют: они только приближают похожие слова;
 *  - громкость голоса хозяина — середина записанной и выученных: говорит дальше от телефона — привыкает.
 *
 * Синтетика 09.12 (6 голосов, образцы в тишине, команды в шуме цеха 20/12/6 дБ, человек повторяет, если не
 * услышали): 2 команды — с первого раза 24 % → 70 %, с повтором 31 % → 81 %; 6 команд — 31 % → 72 %, 38 % → 83 %.
 * Ложные: созвучные чужие слова хозяина (внизу, dawn, cup) 2 → 4–13 %, звуки цеха 0 → 3 %, далёкая речь 0–1 из 18.
 *
 * Чистая логика без Android — проверяется тестами и на синтетике.
 */
class OwnVoice(
    templates: List<Template>,
    private val sens: Int = Sensitivity.DEFAULT,
    /** Команды, записанные другим микрофоном: громкость не сравнивается. */
    private val otherMic: Set<String> = emptySet(),
    learned: Map<String, List<Learned>> = emptyMap(),
    private val tune: Tune = Tune(),
) {
    /** Настройки (для подбора на синтетике; в приложении — по умолчанию). */
    class Tune(val floor: Float = Float.NaN, val near: Float = NEAR, val learn: Boolean = true, val maxLearn: Int = MAX_LEARN,
               val learnAt: Float = LEARN, val learnRatio: Float = LEARN_RATIO)

    /** Выученное в работе слово: признаки и громкость. */
    class Learned(val f: Array<FloatArray>, val db: Float)

    enum class Why { OK, REPEAT, NOT_VOICE, QUIET, NEAR, FAR, CLOSE_SECOND, NONE }

    /** id — выполнить (null — нет); learnedIds — у каких команд выученное изменилось (сохранить). */
    class Result(val id: String?, val why: Why, val hit: Matcher.Hit?, val learnedIds: Set<String>) {
        override fun toString() = "Own(${id ?: "-"} $why $hit)"
    }

    private val base = templates.associateBy { it.id }
    private val extra = HashMap<String, ArrayDeque<Learned>>()
    private var current: List<Template> = emptyList()
    private val scale = Sensitivity.theta(sens, templates.size)
    private val tol = Sensitivity.levelTol(sens)
    private val floor = if (tune.floor.isNaN()) Sensitivity.floor(sens) else tune.floor

    /** Последнее «почти»: ждём, подтвердит ли его повтор. */
    private class Near(val id: String, val f: Array<FloatArray>, val db: Float, val t: Long)
    private var near: Near? = null

    init {
        for ((id, l) in learned) if (id in base) extra[id] = ArrayDeque(l.takeLast(tune.maxLearn))
        rebuild()
    }

    val size: Int get() = base.size

    fun learned(id: String): List<Learned> = extra[id]?.toList() ?: emptyList()

    /** Громкость голоса хозяина для команды: середина записанной и выученных (NaN — неизвестна). */
    fun levelOf(id: String): Float {
        val v = ArrayList<Float>()
        base[id]?.db?.takeIf { !it.isNaN() }?.let { v.add(it) }
        extra[id]?.forEach { if (!it.db.isNaN()) v.add(it.db) }
        return VoiceGate.level(v)
    }

    private fun rebuild() {
        current = base.values.map { t ->
            val l = extra[t.id]
            if (l.isNullOrEmpty()) t else Template(t.id, t.samples, t.db, t.learned + l.map { it.f })
        }
    }

    private fun quiet(id: String, p: Pitch.Info): Boolean {
        if (id in otherMic) return false
        val ref = levelOf(id)
        return !ref.isNaN() && p.db < ref - tol
    }

    private fun lengthOk(id: String, f: Array<FloatArray>): Boolean {
        val t = base[id] ?: return false
        val n = t.samples.map { it.size }.sorted()
        val mid = n[n.size / 2].toFloat()
        return f.size >= mid * LEN_MIN && f.size <= mid * LEN_MAX
    }

    private fun learn(id: String, f: Array<FloatArray>, db: Float) {
        if (!tune.learn || !lengthOk(id, f)) return
        val q = extra.getOrPut(id) { ArrayDeque() }
        q.addLast(Learned(f, db))
        while (q.size > tune.maxLearn) q.removeFirst()
    }

    /** Слово услышано в момент t (мс): решить, команда ли это, и чему научиться. */
    fun hear(f: Array<FloatArray>, p: Pitch.Info, t: Long): Result {
        if (!VoiceGate.voice(p)) return Result(null, Why.NOT_VOICE, null, emptySet())
        if (f.isEmpty() || current.isEmpty()) return Result(null, Why.NONE, null, emptySet())
        val hit = Matcher.match(f, current, scale, floor)
        val id = hit.best ?: return Result(null, Why.NONE, hit, emptySet())
        if (quiet(id, p)) return Result(null, Why.QUIET, hit, emptySet())
        val clear = current.size == 1 || hit.second >= tune.learnRatio * hit.score
        val prev = near?.takeIf { t - it.t <= REPEAT_MS }
        when (hit.why) {
            Matcher.Why.OK -> {
                val changed = HashSet<String>()
                // повтор после «почти» — то «почти» тоже была эта команда
                if (prev != null && prev.id == id) { learn(id, prev.f, prev.db); changed.add(id) }
                if (clear && hit.score <= tune.learnAt * hit.theta) { learn(id, f, p.db); changed.add(id) }
                near = null
                if (changed.isNotEmpty()) rebuild()
                return Result(id, Why.OK, hit, changed)
            }
            Matcher.Why.FAR -> {
                if (hit.score > tune.near * hit.theta || !(hit.second >= Matcher.RATIO * hit.score)) {
                    near = null
                    return Result(null, Why.FAR, hit, emptySet())
                }
                // «почти»: второй раз подряд то же слово, и два повтора похожи между собой — команда
                if (prev != null && prev.id == id && Dtw.distance(prev.f, f) <= max(hit.theta, floor)) {
                    learn(id, prev.f, prev.db)
                    learn(id, f, p.db)
                    near = null
                    rebuild()
                    return Result(id, Why.REPEAT, hit, setOf(id))
                }
                near = Near(id, f, p.db, t)
                return Result(null, Why.NEAR, hit, emptySet())
            }
            else -> return Result(null, if (hit.why == Matcher.Why.CLOSE_SECOND) Why.CLOSE_SECOND else Why.NONE, hit, emptySet())
        }
    }

    companion object {
        /** «Почти»: дальше порога, но не больше чем в столько раз. */
        const val NEAR = 1.3f
        /** Повтор «почти» должен прийти не позже. */
        const val REPEAT_MS = 4000L
        /** Учиться на узнанном не дальше такой доли порога и с ясным отрывом от второй команды. */
        const val LEARN = 1.0f
        const val LEARN_RATIO = 1.25f
        /** Выученных на команду. */
        const val MAX_LEARN = 6
        /** Длина выученного слова от середины образцов. */
        const val LEN_MIN = 0.6f
        const val LEN_MAX = 1.6f
    }
}
