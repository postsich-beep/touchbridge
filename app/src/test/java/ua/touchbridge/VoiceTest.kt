package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.voice.Dtw
import ua.touchbridge.pad.HeadsetKeys
import ua.touchbridge.voice.Matcher
import ua.touchbridge.voice.Mfcc
import ua.touchbridge.voice.OwnVoice
import ua.touchbridge.voice.Augment
import ua.touchbridge.voice.Pitch
import ua.touchbridge.voice.Sensitivity
import ua.touchbridge.voice.StdWords
import ua.touchbridge.voice.Template
import ua.touchbridge.voice.Vad
import ua.touchbridge.voice.VoiceCmd
import ua.touchbridge.voice.VoiceCmds
import ua.touchbridge.voice.VoiceGate
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * ④ «Голос» (1.9): выделение слова, признаки, сравнение, узнавание своих команд, стандартные слова, хранение.
 * Голос здесь синтетический: гласные с формантами (а, и, у, э, о) и переходами между ними, с разбросом
 * высоты, темпа и громкости, в шуме. Настоящие числа порогов подобраны на синтезаторе речи (см. Matcher).
 */
class VoiceTest {
    private val sr = Mfcc.SR

    /** Форманты гласных (Гц). */
    private val vowels = mapOf(
        'a' to doubleArrayOf(730.0, 1090.0, 2440.0), 'i' to doubleArrayOf(270.0, 2290.0, 3010.0),
        'u' to doubleArrayOf(300.0, 870.0, 2240.0), 'e' to doubleArrayOf(530.0, 1840.0, 2480.0),
        'o' to doubleArrayOf(570.0, 840.0, 2410.0),
    )

    /** Простой генератор шума (повторяемый). */
    private class Rnd(var s: Long) {
        fun next(): Double { s = s * 6364136223846793005L + 1442695040888963407L; return ((s ushr 11).toDouble() / (1L shl 53)) }
        fun gauss(): Double { var a = 0.0; repeat(6) { a += next() }; return (a - 3.0) * 1.41 }
    }

    /**
     * «Слово» из гласных: по сегменту на букву, форманты плавно переходят. f0 — высота голоса, tempo — темп
     * (1 — 180 мс на гласную), gain — громкость.
     */
    private fun word(letters: String, f0: Double = 120.0, tempo: Double = 1.0, gain: Double = 1.0, seed: Long = 77): ShortArray {
        val seg = (0.18 * sr / tempo).toInt()
        val rnd = Rnd(seed)
        val n = seg * letters.length
        val out = DoubleArray(n)
        // три резонатора (2-полюсных) с меняющейся частотой
        val y1 = DoubleArray(3); val y2 = DoubleArray(3)
        var phase = 0.0
        for (t in 0 until n) {
            val k = t.toDouble() / seg
            val i0 = minOf(letters.length - 1, k.toInt())
            val i1 = minOf(letters.length - 1, i0 + 1)
            val frac = ((k - i0) * 2 - 1).coerceIn(0.0, 1.0) // вторая половина сегмента — переход
            val fa = vowels.getValue(letters[i0]); val fb = vowels.getValue(letters[i1])
            phase += f0 / sr
            if (phase >= 1) phase -= 1
            // импульс голосовых связок и придыхание
            val src = (if (phase < 0.08) 1.0 else 0.0) + 0.25 * rnd.gauss()
            var x = src
            var acc = 0.0
            for (f in 0 until 3) {
                val fr = fa[f] + (fb[f] - fa[f]) * frac
                val bw = 80.0 + 40 * f
                val r = exp(-PI * bw / sr)
                val a1 = 2 * r * cos(2 * PI * fr / sr)
                val a2 = -r * r
                val y = x + a1 * y1[f] + a2 * y2[f]
                y2[f] = y1[f]; y1[f] = y
                acc += y / (f + 1)
                x = src
            }
            out[t] = acc
        }
        // плавные края и громкость
        val ramp = sr / 50
        var peak = 1e-9
        for (v in out) peak = maxOf(peak, abs(v))
        return ShortArray(n) { t ->
            val env = minOf(1.0, t.toDouble() / ramp, (n - 1 - t).toDouble() / ramp)
            (out[t] / peak * 9000 * gain * env).toInt().coerceIn(-32000, 32000).toShort()
        }
    }

