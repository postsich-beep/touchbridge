package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Ecdh
import ua.touchbridge.core.Handshake
import ua.touchbridge.core.Hello
import ua.touchbridge.core.Link
import ua.touchbridge.core.P
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 1.1.10 (консилиум): экран говорит, почему прощается, — «отключили» и «другой пульт» пульт не отбивает. */
class ByeReasonTest {
    private fun pair(padL: Link.Listener): Pair<Link, Link> {
        val (padConn, scrConn) = PipeConn.pair()
        val scrEc = Ecdh(); val padEc = Ecdh()
        var sg: ua.touchbridge.core.Greeting? = null
        val t = Thread { sg = Handshake.run(scrConn, Hello(P.ROLE_SCREEN, ByteArray(16) { 2 }, "Redmi", 5, 33, scrEc.publicKey), scrEc) }
        t.start()
        val pg = Handshake.run(padConn, Hello(P.ROLE_PAD, ByteArray(16) { 1 }, "Galaxy", 5, 23, padEc.publicKey), padEc)
        t.join(3000)
        val quiet = object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) {}
            override fun onClosed(link: Link, reason: String) {}
        }
        val pad = Link(padConn, pg.io, pg.keys.padToScreen, pg.keys.screenToPad, isPad = true, listener = padL)
        val scr = Link(scrConn, sg!!.io, sg!!.keys.screenToPad, sg!!.keys.padToScreen, isPad = false, listener = quiet)
        return pad to scr
    }

    private fun closeReason(payload: ByteArray?): String? {
        val reason = arrayOfNulls<String>(1)
        val done = CountDownLatch(1)
        val (pad, scr) = pair(object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) {}
            override fun onClosed(link: Link, r: String) { reason[0] = r; done.countDown() }
        })
        pad.start(); scr.start()
        if (payload == null) scr.send(P.BYE) else scr.send(P.BYE, payload)
        assertTrue(done.await(3, TimeUnit.SECONDS))
        scr.close("test")
        return reason[0]
    }

    @Test fun byeCarriesItsReason() {
        assertEquals("bye:${P.BYE_USER}", closeReason(byteArrayOf(P.BYE_USER.toByte())))
        assertEquals("bye:${P.BYE_REPLACED}", closeReason(byteArrayOf(P.BYE_REPLACED.toByte())))
        assertEquals("bye:${P.BYE_RESTART}", closeReason(byteArrayOf(P.BYE_RESTART.toByte())))
        // старый экран (пустой BYE) — как раньше: пульт переподключится
        assertEquals("bye", closeReason(null))
    }
}
