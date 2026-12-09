package ua.touchbridge.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Примерка образца к шуму и расстоянию (1.9, 09.12): голос записывают в тишине с телефоном у рта, а командуют
 * в цеху с телефоном на столе — то же слово выходит «дальше» образца. При записи из каждого образца делаются
 * копии ([features]): с розовым шумом (основа шума цеха, вентиляции, улицы) 12 и 6 дБ и «в комнате» (отражения,
 * меньше низов) с шумом 12 дБ. Копии сравниваются вместе с образцами (Template.learned), но порог не расширяют.
 * Синтетика 09.12 (образцы в тишине, команды в шуме цеха): узнаётся с первого раза 68–71 % вместо 24–31 %.
 *
 * Чистая логика без Android — проверяется тестами.
 */
object Augment {
    /** Насколько голос громче подмешанного шума, дБ. */
    val SNRS = doubleArrayOf(12.0, 6.0)
    /** «В комнате» — с таким шумом. */
    const val ROOM_SNR = 12.0
    /** Копия короче этой доли образца — обрывок. */
    private const val MIN_PART = 0.6
    /** Шум до и после слова: Vad меряет шум первые 200 мс и заканчивает слово тишиной. */
    private const val PAD_MS = 450

    /**
     * Копии образца pcm (слово от Vad) в шуме и «в комнате» — признаки для сравнения. Копия проходит тот же путь,
     * что слово в работе: шум до и после, выделение новым Vad (vad — как у вкладки), вычитание шума перед словом.
     */
    fun features(mfcc: Mfcc, pcm: ShortArray, seed: Int, vad: () -> Vad): List<Array<FloatArray>> {
        val out = ArrayList<Array<FloatArray>>()
        if (pcm.size < 1600) return out
        for ((k, snr) in SNRS.withIndex()) noisyWord(mfcc, pcm, snr, seed * 31 + k, vad)?.let { out.add(it) }
        noisyWord(mfcc, room(pcm, seed), ROOM_SNR, seed * 31 + 9, vad)?.let { out.add(it) }
        return out
    }

    private fun noisyWord(mfcc: Mfcc, pcm: ShortArray, snr: Double, seed: Int, vad: () -> Vad): Array<FloatArray>? {
        val sp = speechPower(pcm)
        if (sp <= 0.0) return null
        val pad = 16 * PAD_MS
        val n = pink(pcm.size + 2 * pad, seed)
        var np = 0.0
        for (v in n) np += v * v
        np /= n.size
        val g = sqrt(sp / (np * Math.pow(10.0, snr / 10)))
        val x = ShortArray(n.size) { i ->
            val w = if (i >= pad && i < pad + pcm.size) pcm[i - pad].toDouble() else 0.0
            (w + n[i] * g).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        val v = vad()
        var best: Vad.Word? = null
        var i = 0
        val chunk = 640
        val buf = ShortArray(chunk)
        while (i < x.size) {
            val k = minOf(chunk, x.size - i)
            System.arraycopy(x, i, buf, 0, k)
            v.feed(buf, k) { w -> if (best == null || w.pcm.size > best!!.pcm.size) best = w }
            i += k
        }
        val w = best ?: return null
        // шум разбил слово — обрывок не образец (совпадал бы с короткими словами)
        if (w.pcm.size < pcm.size * MIN_PART) return null
        return mfcc.features(w.pcm, noise = w.noise).takeIf { it.isNotEmpty() }
    }

    /** Вся запись pcm с розовым шумом: голос (громкая часть) громче шума на snr дБ. */
    fun noisy(pcm: ShortArray, snr: Double, seed: Int): ShortArray {
        val sp = speechPower(pcm)
        if (sp <= 0.0) return pcm.copyOf()
        val n = pink(pcm.size, seed)
        var np = 0.0
        for (v in n) np += v * v
        np /= n.size
        val g = sqrt(sp / (np * Math.pow(10.0, snr / 10)))
        return ShortArray(pcm.size) { i -> (pcm[i] + n[i] * g).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** Мощность громкой части (кадры 20 мс не тише 20 дБ от самого громкого) — сам голос, без пауз. */
    private fun speechPower(pcm: ShortArray): Double {
        val hop = 320
        val p = ArrayList<Double>()
        var i = 0
        while (i + hop <= pcm.size) {
            var s = 0.0
            for (k in i until i + hop) s += pcm[k].toDouble() * pcm[k]
            p.add(s / hop)
            i += hop
        }
        if (p.isEmpty()) return 0.0
        val top = p.max()
        if (top <= 0.0) return 0.0
        val loud = p.filter { 10 * log10(max(it, 1e-9) / top) > -20 }
        return loud.average()
    }

    /**
     * Телефон дальше и в комнате: отражения (150 запаздываний до 0,25 с, спад 0,4 с, −10 дБ к прямому звуку)
     * и меньше низов (у рта микрофон слышит их больше).
     */
    fun room(pcm: ShortArray, seed: Int, mix: Double = 0.3, tilt: Double = 0.3): ShortArray {
        val r = java.util.Random(seed.toLong() * 104729 + 3)
        val rate = 16000
        val taps = 150
        val dl = IntArray(taps) { (0.005 * rate + r.nextDouble() * 0.25 * rate).toInt() }
        val am = DoubleArray(taps) { k -> (if (r.nextBoolean()) 1.0 else -1.0) * Math.exp(-6.9 * dl[k] / (0.4 * rate)) }
        val norm = sqrt(am.sumOf { it * it })
        for (k in 0 until taps) am[k] = am[k] / norm * mix
        val y = DoubleArray(pcm.size) { pcm[it].toDouble() }
        for (k in 0 until taps) { val d = dl[k]; val a = am[k]; for (n in d until pcm.size) y[n] += a * pcm[n - d] }
        var prev = 0.0
        return ShortArray(pcm.size) { n -> val v = y[n] - tilt * prev; prev = y[n]; v.roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** Розовый шум (фильтр Пола Келлета), повторяемый по seed. */
    fun pink(n: Int, seed: Int): DoubleArray {
        val r = java.util.Random(seed.toLong() * 7919 + 17)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
        return DoubleArray(n) {
            val w = r.nextGaussian()
            b0 = 0.99886 * b0 + w * 0.0555179
            b1 = 0.99332 * b1 + w * 0.0750759
            b2 = 0.96900 * b2 + w * 0.1538520
            b3 = 0.86650 * b3 + w * 0.3104856
            b4 = 0.55000 * b4 + w * 0.5329522
            b5 = -0.7616 * b5 - w * 0.0168980
            val v = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362
            b6 = w * 0.115926
            v
        }
    }
}