    /** Поток: тишина с шумом, слово, тишина с шумом. noise — уровень шума (отсчёты). */
    private fun stream(w: ShortArray, noise: Double = 120.0, seed: Long = 1, pre: Double = 0.6, post: Double = 0.8): ShortArray {
        val r = Rnd(seed)
        val a = (pre * sr).toInt(); val b = (post * sr).toInt()
        val out = ShortArray(a + w.size + b)
        var lp = 0.0
        for (i in out.indices) {
            lp = 0.8 * lp + 0.2 * r.gauss() // шум потемнее, как в помещении
            val v = lp * noise * 2.2 + (if (i >= a && i < a + w.size) w[i - a].toDouble() else 0.0)
            out[i] = v.toInt().coerceIn(-32000, 32000).toShort()
        }
        return out
    }

    private fun words(pcm: ShortArray, vad: Vad = Vad()): List<Vad.Word> {
        val out = ArrayList<Vad.Word>()
        var i = 0
        while (i < pcm.size) {
            val n = minOf(640, pcm.size - i)
            vad.feed(pcm.copyOfRange(i, i + n), n) { out.add(it) }
            i += n
        }
        repeat(30) { vad.feed(ShortArray(640), 640) { out.add(it) } }
        return out
    }

    private val mfcc = Mfcc()
    private fun feat(w: Vad.Word) = mfcc.features(w.pcm, noise = w.noise)
    private fun one(pcm: ShortArray): Array<FloatArray> = feat(words(pcm).single())

    // ------------------------------------------------------------------ сигнал

    @Test fun fftFindsTheTone() {
        val re = DoubleArray(512) { sin(2 * PI * 1000.0 * it / sr) }
        val im = DoubleArray(512)
        Mfcc.fft(re, im)
        var best = 0
        for (k in 1 until 256) if (re[k] * re[k] + im[k] * im[k] > re[best] * re[best] + im[best] * im[best]) best = k
        assertEquals(32, best) // 1000 Гц · 512 / 16000
    }

    @Test fun featuresHaveFixedWidthAndZeroMean() {
        val f = one(stream(word("aiu")))
        assertTrue(f.size > 20)
        for (row in f) assertEquals(Mfcc.DIM, row.size)
        for (k in 0 until 13) {
            val mean = f.map { it[k] }.average()
            assertEquals("среднее c$k", 0.0, mean, 1e-3)
        }
        assertEquals(0, mfcc.features(ShortArray(100)).size)
    }

    @Test fun loudnessDoesNotMatterButTheWordDoes() {
        val loud = one(stream(word("aiu", gain = 1.0), seed = 3))
        val quiet = one(stream(word("aiu", gain = 0.3), noise = 40.0, seed = 4))
        val other = one(stream(word("uoa"), seed = 5))
        val same = Dtw.distance(loud, quiet)
        val diff = Dtw.distance(loud, other)
        assertTrue("тише ($same) ближе другого слова ($diff)", same * 1.5f < diff)
    }

    // ------------------------------------------------------------------ выделение слова

    @Test fun vadFindsOneWordWithNoiseBeforeIt() {
        val w = word("aeo")
        val ws = words(stream(w, noise = 150.0))
        assertEquals(1, ws.size)
        val ms = ws[0].ms
        val real = w.size * 1000 / sr
        assertTrue("длина слова $ms ≈ $real", ms in real - 80..real + 260)
        assertNotNull("шум перед словом — для вычитания", ws[0].noise)
    }

    @Test fun vadSplitsTwoWords() {
        val a = stream(word("ai"), seed = 2, post = 0.5)
        val b = stream(word("uo"), seed = 3, pre = 0.0)
        assertEquals(2, words(a + b).size)
    }

