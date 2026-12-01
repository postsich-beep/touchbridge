package ua.touchbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Ecdh
import ua.touchbridge.core.Greeting
import ua.touchbridge.core.Handshake
import ua.touchbridge.core.Hello
import ua.touchbridge.core.In
import ua.touchbridge.core.Link
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Пара Link после рукопожатия: «пульт» и «экран», всё, что пришло на экран, — в очереди. */
class LinkPair {
    val got = LinkedBlockingQueue<Pair<Int, ByteArray>>()
    val padGot = LinkedBlockingQueue<Pair<Int, ByteArray>>()
    @Volatile var screenClosed: String? = null
    val screenClosedLatch = CountDownLatch(1)
    val pad: Link
    val screen: Link

    init {
        val (padConn, scrConn) = PipeConn.pair()
        val padEc = Ecdh(); val scrEc = Ecdh()
        var sg: Greeting? = null
        val t = Thread { sg = Handshake.run(scrConn, Hello(P.ROLE_SCREEN, ByteArray(16) { 2 }, "S", 1, 33, scrEc.publicKey), scrEc) }
        t.start()
        val pg = Handshake.run(padConn, Hello(P.ROLE_PAD, ByteArray(16) { 1 }, "P", 1, 33, padEc.publicKey), padEc)
        t.join(5000)
        val g = sg!!
        screen = Link(scrConn, g.io, g.keys.screenToPad, g.keys.padToScreen, false, object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) { got.add(type to data) }
            override fun onClosed(link: Link, reason: String) { screenClosed = reason; screenClosedLatch.countDown() }
        })
        pad = Link(padConn, pg.io, pg.keys.padToScreen, pg.keys.screenToPad, true, object : Link.Listener {
            override fun onFrame(link: Link, type: Int, data: ByteArray) { padGot.add(type to data) }
            override fun onClosed(link: Link, reason: String) {}
        })
        screen.start(); pad.start()
    }

    fun next(q: LinkedBlockingQueue<Pair<Int, ByteArray>> = got, sec: Long = 5): Pair<Int, ByteArray>? {
        while (true) {
            val f = q.poll(sec, TimeUnit.SECONDS) ?: return null
            if (f.first != P.PONG) return f
        }
    }

    fun close() { pad.close("test"); screen.close("test") }

    /** Сырой CHUNK от «пульта» (как прислало бы чужое или испорченное устройство). */
    fun chunk(id: Int, flags: Int, total: Int = 0, type: Int = 0, body: ByteArray = ByteArray(0)) {
        val o = Out().u16(id).u8(flags)
        if (flags and 1 != 0) o.i32(total).u8(type)
        pad.send(P.CHUNK, o.raw(body).done())
    }
}

/** Большие кадры (значки, список приложений, мини-экран) режутся на части по 2 КБ и собираются обратно. */
class LinkBulkTest {
    /** Края разбиения: 0 байт, ровно часть, часть+1 и т. д. — каждый кадр собирается в точности, по порядку. */
    @Test fun bulkSizesAtChunkEdges() {
        val l = LinkPair()
        try {
            val sizes = listOf(0, 1, 2047, 2048, 2049, 4096, 4097, 100_000)
            val sent = sizes.mapIndexed { i, n -> ByteArray(n) { (it * 31 + i).toByte() } }
            sent.forEachIndexed { i, b -> l.pad.sendBulk(P.APPS + (i % 2), b) }
            sent.forEachIndexed { i, b ->
                val (type, data) = l.next() ?: throw AssertionError("кадр $i (${b.size} байт) не пришёл")
                assertEquals(P.APPS + (i % 2), type)
                assertArrayEquals(b, data)
            }
            assertEquals(0, l.pad.bulkBacklog())
        } finally { l.close() }
    }

    /** Управляющий кадр не ждёт, пока уйдёт картинка: он приходит раньше конца большого кадра. */
    @Test fun controlFramesOvertakeBulk() {
        val l = LinkPair()
        try {
            l.pad.sendBulk(P.PREVIEW_FRAME, ByteArray(300_000))
            l.pad.send(P.CLICK, Out().u8(1).done())
            val first = l.next()!!
            assertEquals(P.CLICK, first.first)
            assertEquals(P.PREVIEW_FRAME, l.next(sec = 10)!!.first)
        } finally { l.close() }
    }

    /** POINT (поставить курсор) схлопываются: важна последняя точка, и она всегда доходит. */
    @Test fun pointFramesKeepTheLast() {
        val l = LinkPair()
        try {
            repeat(200) { l.pad.send(P.POINT, Out().f32(it / 200f).f32(0.5f).done()) }
            l.pad.send(P.CLICK)
            var n = 0; var lastX = -1f
            while (true) {
                val (t, d) = l.next() ?: break
                if (t == P.CLICK) break
                assertEquals(P.POINT, t); n++
                val x = In(d).f32(); assertTrue(x > lastX); lastX = x
            }
            assertEquals(199 / 200f, lastX, 1e-6f)
            assertTrue(n in 1..200)
        } finally { l.close() }
    }

    /** Чужое устройство обещает кадр больше 8 МБ — связь закрывается сразу, память не выделяется. */
    @Test fun oversizedBulkClosesLink() {
        val l = LinkPair()
        l.chunk(5, 1, total = (8 shl 20) + 1, type = P.APPS)
        assertTrue(l.screenClosedLatch.await(3, TimeUnit.SECONDS))
        assertEquals("bad bulk", l.screenClosed)
        l.close()
    }

    /** Больше 4 недособранных кадров сразу — закрыть (иначе можно забить память обещаниями). */
    @Test fun tooManyOpenBulksCloseLink() {
        val l = LinkPair()
        for (id in 1..5) l.chunk(id, 1, total = 1000, type = P.APPS, body = ByteArray(10))
        assertTrue(l.screenClosedLatch.await(3, TimeUnit.SECONDS))
        assertEquals("too many bulks", l.screenClosed)
        l.close()
    }

    /** Часть без начала (поток id не открыт) — пропускается, связь живёт, следующий кадр доходит. */
    @Test fun orphanChunkIsIgnored() {
        val l = LinkPair()
        try {
            l.chunk(77, 2, body = ByteArray(100))
            l.pad.send(P.CLICK)
            assertEquals(P.CLICK, l.next()!!.first)
            assertEquals(null, l.screenClosed)
        } finally { l.close() }
    }

    /** Склейка MOVE не теряет движение даже при сотнях кадров подряд. */
    @Test fun manyMovesSumExactly() {
        val l = LinkPair()
        try {
            repeat(500) { l.pad.send(P.MOVE, Out().f32(0.5f).f32(-0.25f).done()) }
            l.pad.send(P.CLICK)
            var dx = 0.0; var dy = 0.0
            while (true) {
                val (t, d) = l.next()!!
                if (t == P.CLICK) break
                val r = In(d); dx += r.f32(); dy += r.f32()
            }
            assertEquals(250f, dx.toFloat(), 1e-3f); assertEquals(-125f, dy.toFloat(), 1e-3f)
        } finally { l.close() }
    }
}
