package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.FrameCipher
import ua.touchbridge.core.SessionKeys
import java.security.SecureRandom

/**
 * Код сопряжения. Сейчас Crypto.code3() — 3 цифры; в 1.2 планируется code6() — 6 цифр.
 * Проверка формата и равномерности общая (codeShapeProblems), её же прогоняем на эталонном и на заведомо
 * плохом генераторе — так видно, что сама проверка ловит ошибки, ещё до появления code6.
 */
class PairingCodeTest {
    companion object {
        /** Список претензий к генератору кода из digits цифр; пусто — годится. */
        fun codeShapeProblems(digits: Int, samples: Int, gen: () -> String): List<String> {
            val bad = ArrayList<String>()
            val n = Math.pow(10.0, digits.toDouble()).toInt()
            // корзины: для 3 цифр — по значению (1000), для 6 — по первым трём цифрам (1000) и по последним трём
            val hi = IntArray(1000); val lo = IntArray(1000)
            val pos = Array(digits) { IntArray(10) }
            var leadingZero = 0
            repeat(samples) {
                val c = gen()
                if (c.length != digits || !c.all { it in '0'..'9' }) { bad.add("плохой формат «$c»"); return bad }
                val v = c.toInt()
                if (v !in 0 until n) { bad.add("вне диапазона $c"); return bad }
                hi[c.take(3).toInt()]++; lo[c.takeLast(3).toInt()]++
                c.forEachIndexed { i, ch -> pos[i][ch - '0']++ }
                if (c[0] == '0') leadingZero++
            }
            // χ² по 1000 корзинам: df=999, ср. 999, σ≈44.7; порог ~+7σ — ложных срабатываний практически нет
            fun chi(cnt: IntArray): Double { val e = samples / cnt.size.toDouble(); return cnt.sumOf { (it - e) * (it - e) / e } }
            for ((name, arr) in listOf("старшие 3 цифры" to hi, "младшие 3 цифры" to lo)) {
                val x = chi(arr)
                if (x > 1310) bad.add("неравномерно ($name): χ²=${"%.0f".format(x)} при пороге 1310")
            }
            // каждая позиция: χ² df=9, порог 40 (p≈1e-5)
            pos.forEachIndexed { i, arr -> val x = chi(arr); if (x > 40) bad.add("позиция $i неравномерна: χ²=${"%.1f".format(x)}") }
            // ведущий ноль должен встречаться в ~10% кодов (код «012345» — нормальный код, а не «12345»)
            val share = leadingZero.toDouble() / samples
            if (share !in 0.08..0.12) bad.add("ведущий ноль в ${"%.3f".format(share)} кодов, ожидалось ~0.1")
            return bad
        }

        /** Crypto.code6(), если она уже есть (через отражение, чтобы тест компилировался и без неё). */
        fun code6OrNull(): (() -> String)? = { Crypto.code() }
    }

    @Test fun code3ShapeAndUniformity() {
        val p = codeShapeProblems(6, 300_000) { Crypto.code() }
        assertTrue(p.toString(), p.isEmpty())
    }

    /** Проверка формы кода сама ловит ошибки: эталон проходит, «без ведущих нулей» и «перекос» — нет. */
    @Test fun codeCheckerSelfTest() {
        val rnd = SecureRandom()
        assertTrue(codeShapeProblems(6, 300_000) { "%06d".format(rnd.nextInt(1_000_000)) }.isEmpty())
        val noZero = codeShapeProblems(6, 300_000) { (100_000 + rnd.nextInt(900_000)).toString() }
        assertTrue(noZero.toString(), noZero.any { it.startsWith("ведущий ноль") })
        val modBias = codeShapeProblems(6, 300_000) { "%06d".format((rnd.nextInt() and 0xFFFF) % 1_000_000) } // 65536 значений
        assertTrue(modBias.toString(), modBias.isNotEmpty())
        val unpadded = codeShapeProblems(6, 1000) { rnd.nextInt(1_000_000).toString() }
        assertTrue(unpadded.toString(), unpadded.any { it.startsWith("плохой формат") })
    }