    @Test fun clicksAndHissAreNotWords() {
        val r = Rnd(9)
        val pcm = ShortArray(sr * 3) { (r.gauss() * 100).toInt().toShort() }
        // щелчки по 8 мс
        for (k in 0 until 8) { val p = sr / 2 + k * sr / 4; for (i in 0 until 130) pcm[p + i] = (r.gauss() * 9000).toInt().coerceIn(-32000, 32000).toShort() }
        assertEquals("щелчки", 0, words(pcm).size)
        // шипение (белый шум) 400 мс — громко, но не голос
        val hiss = ShortArray(sr * 2) { (r.gauss() * 80).toInt().toShort() }
        for (i in sr / 2 until sr / 2 + sr * 2 / 5) hiss[i] = (r.gauss() * 6000).toInt().coerceIn(-32000, 32000).toShort()
        assertEquals("шипение", 0, words(hiss).size)
    }

    @Test fun tooLongIsNotACommand() {
        val talk = word("aeiouaeiouae") // ~2,2 с без пауз — разговор, а не команда
        assertEquals(0, words(stream(talk)).size)
    }

    @Test fun deafSkipsOwnBuzz() {
        val v = Vad()
        v.deaf(5000)
        assertEquals(0, words(stream(word("aiu")), v).size)
    }

    // Гарнитура Type-C (08.12): слово тихое (~−58 дБ от полной шкалы) — «обычная» его не слышит, «высокая» — да.
    @Test fun quietHeadsetMicNeedsHigherSensitivity() {
        val quiet = stream(word("aiu", gain = 0.015), noise = 4.0, seed = 21)
        assertEquals(0, words(quiet, Sensitivity.vad(Sensitivity.NORMAL)).size)
        assertEquals(1, words(quiet, Sensitivity.vad(Sensitivity.HIGH)).size)
        assertEquals(1, words(quiet, Sensitivity.vad(Sensitivity.MAX)).size)
        // и громкое слово «высокая» не режет на куски и не теряет
        assertEquals(1, words(stream(word("aiu"), seed = 22), Sensitivity.vad(Sensitivity.HIGH)).size)
        assertEquals(1, words(stream(word("aiu"), seed = 23), Sensitivity.vad(Sensitivity.MAX)).size)
        // уровни упорядочены: выше — смелее сравнение
        assertTrue(Sensitivity.theta(Sensitivity.LOW) < Sensitivity.theta(Sensitivity.NORMAL))
        assertTrue(Sensitivity.theta(Sensitivity.HIGH) < Sensitivity.theta(Sensitivity.MAX))
        assertEquals(Sensitivity.MAX, Sensitivity.clamp(99))
        // сдвиг нуля микрофона (+3000) — то же слово и та же тишина
        val shifted = ShortArray(quiet.size) { (quiet[it] + 3000).toShort() }
        assertEquals(1, words(shifted, Sensitivity.vad(Sensitivity.HIGH)).size)
    }

    @Test fun headsetButtonsAreRecognizedByDeviceName() {
        assertTrue(HeadsetKeys.looksLikeHeadset("USB-C to 3.5mm Headphone Jack Adapter"))
        assertTrue(HeadsetKeys.looksLikeHeadset("sm8350-mtp-snd-card Headset Jack"))
        assertTrue(HeadsetKeys.looksLikeHeadset("h2w"))
        assertFalse(HeadsetKeys.looksLikeHeadset("gpio-keys"))
        assertFalse(HeadsetKeys.looksLikeHeadset("qpnp_pon"))
        assertFalse(HeadsetKeys.looksLikeHeadset("mtk-kpd"))
        assertFalse(HeadsetKeys.looksLikeHeadset(null))
    }

    // ------------------------------------------------------------------ сравнение

    @Test fun dtwBasics() {
        val a = one(stream(word("aiu"), seed = 11))
        val slow = one(stream(word("aiu", tempo = 0.8), seed = 12))
        val other = one(stream(word("oea"), seed = 13))
        assertEquals(0f, Dtw.distance(a, a), 1e-4f)
        assertEquals(Dtw.distance(a, other), Dtw.distance(other, a), Dtw.distance(a, other) * 0.15f)
        assertTrue("медленнее — то же слово", Dtw.distance(a, slow) < Dtw.distance(a, other))
        val short = a.copyOfRange(0, a.size / 3)
        assertEquals(Dtw.FAR, Dtw.distance(a, short.copyOfRange(0, maxOf(1, a.size / 4))))
        assertEquals(Dtw.FAR, Dtw.distance(a, emptyArray()))
    }

