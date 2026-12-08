package ua.touchbridge.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Выделение слова из постоянного звука (1.9): микрофон пульта слушает всё время, а сравнивать с образцами
 * нужно только отдельные короткие слова. Громкость кадра (10 мс) сравнивается с уровнем шума, который сам
 * подстраивается под цех: вниз — быстро, вверх — очень медленно (слово не успевает «стать шумом»).
 *
 *  - начало: громче шума на [onDb] и громче [minDb] не меньше [startFrames] кадров подряд;
 *  - конец: тише шума+[offDb] [hangMs] подряд;
 *  - слово короче [minMs] или длиннее [maxMs] (разговор, музыка) — не команда;
 *  - в слове должно быть не меньше [voicedFrames] «голосовых» кадров (мало переходов через ноль) — стук,
 *    щелчок, шипение пневматики голосом не считаются;
 *  - в начало слова добавляется [preMs] того, что было до него (тихое «д» в «down»);
 *  - [deaf] — оглохнуть на время (своя вибрация телефона после команды).
 *
 * Чистая логика без Android — проверяется тестами. Кормить кусками любого размера: [feed].
 */
class Vad(
    private val rate: Int = 16_000,
    private val onDb: Float = 10f,
    private val offDb: Float = 6f,
    private val startFrames: Int = 3,
    private val hangMs: Int = 180,
    private val minMs: Int = 150,
    private val maxMs: Int = 1600,
    private val preMs: Int = 120,
    /** Тише этого (дБ от полной шкалы) — не слово, даже если шум ещё тише (ночной цех, далёкий голос). */
    private val minDb: Float = -55f,
    private val voicedFrames: Int = 4,
    private val zcrVoiced: Float = 0.25f,
) {
    /** Готовое слово: отсчёты, сколько оно длилось и шум перед ним (для вычитания шума в [Mfcc]). */
    class Word(val pcm: ShortArray, val ms: Int, val noise: ShortArray? = null)

    private val hop = rate / 100
    private val hangFrames = max(1, hangMs / 10)
    private val maxSamples = rate * maxMs / 1000
    private val preSamples = rate * preMs / 1000
    /** Кольцо последних отсчётов — для начала слова. */
    private val ring = ShortArray(preSamples + hop * (startFrames + 1))
    private var ringPos = 0
    private var ringFill = 0
    /** Последние кадры чистого шума (без голоса) — их спектр вычитается из слова. */
    private val noiseRing = ShortArray(rate * NOISE_MS / 1000)
    private var noisePos = 0
    private var noiseFill = 0
    private val frameBuf = ShortArray(hop)
    private var framePos = 0
    private val word = ShortArray(maxSamples + preSamples + hop * 2)
    private var wordLen = 0
    private var inWord = false
    private var loud = 0
    private var quiet = 0
    private var tooLong = false
    private var voiced = 0
    /** Кадров в «слове»: громко дольше 3 с — это новый шум (станок включили), а не слово. */
    private var wordFrames = 0
    /** Сколько отсчётов ещё не слушать (своя вибрация). */
    private var deafLeft = 0
    /** Уровень шума, дБ. Первые [INIT_FRAMES] кадров после запуска — только замер шума, слов не ищем. */
    var noiseDb = -50f
        private set
    private var initLeft = INIT_FRAMES
    private var initSum = 0f
    /** Громкость последнего кадра, дБ (для индикатора). */
    var levelDb = -90f
        private set
    val speaking: Boolean get() = inWord

    fun reset() {
        ringPos = 0; ringFill = 0; framePos = 0; wordLen = 0
        inWord = false; loud = 0; quiet = 0; tooLong = false; voiced = 0; wordFrames = 0
        initLeft = INIT_FRAMES; initSum = 0f; noisePos = 0; noiseFill = 0
    }

    /** Не слушать ms миллисекунд (и бросить начатое слово). */
    fun deaf(ms: Int) {
        deafLeft = max(deafLeft, rate * ms / 1000)
        inWord = false; loud = 0; wordLen = 0; ringFill = 0; framePos = 0
    }

    /** Подать отсчёты; на каждое законченное слово — onWord. */
    fun feed(pcm: ShortArray, len: Int = pcm.size, onWord: (Word) -> Unit) {
        var i = 0
        if (deafLeft > 0) {
            val skip = min(deafLeft, len)
            deafLeft -= skip
            i = skip
        }
        while (i < len) {
            frameBuf[framePos++] = pcm[i++]
            if (framePos == hop) { frameDone(onWord); framePos = 0 }
        }
    }

    private fun db(buf: ShortArray): Float {
        // без постоянной составляющей: у микрофонов гарнитур бывает сдвиг нуля — он не громкость
        var m = 0.0
        for (v in buf) m += v
        m /= buf.size
        var s = 0.0
        for (v in buf) { val x = v - m; s += x * x }
        val rms = sqrt(s / buf.size) / 32768.0
        return (20 * log10(max(rms, 1e-6))).toFloat()
    }

    private fun voicedFrame(): Boolean = zcr(frameBuf) < zcrVoiced

    private fun frameDone(onWord: (Word) -> Unit) {
        val d = db(frameBuf)
        levelDb = d
        if (initLeft > 0) {
            // замер шума: среднее первых кадров (иначе в громком цеху слово «не кончалось» бы секунды)
            initSum += d
            if (--initLeft == 0) noiseDb = initSum / INIT_FRAMES
            pushRing()
            pushNoise()
            return
        }
        if (!inWord) {
            noiseDb = if (d < noiseDb) noiseDb + (d - noiseDb) * 0.1f else noiseDb + (d - noiseDb) * 0.002f
            if (d > noiseDb + onDb && d > minDb) loud++ else loud = 0
            pushRing()
            if (loud == 0 && d < noiseDb + offDb) pushNoise()
            if (loud >= startFrames) {
                inWord = true
                quiet = 0
                tooLong = false
                wordFrames = 0
                voiced = 0
                // начало: preMs до слова и уже услышанные громкие кадры — из кольца
                wordLen = 0
                val take = min(ringFill, ring.size)
                val start = (ringPos - take + ring.size) % ring.size
                for (k in 0 until take) word[wordLen++] = ring[(start + k) % ring.size]
                // громкие кадры начала — тоже проверить на «голос»
                val frames = take / hop
                for (f in max(0, frames - startFrames) until frames) {
                    if (zcr(word, f * hop, hop) < zcrVoiced) voiced++
                }
            }
            return
        }
        // в слове
        if (wordLen + hop <= word.size) {
            System.arraycopy(frameBuf, 0, word, wordLen, hop)
            wordLen += hop
        } else tooLong = true
        if (wordLen > maxSamples + preSamples) tooLong = true
        if (++wordFrames > NEW_NOISE_FRAMES) {
            // громко слишком долго — шум стал громче: принять его за новый уровень шума
            inWord = false; loud = 0; wordLen = 0; ringFill = 0
            noiseDb = d
            return
        }
        val isQuiet = d < noiseDb + offDb
        if (!isQuiet && voicedFrame()) voiced++
        if (isQuiet) quiet++ else quiet = 0
        if (quiet >= hangFrames) {
            inWord = false
            loud = 0
            // хвост тишины отрезать (оставить 50 мс)
            val tail = max(0, (quiet - 5) * hop)
            val len = max(0, wordLen - tail)
            val ms = len * 1000 / rate
            if (!tooLong && ms >= minMs + preMs / 2 && voiced >= voicedFrames) onWord(Word(word.copyOf(len), ms, noiseCopy()))
            wordLen = 0
            ringFill = 0
        }
    }

    private fun pushNoise() {
        for (v in frameBuf) {
            noiseRing[noisePos] = v
            noisePos = (noisePos + 1) % noiseRing.size
            if (noiseFill < noiseRing.size) noiseFill++
        }
    }

    private fun noiseCopy(): ShortArray? {
        if (noiseFill < hop * 5) return null
        val out = ShortArray(noiseFill)
        val start = (noisePos - noiseFill + noiseRing.size) % noiseRing.size
        for (k in 0 until noiseFill) out[k] = noiseRing[(start + k) % noiseRing.size]
        return out
    }

    private fun pushRing() {
        for (v in frameBuf) {
            ring[ringPos] = v
            ringPos = (ringPos + 1) % ring.size
            if (ringFill < ring.size) ringFill++
        }
    }

    companion object {
        private const val NEW_NOISE_FRAMES = 300
        /** Сколько шума перед словом хранить для вычитания. */
        const val NOISE_MS = 300
        /** Замер шума при запуске: 200 мс. */
        const val INIT_FRAMES = 20

        /** Доля переходов через ноль в кадре: голос — мало (< 0,25), шипение и стук — много. */
        fun zcr(buf: ShortArray, off: Int = 0, len: Int = buf.size): Float {
            if (len < 2) return 0f
            // переходы через среднее, а не через ноль: сдвиг нуля микрофона не делает шум «голосом»
            var m = 0.0
            for (i in off until off + len) m += buf[i]
            m /= len
            var n = 0
            var prev = buf[off] >= m
            for (i in off + 1 until off + len) {
                val cur = buf[i] >= m
                if (cur != prev) n++
                prev = cur
            }
            return n.toFloat() / (len - 1)
        }
    }
}
