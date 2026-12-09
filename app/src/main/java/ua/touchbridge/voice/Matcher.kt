package ua.touchbridge.voice

import kotlin.math.min

/**
 * Своя голосовая команда (1.9): несколько образцов одного слова, записанных голосом хозяина.
 * [theta] — порог «похоже»: считается по тому, насколько сами образцы различаются между собой (кто-то
 * говорит ровно, кто-то каждый раз по-разному — порог подстраивается под человека). [db] — громкость голоса при
 * записи (NaN — неизвестна), для VoiceGate.
 */
class Template(
    val id: String,
    val samples: List<Array<FloatArray>>,
    val db: Float = Float.NaN,
    /** Выученные в работе (OwnVoice): сравниваются вместе с образцами, но порог не расширяют. */
    val learned: List<Array<FloatArray>> = emptyList(),
    /** Порог, если уже посчитан по тем же образцам (не считать заново). */
    theta0: Float = Float.NaN,
) {
    val theta: Float = if (theta0.isNaN()) Matcher.theta(samples) else theta0
    /** Все, с чем сравнивается слово. */
    val all: List<Array<FloatArray>> get() = if (learned.isEmpty()) samples else samples + learned
}

/**
 * Узнавание своих команд (1.9): слово сравнивается (DTW) со всеми образцами всех команд.
 *
 *  - оценка команды — среднее двух лучших расстояний до её образцов (одна оговорка не решает);
 *  - принять, если оценка не больше порога команды и вторая по близости команда заметно дальше
 *    (в [RATIO] раз) — похожие команды не путаются, лучше переспросить;
 *  - иначе — не команда (разговор рядом, кашель, станок).
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Matcher {
    /*
     * Числа подобраны 08.12.2026 на синтетических дикторах (6 голосов, ru/uk/en, ±15 % скорость, ±8 высота,
     * шум цеха 20/12/6 дБ, щелчки): одно и то же слово — расстояние ~137 (90 % ≤ 159, шумная запись ≤ 182),
     * разные слова — от ~200 (2 % ближе 196–212). При шуме 12 дБ и образцах, записанных в том же шуме, узнаётся
     * ~88 % команд, путаница < 1 %; ложные срабатывания — почти только на созвучные слова (cup → up, внизу → вниз).
     */
    /** Порог = K · наибольшее расстояние между образцами команды (3 и больше образцов). */
    const val K = 1.2f
    /** Два образца — один разброс, запас чуть больше. */
    const val K2 = 1.3f
    /** Вторая команда должна быть дальше лучшей хотя бы во столько раз — иначе «не расслышал». */
    const val RATIO = 1.15f
    /** Порог при одном образце (его не с чем сравнить). */
    const val THETA_ONE = 190f
    /** Порог не уже и не шире этого — иначе три одинаковых образца дали бы «глухой» порог, три разных — «всеядный». */
    const val THETA_MIN = 150f
    const val THETA_MAX = 240f
    /** Новый образец дальше этого от всех записанных — сказали другое слово или помешал шум: переписать. */
    const val SAMPLE_FAR = 210f
    /** Образцы одной команды ближе порога другой — команды будут путаться. */
    const val CLASH = 1.0f

    enum class Why { OK, FAR, CLOSE_SECOND, NONE }

    /** best — ближайшая команда, даже если не узнана (для «почти»: повтор её подтверждает). */
    class Hit(val id: String?, val score: Float, val second: Float, val theta: Float, val why: Why, val best: String? = id) {
        val ok: Boolean get() = id != null
        override fun toString() = "Hit(${id ?: "-"} s=${fmt(score)} s2=${fmt(second)} θ=${fmt(theta)} $why)"
        private fun fmt(v: Float) = if (v >= Dtw.FAR / 2) "∞" else String.format(java.util.Locale.US, "%.2f", v)
    }

    /** Попарные расстояния образцов. */
    fun pairwise(samples: List<Array<FloatArray>>): FloatArray {
        val out = ArrayList<Float>()
        for (i in samples.indices) for (j in i + 1 until samples.size) out.add(Dtw.distance(samples[i], samples[j]))
        return out.toFloatArray()
    }

    fun theta(samples: List<Array<FloatArray>>): Float {
        val d = pairwise(samples).filter { it < Dtw.FAR / 2 }
        val t = when {
            d.isEmpty() -> THETA_ONE
            d.size == 1 -> K2 * d[0]
            else -> K * d.max()
        }
        return t.coerceIn(THETA_MIN, THETA_MAX)
    }

    /** Оценка слова против команды: среднее двух лучших расстояний до образцов. */
    fun score(word: Array<FloatArray>, t: Template): Float {
        var b1 = Dtw.FAR; var b2 = Dtw.FAR
        for (s in t.all) {
            val d = Dtw.distance(word, s)
            if (d < b1) { b2 = b1; b1 = d } else if (d < b2) b2 = d
        }
        if (b1 >= Dtw.FAR / 2) return Dtw.FAR
        return if (b2 >= Dtw.FAR / 2) b1 else (b1 + b2) / 2
    }

    /** thetaScale — допуск чувствительности (Sensitivity.theta): выше — узнаёт смелее. */
    /** floor — порог не уже этого после thetaScale (OwnVoice: строгость — фильтрами, а не глухотой к своему голосу). */
    fun match(word: Array<FloatArray>, templates: List<Template>, thetaScale: Float = 1f, floor: Float = 0f): Hit {
        if (word.isEmpty() || templates.isEmpty()) return Hit(null, Dtw.FAR, Dtw.FAR, 0f, Why.NONE)
        var best: Template? = null
        var s1 = Dtw.FAR; var s2 = Dtw.FAR
        for (t in templates) {
            if (t.samples.isEmpty()) continue
            val s = score(word, t)
            if (s < s1) { s2 = s1; s1 = s; best = t } else if (s < s2) s2 = s
        }
        val b = best ?: return Hit(null, s1, s2, 0f, Why.NONE)
        val th = maxOf(b.theta * thetaScale, floor)
        return when {
            s1 > th -> Hit(null, s1, s2, th, Why.FAR, b.id)
            s2 < RATIO * s1 -> Hit(null, s1, s2, th, Why.CLOSE_SECOND, b.id)
            else -> Hit(b.id, s1, s2, th, Why.OK)
        }
    }

    /** Годится ли новый образец к уже записанным той же команды (то же слово, не шум). */
    fun sampleFits(sample: Array<FloatArray>, done: List<Array<FloatArray>>): Boolean {
        if (sample.isEmpty()) return false
        if (done.isEmpty()) return true
        return done.minOf { Dtw.distance(sample, it) } <= SAMPLE_FAR
    }

    /**
     * Не путается ли команда с другими: id той, к чьим образцам она ближе её порога (подсказка «Похоже на «X»» —
     * лучше выбрать другое слово). null — не путается.
     */
    fun clash(t: Template, others: List<Template>): String? {
        var bestId: String? = null
        var bestD = Dtw.FAR
        for (o in others) {
            if (o.id == t.id || o.samples.isEmpty()) continue
            var d = Dtw.FAR
            val base = Template(o.id, o.samples, theta0 = o.theta)
            for (s in t.samples) d = min(d, score(s, base))
            val lim = CLASH * o.theta
            if (d < lim && d < bestD) { bestD = d; bestId = o.id }
        }
        return bestId
    }
}