    /** Три образца одного «человека» (высота ~120 Гц) с разбросом темпа, высоты и громкости. */
    private fun samples(letters: String, seed: Long): List<Array<FloatArray>> = (0 until 3).map { k ->
        one(stream(word(letters, f0 = 118.0 + 2 * k, tempo = 0.95 + 0.05 * k, gain = 0.7 + 0.2 * k, seed = seed * 7 + k), seed = seed + k))
    }

    private val lexicon = mapOf("down" to "aiu", "up" to "uoa", "left" to "eia", "back" to "oue")
    private val templates by lazy { lexicon.entries.mapIndexed { i, (id, l) -> Template(id, samples(l, 100L + 10 * i)) } }

    @Test fun ownCommandsAreRecognized() {
        var ok = 0
        var n = 0
        for ((i, e) in lexicon.entries.withIndex()) for (k in 0 until 3) {
            n++
            val f = one(stream(word(e.value, f0 = 117.0 + 3 * k, tempo = 0.94 + 0.06 * k, gain = 0.5 + 0.3 * k, seed = 50L + 10 * i + k), noise = 150.0, seed = 500L + 10 * i + k))
            val hit = Matcher.match(f, templates)
            if (hit.id == e.key) ok++ else assertNull("путаница: ${e.key} → $hit", hit.id)
        }
        assertTrue("узнано $ok из $n", ok >= n - 2)
    }

    @Test fun thresholdScaleWidensOrNarrowsTheMatch() {
        val f = one(stream(word("aiu", f0 = 118.0, tempo = 0.97, gain = 0.8, seed = 61), noise = 150.0, seed = 61))
        assertEquals("down", Matcher.match(f, templates).id)
        assertNull("порог ×0,1 — не узнаёт ничего", Matcher.match(f, templates, 0.1f).id)
    }

    @Test fun strangerWordIsNotACommand() {
        var accepted = 0
        for ((k, l) in listOf("ioi", "aea", "iaoe", "eeee", "uu").withIndex()) {
            val hit = Matcher.match(one(stream(word(l, seed = 900L + k), seed = 900L + k)), templates)
            if (hit.ok) accepted++
        }
        assertTrue("чужих слов принято $accepted", accepted <= 1)
    }

    @Test fun thresholdFollowsTheSpeakerButStaysInBounds() {
        val t = templates.first()
        assertTrue(t.theta in Matcher.THETA_MIN..Matcher.THETA_MAX)
        assertEquals(Matcher.THETA_ONE, Matcher.theta(t.samples.take(1)), 0f)
        assertEquals(Matcher.THETA_MIN, Matcher.theta(List(3) { t.samples[0] }), 0f)
    }

    @Test fun badSampleIsRejectedAndSameWordClashes() {
        val s = samples("aiu", 300)
        assertTrue(Matcher.sampleFits(s[2], s.take(2)))
        assertFalse("другое слово в образцах", Matcher.sampleFits(one(stream(word("oue"), seed = 301)), s.take(2)))
        assertFalse(Matcher.sampleFits(emptyArray(), s))
        // то же слово под другой командой — подсказка «похоже на…»
        assertEquals("down", Matcher.clash(Template("twin", samples("aiu", 310)), templates))
        assertNull(Matcher.clash(Template("new", samples("iaoe", 320)), templates))
    }

    // ------------------------------------------------------------------ стандартные слова

    @Test fun standardWordsInThreeLanguages() {
        assertEquals(listOf("down"), StdWords.find("Вниз"))
        assertEquals(listOf("down", "down"), StdWords.find("вниз, вниз!"))
        assertEquals(listOf("down"), StdWords.find("в низ"))
        assertEquals(listOf("up"), StdWords.find("давай вверх"))
        assertEquals(listOf("up"), StdWords.find("вгору"))
        assertEquals(listOf("left", "right"), StdWords.find("ліворуч праворуч"))
        // «ок» говорят между делом — не команда (08.12: лента вставала на паузу от разговора)
        assertEquals(emptyList<String>(), StdWords.find("OK"))
        assertEquals(emptyList<String>(), StdWords.find("окей"))
        assertEquals(listOf("ok"), StdWords.find("Enter"))
        assertEquals(listOf("back"), StdWords.find("назад"))
        assertEquals(listOf("down", "up"), StdWords.find("Down. Up."))
        assertEquals(emptyList<String>(), StdWords.find("внизу на складе"))
        assertEquals(emptyList<String>(), StdWords.find(""))
    }

