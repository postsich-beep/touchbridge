package ua.touchbridge.voice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Сравнение двух произнесений одного слова (1.9): DTW — «растягивает» одно по времени под другое (сказали
 * быстрее или медленнее) и считает, насколько они всё равно различаются. Полоса Сакоэ–Чибы: кадр одного
 * слова сравнивается только с кадрами другого не дальше band от «диагонали» — быстрее и без нелепых
 * растяжений. Результат — средняя разница на шаг пути (не зависит от длины слова).
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Dtw {
    const val FAR = Float.MAX_VALUE

    /**
     * a, b — кадры признаков (Mfcc.features). band — ширина полосы в долях длины (0,25 — четверть).
     * Слова, длины которых различаются больше чем в maxRatio раз, — точно разные: FAR.
     */
    fun distance(a: Array<FloatArray>, b: Array<FloatArray>, band: Float = 0.25f, maxRatio: Float = 2.2f): Float {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return FAR
        if (max(n, m) > maxRatio * min(n, m)) return FAR
        val w = max((band * max(n, m)).toInt(), abs(n - m) + 1)
        val inf = Float.MAX_VALUE / 4
        var prev = FloatArray(m + 1) { inf }
        var cur = FloatArray(m + 1) { inf }
        // длина пути до клетки — чтобы делить на неё в конце
        var prevLen = IntArray(m + 1)
        var curLen = IntArray(m + 1)
        prev[0] = 0f
        for (i in 1..n) {
            java.util.Arrays.fill(cur, inf)
            // центр полосы — на «диагонали» с учётом разной длины слов
            val c = (i.toLong() * m / n).toInt()
            val lo = max(1, c - w)
            val hi = min(m, c + w)
            for (j in lo..hi) {
                val cost = Mfcc.dist(a[i - 1], b[j - 1])
                var best = prev[j - 1]; var bl = prevLen[j - 1]
                if (prev[j] < best) { best = prev[j]; bl = prevLen[j] }
                if (cur[j - 1] < best) { best = cur[j - 1]; bl = curLen[j - 1] }
                if (best >= inf) continue
                cur[j] = best + cost
                curLen[j] = bl + 1
            }
            val t = prev; prev = cur; cur = t
            val tl = prevLen; prevLen = curLen; curLen = tl
        }
        val total = prev[m]
        if (total >= inf || prevLen[m] == 0) return FAR
        return total / prevLen[m]
    }
}
