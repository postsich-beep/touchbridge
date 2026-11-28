package ua.touchbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Conn
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Ecdh
import ua.touchbridge.core.Field
import ua.touchbridge.core.Greeting
import ua.touchbridge.core.Handshake
import ua.touchbridge.core.Hello
import ua.touchbridge.core.In
import ua.touchbridge.core.Link
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.SessionKeys
import ua.touchbridge.core.Status
import ua.touchbridge.core.Welcome
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Труба в памяти: в отличие от PipedInputStream, не зависит от того, жив ли пишущий поток. */
class Pipe {
    private val q = LinkedBlockingQueue<Int>()
    @Volatile var closed = false
    val input = object : InputStream() {
        override fun read(): Int {
            while (true) {
                val v = q.poll(50, TimeUnit.MILLISECONDS)
                if (v != null) return v
                if (closed) return -1
            }
        }

        // как у сокета: ждём первый байт, остальное — сколько уже пришло
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val first = read()
            if (first < 0) return -1
            b[off] = first.toByte()
            var n = 1
            while (n < len) {
                val v = q.poll() ?: break
                b[off + n] = v.toByte()
                n++
            }
            return n
        }

        override fun available(): Int = q.size
    }
    val output = object : OutputStream() {
        override fun write(b: Int) { if (closed) throw java.io.IOException("closed"); q.add(b and 0xff) }
    }
}

/** Пара соединённых «сокетов» в памяти. */
class PipeConn(private val inPipe: Pipe, private val outPipe: Pipe, override val kind: String = "bt") : Conn {
    override val input: InputStream = inPipe.input
    override val output: OutputStream = outPipe.output
    override val address = "test"
    override fun close() { inPipe.closed = true; outPipe.closed = true }

    companion object {
        fun pair(): Pair<PipeConn, PipeConn> {
            val ab = Pipe(); val ba = Pipe()
            return PipeConn(ba, ab) to PipeConn(ab, ba)
        }
    }
}

class LinkTest {
    private fun greet(): Pair<Pair<PipeConn, Greeting>, Pair<PipeConn, Greeting>> {
        val (padConn, scrConn) = PipeConn.pair()
        val padEc = Ecdh(); val scrEc = Ecdh()
        var scrG: Greeting? = null
        val t = Thread {
            scrG = Handshake.run(scrConn, Hello(P.ROLE_SCREEN, ByteArray(16) { 2 }, "Redmi", 5, 33, scrEc.publicKey), scrEc)
        }
        t.start()
        val padG = Handshake.run(padConn, Hello(P.ROLE_PAD, ByteArray(16) { 1 }, "Galaxy", 5, 23, padEc.publicKey), padEc)
        t.join(5000)
        return (padConn to padG) to (scrConn to scrG!!)
    }

    @Test fun handshakeAgreesOnKeys() {
        val (pad, scr) = greet()
        assertEquals("Redmi", pad.second.peer.name)
        assertEquals("Galaxy", scr.second.peer.name)
        assertArrayEquals(pad.second.keys.padToScreen, scr.second.keys.padToScreen)
        assertArrayEquals(pad.second.keys.screenToPad, scr.second.keys.screenToPad)
        assertArrayEquals(pad.second.keys.transcript, scr.second.keys.transcript)
        // доказательство кода и входа совпадают только при одинаковых данных
        val key = Crypto.random(32)
        assertTrue(Crypto.eq(pad.second.keys.authPad(key), scr.second.keys.authPad(key)))
        assertTrue(Crypto.eq(pad.second.keys.codeProof("427"), scr.second.keys.codeProof("427")))
        assertTrue(!Crypto.eq(pad.second.keys.codeProof("427"), scr.second.keys.codeProof("428")))
    }

    @Test fun encryptedFramesFlowBothWays() {
        val (pad, scr) = greet()
        val got = LinkedBlockingQueue<Pair<Int, ByteArray>>()
        val padGot = LinkedBlockingQueue<Pair<Int, ByteArray>>()
        val closed = CountDownLatch(1)
        val screen = Link(scr.first, scr.second.io, scr.second.keys.screenToPad, scr.second.keys.padToScreen, false, object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) { got.add(type to data) }
            override fun onClosed(link: Link, reason: String) { println("screen closed: " + reason); closed.countDown() }
        })
        val padLink = Link(pad.first, pad.second.io, pad.second.keys.padToScreen, pad.second.keys.screenToPad, true, object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) { padGot.add(type to data) }
            override fun onClosed(link: Link, reason: String) { println("pad closed: " + reason) }
        })
        screen.start(); padLink.start()

        padLink.send(P.CLICK, Out().u8(1).done())
        repeat(20) { padLink.send(P.MOVE, Out().f32(1f).f32(-2f).done()) }
        padLink.send(P.TEXT_INSERT, Out().str("Привет, мир").bool(true).done())

        var dx = 0f; var dy = 0f
        var clicks = 0
        var text: String? = null
        val deadline = System.currentTimeMillis() + 5000
        while (text == null && System.currentTimeMillis() < deadline) {
            val (type, data) = got.poll(1, TimeUnit.SECONDS) ?: continue
            when (type) {
                P.CLICK -> clicks++
                P.MOVE -> { val r = In(data); dx += r.f32(); dy += r.f32() }
                P.TEXT_INSERT -> text = In(data).str()
            }
        }
        assertEquals(1, clicks)
        assertEquals(20f, dx, 0.001f)
        assertEquals(-40f, dy, 0.001f)
        assertEquals("Привет, мир", text)

        // большой кадр от экрана частями
        val big = ByteArray(50_000) { (it % 251).toByte() }
        screen.sendBulk(P.PREVIEW_FRAME, Out().u16(10).u16(20).bytes(big).done())
        screen.send(P.STATUS, Status(77, true, true, false, 40).encode())
        var preview: ByteArray? = null
        var status: Status? = null
        val d2 = System.currentTimeMillis() + 5000
        while ((preview == null || status == null) && System.currentTimeMillis() < d2) {
            val (type, data) = padGot.poll(1, TimeUnit.SECONDS) ?: continue
            when (type) {
                P.PREVIEW_FRAME -> { val r = In(data); r.u16(); r.u16(); preview = r.bytes() }
                P.STATUS -> status = Status.decode(data)
            }
        }
        assertArrayEquals(big, preview)
        assertEquals(77, status!!.battery)

        padLink.send(P.BYE)
        assertTrue(closed.await(3, TimeUnit.SECONDS))
    }

    @Test fun recordsRoundTrip() {
        val w = Welcome.decode(Welcome(1080, 2400, 2.75f, 33, P.CAP_GESTURES or P.CAP_STREAM, "Redmi Note").encode())
        assertEquals(2400, w.height); assertEquals("Redmi Note", w.name)
        val f = Field.decode(Field(true, "абв", 1, 2, "Сообщение").encode())
        assertEquals("абв", f.text); assertEquals(2, f.selEnd); assertEquals("Сообщение", f.hint)
        val h = Hello.decode(Hello(P.ROLE_PAD, ByteArray(16), "X", 7, 21, ByteArray(91) { 3 }).encode())
        assertEquals(91, h.pubKey.size)
        assertEquals(1, SessionKeys(ByteArray(32), ByteArray(32)).padToScreen.size / 32)
    }
}