    @Test fun standardWordsInOtherLanguages() {
        assertEquals(listOf("down", "back"), StdWords.find("Runter! Zurück."))
        assertEquals(listOf("down"), StdWords.find("nach unten"))
        assertEquals(listOf("left", "right"), StdWords.find("izquierda derecha"))
        assertEquals(listOf("down"), StdWords.find("w dół"))
        assertEquals(listOf("up"), StdWords.find("yukarı"))
        assertEquals(listOf("down"), StdWords.find("नीचे"))
        assertEquals(listOf("down", "down"), StdWords.find("向下向下"))
        assertEquals(listOf("down"), StdWords.find("下一个"))
        assertEquals(listOf("up"), StdWords.find("上一個"))
        assertEquals(listOf("back"), StdWords.find("戻る"))
        assertEquals(listOf("down"), StdWords.find("ลง"))
        assertEquals(listOf("up"), StdWords.find("위로"))
        assertEquals(emptyList<String>(), StdWords.find("위치"))
        // слово для показа — на языке приложения, неизвестный язык — английское
        assertEquals("вгору", StdWords.word("up", "uk"))
        assertEquals("runter", StdWords.word("down", "de"))
        assertEquals("back", StdWords.word("back", "xx"))
        for (lang in listOf("ru", "uk", "en", "de", "es", "fr", "it", "pt", "pl", "tr", "id", "vi", "hi", "th", "ja", "ko", "zh", "zh-TW"))
            for (id in StdWords.IDS) assertEquals("$lang/$id", listOf(id), StdWords.find(StdWords.word(id, lang)))
    }

    @Test fun ownWordsBeatStandardOnes() {
        val custom = listOf("c1" to "назад", "c2" to "лайк поставь")
        assertEquals(listOf("c1"), StdWords.find("назад", custom))
        assertEquals(listOf("c2", "down"), StdWords.find("лайк поставь и вниз", custom))
        assertEquals(listOf("c2"), StdWords.find("Лайк, поставь!", custom))
    }

    // ------------------------------------------------------------------ хранение

    @Test fun commandListSurvivesSaving() {
        val list = listOf(VoiceCmd("down", "вниз", "swipe_up"), VoiceCmd("c1", "лайк\tтаб", "like"))
        val back = VoiceCmds.parse(VoiceCmds.format(list))
        assertEquals(listOf(VoiceCmd("down", "вниз", "swipe_up"), VoiceCmd("c1", "лайк таб", "like")), back)
        assertEquals(emptyList<VoiceCmd>(), VoiceCmds.parse("мусор\n\tбез id\tx\nzz\tслово\tback"))
    }

    @Test fun standardCommandsAlwaysThereInOrder() {
        val full = VoiceCmds.complete(listOf(VoiceCmd("c3", "лайк", "like"), VoiceCmd("up", "старое", "back"))) { "w_$it" }
        assertEquals(StdWords.IDS + "c3", full.map { it.id })
        assertEquals("swipe_up", full[0].act) // вниз — следующее видео
        assertEquals("w_up", full[1].word)
        assertEquals("back", full[1].act)
        assertEquals("tap_center", full.first { it.id == StdWords.OK }.act)
    }

    @Test fun atMostEightOwnCommands() {
        var list = VoiceCmds.complete(emptyList()) { it }
        repeat(VoiceCmds.MAX_CUSTOM) { list = list + VoiceCmd(VoiceCmds.newId(list)!!, "w$it", "like") }
        assertNull(VoiceCmds.newId(list))
        val many = VoiceCmds.format(list) + "\nc99\tлишняя\tlike"
        assertEquals(VoiceCmds.MAX_CUSTOM, VoiceCmds.parse(many).count { !it.std })
    }

