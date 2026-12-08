package ua.touchbridge.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Признаки звука для своих голосовых команд (1.9): MFCC — «отпечаток» того, как звучит слово, кадр за кадром.
 * 16 кГц, кадр 25 мс (400 отсчётов), шаг 10 мс (160), предыскажение 0,97, окно Хэмминга, БПФ 512, 26 мел-полос
 * 100–7600 Гц, коэффициенты c1…c12 с «лифтером» и логарифм энергии кадра — 13 чисел; вычитание среднего по
 * слову (CMN: одно и то же слово тихо и громко, ближе и дальше от микрофона даёт похожие признаки) и скорость
 * их изменения (Δ, ±2 кадра) — итого [DIM] = 26 чисел на кадр.
 *
 * Против шума цеха (гул, вентиляция, «розовый» шум) — проверено на синтетических дикторах с шумом цеха
 * (калибровка 08.12.2026: узнавание при шуме 12 дБ 132 → 138 из 144):
 *  - края слова, тише его самого громкого места больше чем на [trimDb], отрезаются — там почти один шум;
 *  - вычитание шума: спектр шума за мгновение до слова (его даёт [Vad]) вычитается из спектра каждого кадра.
 *
 * Чистая логика без Android — проверяется тестами.
 */
class Mfcc(
    val rate: Int = SR,
    val frame: Int = FRAME,
    val hop: Int = HOP,
    private val nfft: Int = 512,
    private val bands: Int = 26,
    private val ceps: Int = 12,
    private val fLow: Double = 100.0,
    private val fHigh: Double = 7600.0,
    private val lifter: Int = 22,
    private val subAlpha: Double = 2.0,
    private val subFloor: Double = 0.05,
    private val trimDb: Double = 30.0,
) {
    private val window = DoubleArray(frame) { 0.54 - 0.46 * cos(2 * PI * it / (frame - 1)) }
    private val bins = nfft / 2 + 1
    /** Мел-фильтры: для каждой полосы — веса по бинам спектра. */
    private val filters: Array<DoubleArray> = melFilters()
    /** DCT-II для c1..ceps, сразу с лифтером. */
    private val dct: Array<DoubleArray> = Array(ceps) { k0 ->
        val k = k0 + 1
        val lift = if (lifter > 0) 1 + (lifter / 2.0) * sin(PI * k / lifter) else 1.0
        DoubleArray(bands) { m -> lift * cos(PI * k * (m + 0.5) / bands) }
    }
    private val re = DoubleArray(nfft)
    private val im = DoubleArray(nfft)
    private val pow = DoubleArray(bins)

    /** Чисел в статической части кадра: c1..ceps и энергия. */
    val static: Int get() = ceps + 1

    private fun hzToMel(f: Double) = 2595.0 * kotlin.math.log10(1 + f / 700.0)
    private fun melToHz(m: Double) = 700.0 * (Math.pow(10.0, m / 2595.0) - 1)

    private fun melFilters(): Array<DoubleArray> {
        val lo = hzToMel(fLow)
        val hi = hzToMel(minOf(fHigh, rate / 2.0))
        val pts = DoubleArray(bands + 2) { melToHz(lo + (hi - lo) * it / (bands + 1)) }
        val bin = IntArray(bands + 2) { Math.floor((nfft + 1) * pts[it] / rate).toInt().coerceIn(0, bins - 1) }
        return Array(bands) { m ->
            val w = DoubleArray(bins)
            val a = bin[m]; val b = bin[m + 1]; val c = bin[m + 2]
            for (k in a until b) w[k] = (k - a).toDouble() / (b - a)
            for (k in b until c) w[k] = (c - k).toDouble() / (c - b)
            if (w.all { it == 0.0 }) w[b] = 1.0
            w
        }
    }

    /** Спектр мощности кадра (frame отсчётов с off) — в pow. */
    private fun spectrum(pcm: ShortArray, off: Int) {
        for (i in 0 until nfft) {
            if (i < frame) {
                val x = pcm[off + i].toDouble()
                val prev = if (off + i > 0) pcm[off + i - 1].toDouble() else x
                re[i] = (x - 0.97 * prev) * window[i]
            } else re[i] = 0.0
            im[i] = 0.0
        }
        fft(re, im)
        for (k in 0 until bins) pow[k] = re[k] * re[k] + im[k] * im[k]
    }

    private fun frames(len: Int) = if (len < frame) 0 else 1 + (len - frame) / hop

    /** Средний спектр шума (null — шума слишком мало, чтобы судить). */
    fun noiseSpectrum(noise: ShortArray?): DoubleArray? {
        if (noise == null) return null
        val n = frames(noise.size)
        if (n < 3) return null
        val acc = DoubleArray(bins)
        for (f in 0 until n) {
            spectrum(noise, f * hop)
            for (k in 0 until bins) acc[k] += pow[k]
        }
        for (k in 0 until bins) acc[k] /= n
        return acc
    }

    /**
     * Признаки слова: кадры × [DIM] (статические с вычитанием среднего + Δ). Пусто — если звук короче кадра.
     * noise — звук перед словом (без голоса) для вычитания шума; null — без вычитания.
     */
    fun features(pcm: ShortArray, from0: Int = 0, to0: Int = pcm.size, noise: ShortArray? = null): Array<FloatArray> {
        val (from, to) = trim(pcm, from0, to0)
        val n = frames(to - from)
        val st = static
        val f = Array(n) { FloatArray(st * 2) }
        if (n == 0) return f
        val npsd = noiseSpectrum(noise)
        val mel = Array(n) { DoubleArray(bands) }
        for (i in 0 until n) {
            spectrum(pcm, from + i * hop)
            if (npsd != null) for (k in 0 until bins) pow[k] = max(pow[k] - subAlpha * npsd[k], subFloor * pow[k])
            val row = mel[i]
            for (m in 0 until bands) {
                var e = 0.0
                val w = filters[m]
                for (k in 0 until bins) if (w[k] != 0.0) e += w[k] * pow[k]
                row[m] = e
            }
        }
        val logMel = DoubleArray(bands)
        for (i in 0 until n) {
            var sum = 0.0
            for (m in 0 until bands) { val e = max(mel[i][m], 1.0); sum += e; logMel[m] = ln(e) }
            for (k in 0 until ceps) {
                var s = 0.0
                val row = dct[k]
                for (m in 0 until bands) s += row[m] * logMel[m]
                f[i][k] = s.toFloat()
            }
            f[i][ceps] = ln(sum).toFloat()
        }
        for (k in 0 until st) {
            var mean = 0f
            for (i in 0 until n) mean += f[i][k]
            mean /= n
            for (i in 0 until n) f[i][k] -= mean
        }
        // Δ по ±2 кадрам (края — повтор крайнего кадра)
        for (i in 0 until n) for (k in 0 until st) {
            var num = 0f
            for (d in 1..2) num += d * (f[minOf(n - 1, i + d)][k] - f[maxOf(0, i - d)][k])
            f[i][st + k] = num / 10f
        }
        return f
    }

    /**
     * Границы слова без тихих краёв: кадры (по 10 мс) тише самого громкого больше чем на [trimDb] с начала и
     * с конца отбрасываются, по 2 кадра запаса остаётся.
     */
    fun trim(pcm: ShortArray, from: Int = 0, to: Int = pcm.size): Pair<Int, Int> {
        val n = (to - from) / hop
        if (trimDb <= 0 || n < 5) return from to to
        val e = DoubleArray(n)
        for (f in 0 until n) {
            var s = 0.0
            for (k in 0 until hop) { val v = pcm[from + f * hop + k].toDouble(); s += v * v }
            e[f] = 10 * kotlin.math.log10(s / hop + 1)
        }
        val mx = e.max()
        var a = 0
        while (a < n - 1 && e[a] < mx - trimDb) a++
        var b = n - 1
        while (b > a && e[b] < mx - trimDb) b--
        a = maxOf(0, a - 2); b = minOf(n - 1, b + 2)
        return (from + a * hop) to minOf(to, from + (b + 1) * hop + (frame - hop))
    }

    companion object {
        const val SR = 16_000
        const val FRAME = 400
        const val HOP = 160
        /** Чисел на кадр в признаках слова. */
        const val DIM = 26
        /** Версия признаков: поменялся расчёт — старые образцы надо записать заново. */
        const val VERSION = 1

        /** Комплексное БПФ на месте (длина — степень двойки). */
        fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang); val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cr = 1.0; var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci
                        val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi
                        re[a] += xr; im[a] += xi
                        val nr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /** Евклидово расстояние двух кадров признаков. */
        fun dist(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) { val d = a[i] - b[i]; s += d * d }
            return sqrt(s)
        }
    }
}
