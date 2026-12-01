package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Speke
import java.math.BigInteger

/** Сопряжение 1.2 (SPEKE): без офлайн-перебора кода, ключ пары под маской, подтверждение в обе стороны. */
class SpekeTest {
    private val tr = Crypto.random(32)

    private fun run(padCode: String, screenCode: String, transcript: ByteArray = tr): Triple<Speke, Speke, Boolean> {
        val pad = Speke(padCode, transcript)
        val scr = Speke(screenCode, transcript)
        assertTrue(scr.finish(pad.pub, iAmPad = false))
        assertTrue(pad.finish(scr.pub, iAmPad = true))
        return Triple(pad, scr, Crypto.eq(pad.padConfirm(), scr.padConfirm()))
    }

    @Test fun sameCodeAgrees() {
        val (pad, scr, ok) = run("042917", "042917")
        assertTrue(ok)
        assertTrue(Crypto.eq(pad.screenConfirm(), scr.screenConfirm()))
        val key = Crypto.random(32)
        val sent = Speke.xor(key, scr.keyMask())
        assertTrue("ключ не идёт открытым текстом", !Crypto.eq(sent, key))
        assertTrue(Crypto.eq(Speke.xor(sent, pad.keyMask()), key))
    }

    @Test fun wrongCodeDisagrees() {
        val (pad, scr, ok) = run("042917", "042918")
        assertTrue(!ok)
        assertTrue(!Crypto.eq(pad.screenConfirm(), scr.screenConfirm()))
        assertTrue(!Crypto.eq(pad.keyMask(), scr.keyMask()))
    }

    @Test fun boundToTranscript() {
        val pad = Speke("123456", Crypto.random(32))
        val scr = Speke("123456", Crypto.random(32))
        scr.finish(pad.pub, false); pad.finish(scr.pub, true)
        assertTrue("разные рукопожатия (подмена посередине) — не сходится", !Crypto.eq(pad.padConfirm(), scr.padConfirm()))
    }

    @Test fun freshEachTime() {
        val a = Speke("123456", tr)
        val b = Speke("123456", tr)
        assertTrue("одно и то же число дважды не уходит", !Crypto.eq(a.pub, b.pub))
        assertEquals(Speke.LEN, a.pub.size)
    }

    @Test fun rejectsBadPeerNumbers() {
        val s = Speke("123456", tr)
        assertTrue(!s.finish(ByteArray(Speke.LEN), true))                         // 0
        assertTrue(!s.finish(Speke.enc(BigInteger.ONE), true))                    // 1
        assertTrue(!s.finish(ByteArray(10), true))                                // длина
        assertTrue(!s.finish(ByteArray(Speke.LEN) { -1 }, true))                  // больше p
    }

    /**
     * Подменивший экран видит только g^x пульта и подтверждение на свою догадку. Проверить другой код,
     * не зная x, он не может: подтверждение для «соседних» кодов не вычисляется из того, что у него есть.
     * Здесь — что одна сессия даёт атакующему совпадение лишь для того кода, на который он поставил.
     */
    @Test fun attackerGetsOneGuessPerSession() {
        val real = "731905"
        val pad = Speke(real, tr)
        val guess = "000000"
        val mitm = Speke(guess, tr)
        mitm.finish(pad.pub, iAmPad = false)
        pad.finish(mitm.pub, iAmPad = true)
        assertTrue("догадка неверна — подтверждения не совпали", !Crypto.eq(pad.padConfirm(), mitm.padConfirm()))
    }

    @Test fun generatorDependsOnCode() {
        assertTrue(Speke.generator("123456", tr) != Speke.generator("123457", tr))
        assertTrue(Speke.valid(Speke.generator("000000", tr)))
    }
}