    @Test fun samplesCodecRoundTripAndVersion() {
        val s = samples("aiu", 700)
        val b = VoiceCmds.encode(s)
        val back = VoiceCmds.decode(b)!!
        assertEquals(s.size, back.size)
        for (i in s.indices) {
            assertEquals(s[i].size, back[i].size)
            for (j in s[i].indices) assertTrue(s[i][j].contentEquals(back[i][j]))
        }
        assertNull("старая версия признаков — записать заново", VoiceCmds.decode(VoiceCmds.encode(s, version = Mfcc.VERSION + 1)))
        assertNull(VoiceCmds.decode(byteArrayOf(1, 2, 3)))
        assertNull(VoiceCmds.decode(b.copyOf(b.size / 2)))
    }

    // ------------------------------------------------------------------ строгий режим (08.12 вечер)

    @Test fun voiceHasPitchNoiseDoesNot() {
        val p = Pitch.analyze(word("aiu", f0 = 120.0))
        assertTrue("$p", VoiceGate.voice(p))
        assertTrue("$p", p.voicedFrac > 0.5f)
        // высота — около 120 Гц (или октавой ниже: для журнала, не для решения)
        assertTrue("$p", abs(p.f0 - 120f) < 15f || abs(p.f0 - 60f) < 8f)
        val r = Rnd(5)
        // шипение — громко, но тона нет
        val hiss = ShortArray(sr / 2) { (r.gauss() * 6000).toInt().coerceIn(-32000, 32000).toShort() }
        assertFalse("шипение", VoiceGate.voice(Pitch.analyze(hiss)))
        // стук: резкий удар и быстрое затухание
        val knock = ShortArray(sr / 2) { i -> (r.gauss() * 12000 * exp(-i / 400.0)).toInt().coerceIn(-32000, 32000).toShort() }
        assertFalse("стук", VoiceGate.voice(Pitch.analyze(knock)))
        // писк 1 кГц и лязг (1,3 + 2,1 кГц, затухает) повторяются и в голосовом диапазоне — но это не голос
        val beep = ShortArray(sr / 2) { i -> (8000 * sin(2 * PI * 1000.0 * i / sr)).toInt().toShort() }
        assertFalse("писк", VoiceGate.voice(Pitch.analyze(beep)))
        val clang = ShortArray(sr / 2) { i -> ((6000 * sin(2 * PI * 1300.0 * i / sr) + 4000 * sin(2 * PI * 2100.0 * i / sr)) * exp(-i / 3000.0)).toInt().toShort() }
        assertFalse("лязг", VoiceGate.voice(Pitch.analyze(clang)))
        // голос повыше (220 Гц) и пониже (85 Гц) — голос
        assertTrue(VoiceGate.voice(Pitch.analyze(word("eia", f0 = 220.0))))
        assertTrue(VoiceGate.voice(Pitch.analyze(word("oue", f0 = 85.0))))
        // слишком коротко для разбора — не голос
        assertFalse(VoiceGate.voice(Pitch.analyze(ShortArray(100))))
    }

    @Test fun farVoiceIsNotTheOwner() {
        val near = Pitch.analyze(word("aiu"))
        val far = Pitch.analyze(word("aiu", gain = 0.1)) // −20 дБ: другой человек, телевизор, лента с другого телефона
        val enrolled = VoiceGate.level(listOf(near.db, near.db - 2f, near.db + 1f))
        val tol = Sensitivity.levelTol(Sensitivity.NORMAL)
        assertEquals(VoiceGate.Why.OK, VoiceGate.check(near, enrolled, tol))
        assertEquals(VoiceGate.Why.OK, VoiceGate.check(Pitch.analyze(word("aiu", gain = 0.5)), enrolled, tol))
        assertEquals(VoiceGate.Why.QUIET, VoiceGate.check(far, enrolled, tol))
        // образцы старые (громкость неизвестна) — не сравнивается
        assertEquals(VoiceGate.Why.OK, VoiceGate.check(far, Float.NaN, tol))
        assertTrue(VoiceGate.level(emptyList()).isNaN())
        assertEquals(-20f, VoiceGate.level(listOf(-30f, -20f, -10f)), 0f)
    }