    /** Будущая Crypto.code6(): 6 цифр, ведущие нули, равномерно. Нет функции — SKIP (TB_REQUIRE_CODE6=1 — ошибка). */
    @Test fun code6ShapeAndUniformity() {
        val gen = code6OrNull()
        if (gen == null) {
            println("    SKIP Crypto.code6() ещё нет (план 1.2)")
            assertTrue("TB_REQUIRE_CODE6=1, а Crypto.code6() нет", System.getenv("TB_REQUIRE_CODE6") != "1")
            return
        }
        val p = codeShapeProblems(6, 400_000, gen)
        assertTrue(p.toString(), p.isEmpty())
    }

    /**
     * Готовность UI к 6 цифрам: длина «3» зашита в PadActivity (ввод) и в текстах справки.
     * Пока code6 нет — только отчёт; когда появится, тест требует, чтобы «3 цифры» в коде не осталось.
     */
    @Test fun codeLengthIsNotHardcoded() {
        val hits = ArrayList<String>()
        for (f in SrcTree.kotlinFiles()) f.readLines().forEachIndexed { i, l ->
            if (Regex("""codeDigits\.length\s*[<=>]=?\s*3\b|\b3 (цифры|цифри|digits)""").containsMatchIn(l)) hits.add("${SrcTree.rel(f)}:${i + 1}")
        }
        if (code6OrNull() == null) { println("    INFO «3 цифры» зашито в ${hits.size} местах: $hits"); return }
        assertTrue("code6 есть, а длина 3 осталась: $hits", hits.isEmpty())
    }

    /** Доказательство кода зависит и от кода, и от рукопожатия; 6-значные коды не совпадают с 3-значным префиксом. */
    @Test fun codeProofBindsCodeAndTranscript() {
        val t1 = SessionKeys(ByteArray(32) { 1 }, ByteArray(32) { 7 })
        val t2 = SessionKeys(ByteArray(32) { 1 }, ByteArray(32) { 8 })
        assertTrue(!Crypto.eq(t1.codeProof("042"), t2.codeProof("042")))
        assertTrue(!Crypto.eq(t1.codeProof("042"), t1.codeProof("42")))
        assertTrue(!Crypto.eq(t1.codeProof("012345"), t1.codeProof("012")))
        assertTrue(Crypto.eq(t1.codeProof("012345"), SessionKeys(ByteArray(32) { 1 }, ByteArray(32) { 7 }).codeProof("012345")))
        // ключи направлений разные — кадр одного направления нельзя «отразить» обратно
        assertTrue(!Crypto.eq(t1.padToScreen, t1.screenToPad))
        assertEquals(32, t1.authPad(ByteArray(32)).size)
    }

    /** AES-GCM со счётчиком: повтор, пропуск, перестановка или подмена кадра — ошибка расшифровки. */
    @Test fun frameCipherRejectsReplayReorderAndTamper() {
        val key = Crypto.random(32)
        val enc = FrameCipher(key, true)
        val frames = (0 until 4).map { enc.process(byteArrayOf(it.toByte(), 1, 2, 3)) }
        // по порядку — читается
        val ok = FrameCipher(key, false)
        frames.forEachIndexed { i, f -> assertEquals(i.toByte(), ok.process(f)[0]) }
        // пропуск кадра 1
        val skip = FrameCipher(key, false); skip.process(frames[0])
        assertTrue(runCatching { skip.process(frames[2]) }.isFailure)
        // повтор кадра 0
        val rep = FrameCipher(key, false); rep.process(frames[0])
        assertTrue(runCatching { rep.process(frames[0]) }.isFailure)
        // один бит подменён
        val t = frames[0].copyOf(); t[1] = (t[1].toInt() xor 1).toByte()
        assertTrue(runCatching { FrameCipher(key, false).process(t) }.isFailure)
        // чужой ключ
        assertTrue(runCatching { FrameCipher(Crypto.random(32), false).process(frames[0]) }.isFailure)
    }
}
