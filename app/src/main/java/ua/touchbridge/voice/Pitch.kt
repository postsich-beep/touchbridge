package ua.touchbridge.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * «Это голос и чей?» (1.9, жалоба 08.12: «листает даже от посторонних шумов»). У голоса есть высота тона —
 * звук повторяется с периодом 2,5–14 мс (70–400 Гц); у стука, шипения, лязга и гула станка такого ровного
 * повтора почти нет. Для каждого кадра (32 мс, шаг 10 мс, звук прорежен до 8 кГц) ищется самый похожий сдвиг
 * (нормированная автокорреляция) — кадр «голосовой», если похожесть ≥ minCorr; высота — по сдвигу.
 * Писк, лязг, музыкальный тон повторяются и в голосовом диапазоне (кратные периоды), но у них почти так же
 * похож и короткий сдвиг (тон выше 400 Гц) — такой кадр не голосовой (у голоса на коротких сдвигах — только
 * затухающий звон формант).
 * Громкость слова ([Info.db]) сравнивается с голосом хозяина при записи (VoiceGate). Высота — только для
 * журнала: по одному слову она меряется с ошибкой в октаву, отсеивать по ней нельзя.
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Pitch {
    /** voiced — голосовых кадров из frames (громких), f0 — средняя (медиана) высота, Гц; db — громкость слова. */
    class Info(val voiced: Int, val frames: Int, val f0: Float, val db: Float, val tilt: Float = 0f) {
        val voicedFrac: Float get() = if (frames == 0) 0f else voiced.toFloat() / frames
        override fun toString() = "Pitch($voiced/$frames f0=${f0.toInt()} db=${db.toInt()} tilt=${(tilt * 100).toInt() / 100f})"
    }

    private const val W = 256        // 32 мс при 8 кГц
    private const val HOP = 80       // 10 мс
    private const val LAG_MIN = 20   // 400 Гц
    private const val LAG_MAX = 114  // 70 Гц
    /** Сдвиги короче LAG_MIN считаются тоже — чтобы узнать писк и лязг (тон выше голоса). */
    private const val LAG_LO = 2
    /** Повтор короче голосового почти так же похож, как лучший голосовой, — это писк, лязг, музыка, а не голос. */
    private const val HI_R = 0.9f
    private const val HI_MARGIN = 0.03f
    /**
     * Энергия разности соседних отсчётов к энергии кадра (8 кГц): 500 Гц — 0,15, 1 кГц — 0,59, 1,3 кГц — 0,95,
     * 2 кГц — 2. У голосового кадра (энергия до ~1 кГц) — меньше: у команд espeak 98 % кадров ≤ 0,63.
     */
    const val TILT_MAX = 0.85f

    /** Голос ли это: «голосовых» кадров хотя бы minVoiced и хотя бы minFrac от громких (VoiceGate). */
    fun isVoice(p: Info, minVoiced: Int, minFrac: Float) = p.voiced >= minVoiced && p.voicedFrac >= minFrac

    fun analyze(pcm: ShortArray, from: Int = 0, to: Int = pcm.size, minCorr: Float = 0.5f): Info {
        val n = (to - from) / 2
        if (n < W + LAG_MAX) return Info(0, 0, 0f, -90f)
        val x = FloatArray(n) { (pcm[from + 2 * it] + pcm[from + 2 * it + 1]) * 0.5f }
        val frames = (n - W - LAG_MAX) / HOP + 1
        val en = FloatArray(frames)
        val best = FloatArray(frames)
        val lagOf = IntArray(frames)
        val rs = FloatArray(LAG_MAX + 1)
        val tilt = FloatArray(frames)
        for (f in 0 until frames) {
            val s = f * HOP
            var mean = 0f
            for (i in 0 until W + LAG_MAX) mean += x[s + i]
            mean /= (W + LAG_MAX)
            var e0 = 0.0
            for (i in 0 until W) { val v = x[s + i] - mean; e0 += v * v }
            en[f] = (10 * log10(max(e0 / W, 1e-3) / (32768.0 * 32768.0))).toFloat()
            if (e0 <= 0.0) continue
            // энергия сдвинутого окна — скользящей суммой
            var eL = 0.0
            for (i in 0 until W) { val v = (x[s + LAG_LO + i] - mean).toDouble(); eL += v * v }
            var bestR = 0f
            var bestL = 0
            for (lag in LAG_LO..LAG_MAX) {
                if (lag > LAG_LO) {
                    val out = (x[s + lag - 1] - mean).toDouble()
                    val inn = (x[s + lag - 1 + W] - mean).toDouble()
                    eL += inn * inn - out * out
                }
                var c = 0.0
                for (i in 0 until W) c += (x[s + i] - mean).toDouble() * (x[s + i + lag] - mean)
                val d = sqrt(e0 * max(eL, 1e-9))
                val r = (c / d).toFloat()
                rs[lag] = r
                if (lag >= LAG_MIN && r > bestR) { bestR = r; bestL = lag }
            }
            // тон выше голоса: после первого спада похожести — пик на коротком сдвиге почти как лучший
            if (bestL > 0 && highTone(rs, bestR)) bestL = 0
            // где энергия: у голоса — внизу (основной тон, первая форманта до ~1 кГц), у лязга и писка — выше
            var eD = 0.0
            for (i in 0 until W - 1) { val v = (x[s + i + 1] - x[s + i]).toDouble(); eD += v * v }
            tilt[f] = (eD / e0).toFloat()
            if (tilt[f] > TILT_MAX) bestL = 0
            best[f] = bestR
            lagOf[f] = bestL
        }
        // считаются только громкие кадры: не тише самого громкого больше чем на 25 дБ
        val top = en.max()
        val loud = (0 until frames).filter { en[it] >= top - 25f }
        val voicedIdx = loud.filter { best[it] >= minCorr && lagOf[it] > 0 }
        val f0s = voicedIdx.map { 8000f / lagOf[it] }.sorted()
        val f0 = if (f0s.isEmpty()) 0f else f0s[f0s.size / 2]
        // наклон спектра громких кадров — середина (для журнала и подбора TILT_MAX)
        val tl = loud.map { tilt[it] }.sorted()
        val tiltMid = if (tl.isEmpty()) 0f else tl[tl.size / 2]
        // громкость слова — второй по громкости кадр (одиночный щелчок не считается)
        val sortedEn = en.sortedDescending()
        val db = if (sortedEn.size >= 2) sortedEn[1] else sortedEn.firstOrNull() ?: -90f
        return Info(voicedIdx.size, loud.size, f0, db, tiltMid)
    }

    /** rs[LAG_LO..LAG_MAX] — похожесть по сдвигам. Есть ли до LAG_MIN пик (после спада) не хуже лучшего голосового. */
    private fun highTone(rs: FloatArray, bestR: Float): Boolean {
        val lim = max(HI_R, bestR - HI_MARGIN)
        var dipped = false
        for (lag in LAG_LO until LAG_MIN) {
            val r = rs[lag]
            if (!dipped) { if (r < 0.3f) dipped = true; continue }
            if (r >= lim && r >= rs[lag - 1] && r >= rs[lag + 1]) return true
        }
        return false
    }
}