    @Test fun strictByDefault() {
        assertEquals(Sensitivity.NORMAL, Sensitivity.DEFAULT)
        // 1–3 команды — сравнение строже (второй команды, которая «перебила» бы шум, нет)
        assertTrue(Sensitivity.theta(Sensitivity.NORMAL, 2) < Sensitivity.theta(Sensitivity.NORMAL, 6))
        assertTrue(Sensitivity.theta(Sensitivity.NORMAL, 6) < 1f)
        for (l in Sensitivity.LOW until Sensitivity.MAX) {
            assertTrue(Sensitivity.theta(l, 6) < Sensitivity.theta(l + 1, 6))
            assertTrue(Sensitivity.levelTol(l) < Sensitivity.levelTol(l + 1))
        }
        // тихий микрофон гарнитуры — слово выделяется и при «обычной»
        val quiet = stream(word("aiu", gain = 0.015), noise = 4.0, seed = 21)
        assertEquals(1, words(quiet, Sensitivity.vad(Sensitivity.NORMAL, headset = true)).size)
        assertEquals(1, words(quiet, Sensitivity.vad(Sensitivity.MAX, headset = true)).size)
    }

    @Test fun phoneRecognitionTakesOnlyCommandPhrases() {
        assertTrue(StdWords.parse("Вниз").clean)
        assertTrue(StdWords.parse("вниз, вниз!").clean)
        assertTrue(StdWords.parse("Next").clean)
        assertFalse("разговор", StdWords.parse("давай вверх").clean)
        assertFalse(StdWords.parse("пойдём дальше смотреть").clean)
        assertEquals(2, StdWords.parse("ну давай вниз").other)
        assertFalse("«окей» — не пауза", StdWords.parse("окей").clean)
        assertFalse(StdWords.parse("下一个视频").clean)
        assertTrue(StdWords.parse("下一个").clean)
        assertFalse(StdWords.parse("").clean)
        // своя команда — тоже целиком
        val custom = listOf("c1" to "лайк поставь")
        assertTrue(StdWords.parse("Лайк поставь", custom).clean)
        assertFalse(StdWords.parse("лайк поставь ему", custom).clean)
    }

    // ------------------------------------------------------------------ свой голос: повтор, учёба, примерка (09.12)

    /** Последовательность кадров: base + шум размера amp (своё зерно). */
    private fun seq(base: FloatArray, amp: Float, seed: Long, frames: Int = 30): Array<FloatArray> {
        val r = Rnd(seed)
        return Array(frames) { FloatArray(base.size) { i -> base[i] + (r.gauss() * amp).toFloat() } }
    }

    private val voiceP = Pitch.Info(12, 14, 120f, -20f)

    @Test fun repeatOfNearWordConfirmsAndLearns() {
        val r = Rnd(3)
        val base = FloatArray(Mfcc.DIM) { (r.gauss() * 8).toFloat() }
        val other = FloatArray(Mfcc.DIM) { i -> base[i] + (r.gauss() * 60).toFloat() }
        val ts = listOf(Template("down", (1..3).map { seq(base, 2f, it.toLong()) }, -20f), Template("up", (1..3).map { seq(other, 2f, 10L + it) }, -20f))
        // найти слово «почти»: чуть дальше порога
        var amp = 0f
        var nearAmp = -1f
        while (amp < 40f && nearAmp < 0) {
            val o = OwnVoice(ts)
            if (o.hear(seq(base, amp, 100), voiceP, 0).why == OwnVoice.Why.NEAR) nearAmp = amp
            amp += 0.25f
        }
        assertTrue("нет «почти»", nearAmp > 0)
        val o = OwnVoice(ts)
        val w1 = seq(base, nearAmp, 100)
        // повтор того же слова — похож на первый раз
        val rr = Rnd(7)
        val w2 = Array(w1.size) { k -> FloatArray(w1[k].size) { i -> w1[k][i] + (rr.gauss() * 1.5).toFloat() } }
        assertEquals(OwnVoice.Why.NEAR, o.hear(w1, voiceP, 1000).why)
        // повтор через 2 с — команда, оба повтора выучены
        val rep = o.hear(w2, voiceP, 3000)
        assertEquals(OwnVoice.Why.REPEAT, rep.why)
        assertEquals("down", rep.id)
        // выучен один повтор — последний
        assertEquals(setOf("down"), rep.learnedIds)
        assertEquals(1, o.learned("down").size)
        // «почти» и повтор через 5 с — не подтверждение
        val o2 = OwnVoice(ts)
        assertEquals(OwnVoice.Why.NEAR, o2.hear(w1, voiceP, 0).why)
        assertEquals(null, o2.hear(w2, voiceP, 5000).id)
        // выученное помнится в новом экземпляре
        val o3 = OwnVoice(ts, learned = mapOf("down" to o.learned("down")))
        assertEquals(1, o3.learned("down").size)
    }

