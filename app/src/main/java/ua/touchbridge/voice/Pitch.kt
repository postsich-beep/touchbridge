package ua.touchbridge.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * «Это голос и чей?» (1.9, жалоба 08.12: «листает даже от посторонних шумов»). У голоса есть высота тона —
 * звук повторяется с периодом 2,5–14 мс (70–400 Гц); у стука, шипения, лязга и гула станка такого ровного
 * повтора почти нет. Для каждого кадра (32 мс, шаг 10 мс, звук прорежен до 8 кГц) ищется самый похожий сдвиг
 * (нормированная автокорреляция) — кадр «голосовой», если похожесть ≥ minCorr; высота — по сдвигу.
 * Громкость слова ([Info.db]) сравнивается с голосом хозяина при записи (VoiceGate). Высота — только для
 * журнала: по одному слову она меряется с ошибкой в октаву, отсеивать по ней нельзя.
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Pitch {
    /** voiced — голосовых кадров из frames (громких), f0 — средняя (медиана) высота, Гц; db — громкость слова. */
    class Info(val voiced: Int, val frames: Int, val f0: Float, val db: Float) {
        val voicedFrac: Float get() = if (frames == 0) 0f else voiced.toFloat() / frames
        override fun toString() = "Pitch($voiced/$frames f0=${f0.toInt()} db=${db.toInt()})"
    }

    private const val W = 256        // 32 мс при 8 кГц
    private const val HOP = 80       // 10 мс
    private const val LAG_MIN = 20   // 400 Гц
    private const val LAG_MAX = 114  // 70 Гц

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
            for (i in 0 until W) { val v = x[s + LAG_MIN + i] - mean; eL += v * v }
            var bestR = 0f
            var bestL = 0
            for (lag in LAG_MIN..LAG_MAX) {
                if (lag > LAG_MIN) {
                    val out = x[s + lag - 1] - mean
                    val inn = x[s + lag - 1 + W] - mean
                    eL += inn * inn - out * out
                }
                var c = 0.0
                for (i in 0 until W) c += (x[s + i] - mean).toDouble() * (x[s + i + lag] - mean)
                val d = sqrt(e0 * max(eL, 1e-9))
                val r = (c / d).toFloat()
                if (r > bestR) { bestR = r; bestL = lag }
            }
            best[f] = bestR
            lagOf[f] = bestL
        }
        // считаются только громкие кадры: не тише самого громкого больше чем на 25 дБ
        val top = en.max()
        val loud = (0 until frames).filter { en[it] >= top - 25f }
        val voicedIdx = loud.filter { best[it] >= minCorr && lagOf[it] > 0 }
        val f0s = voicedIdx.map { 8000f / lagOf[it] }.sorted()
        val f0 = if (f0s.isEmpty()) 0f else f0s[f0s.size / 2]
        // громкость слова — второй по громкости кадр (одиночный щелчок не считается)
        val sortedEn = en.sortedDescending()
        val db = if (sortedEn.size >= 2) sortedEn[1] else sortedEn.firstOrNull() ?: -90f
        return Info(voicedIdx.size, loud.size, f0, db)
    }
}