    @Test fun ownVoiceFiltersNoiseAndFarVoice() {
        val r = Rnd(4)
        val base = FloatArray(Mfcc.DIM) { (r.gauss() * 8).toFloat() }
        val ts = listOf(Template("down", (1..3).map { seq(base, 2f, it.toLong()) }, -20f))
        val o = OwnVoice(ts)
        val w = seq(base, 2f, 50)
        assertEquals("down", o.hear(w, voiceP, 0).id)
        assertEquals(OwnVoice.Why.NOT_VOICE, o.hear(w, Pitch.Info(0, 14, 0f, -20f), 0).why)
        assertEquals(OwnVoice.Why.QUIET, o.hear(w, Pitch.Info(12, 14, 120f, -40f), 0).why)
        // уверенно узнанное — выучено, но не больше MAX_LEARN
        repeat(10) { o.hear(seq(base, 2f, 60L + it), voiceP, 10_000L * it) }
        assertEquals(OwnVoice.MAX_LEARN, o.learned("down").size)
        // далёкие команды не опускают громкость хозяина ниже записанной больше чем на 6 дБ
        val far = OwnVoice(ts)
        repeat(10) { far.hear(seq(base, 2f, 80L + it), Pitch.Info(12, 14, 120f, -31f), 10_000L * it) }
        assertEquals(-26f, far.levelOf("down"), 0.01f)
        // слово, похожее только на выученное, а не на записанное, — не учится
        val o5 = OwnVoice(ts, learned = mapOf("down" to listOf(OwnVoice.Learned(seq(base, 30f, 999), -20f))))
        val drift = o5.hear(seq(base, 30f, 999), voiceP, 0)
        assertEquals("down", drift.id)
        assertTrue(drift.learnedIds.isEmpty())
    }

    @Test fun samplesAreFittedToNoise() {
        val w = words(stream(word("aiu"), noise = 30.0, seed = 9)).single()
        val mf = Mfcc()
        val aug = Augment.features(mf, w.pcm, 1) { Sensitivity.vad(Sensitivity.NORMAL, false) }
        assertEquals(3, aug.size)
        // копии — те же слова, но другие: не дальше «того же слова» от образца
        val clean = mf.features(w.pcm, noise = w.noise)
        for (x in aug) {
            assertTrue(x.isNotEmpty())
            val d = Dtw.distance(x, clean)
            assertTrue("$d", d > 0f && d < Matcher.SAMPLE_FAR)
        }
        // одинаковые копии при одинаковом зерне
        assertEquals(Augment.pink(100, 5).toList(), Augment.pink(100, 5).toList())
    }

    /** voice/ — чистая логика: без Android, чтобы проверять тестами. */
    @Test fun voicePackageHasNoAndroid() {
        val dir = listOf(File("src/main/java/ua/touchbridge/voice"), File("app/src/main/java/ua/touchbridge/voice")).first { it.isDirectory }
        val files = dir.listFiles { f -> f.name.endsWith(".kt") }!!
        assertTrue(files.size >= 5)
        for (f in files) assertFalse(f.name, f.readText().contains("import android"))
    }

    @Test fun silenceGivesNoNaN() {
        val f = mfcc.features(ShortArray(sr / 2), noise = ShortArray(sr / 4))
        assertTrue(f.isNotEmpty())
        for (row in f) for (v in row) assertFalse(v.isNaN() || v.isInfinite())
    }
}
