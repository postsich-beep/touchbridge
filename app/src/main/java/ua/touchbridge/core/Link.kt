package ua.touchbridge.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Сырое соединение: Bluetooth RFCOMM или TCP по Wi‑Fi. */
interface Conn {
    val input: InputStream
    val output: OutputStream
    /** "bt" или "lan". */
    val kind: String
    /** MAC для Bluetooth, host:port для Wi‑Fi. */
    val address: String
    fun close()
}

/** Открытые кадры рукопожатия: [u32 длина][u8 тип][данные]. */
class PlainIo(conn: Conn) {
    private val din = DataInputStream(BufferedInputStream(conn.input))
    private val dout = DataOutputStream(BufferedOutputStream(conn.output))
    val input: DataInputStream get() = din
    val output: DataOutputStream get() = dout

    fun write(type: Int, payload: ByteArray) {
        dout.writeInt(payload.size + 1)
        dout.writeByte(type)
        dout.write(payload)
        dout.flush()
    }

    fun read(expect: Int): ByteArray {
        val n = din.readInt()
        if (n < 1 || n > 8192) throw IOException("bad hello")
        val type = din.readUnsignedByte()
        val b = ByteArray(n - 1)
        din.readFully(b)
        if (type != expect) throw IOException("unexpected $type")
        return b
    }
}

/**
 * Зашифрованная связь после рукопожатия.
 *  · два потока: чтение и запись;
 *  · управляющие кадры (движение, клики) всегда идут раньше «тяжёлых» (картинка экрана, значки),
 *    тяжёлые режутся на части по 2 КБ — курсор не замирает, пока передаётся картинка;
 *  · несколько подряд MOVE склеиваются, если связь не успевает;
 *  · тач-панель шлёт PING раз в 2 с, тишина 9 с — разрыв.
 */
class Link(
    private val conn: Conn,
    private val io: PlainIo,
    txKey: ByteArray,
    rxKey: ByteArray,
    private val isPad: Boolean,
    private val listener: Listener,
) {
    interface Listener {
        fun onFrame(link: Link, type: Int, data: ByteArray)
        fun onClosed(link: Link, reason: String)
    }

    private class Frame(val type: Int, val data: ByteArray)

    val kind: String get() = conn.kind
    val address: String get() = conn.address

    private val tx = FrameCipher(txKey, true)
    private val rx = FrameCipher(rxKey, false)
    private val ctl = LinkedBlockingDeque<Frame>()
    private val bulk = ArrayDeque<ByteArray>() // готовые части (CHUNK) по очереди
    private val bulkLock = Any()
    private var nextStream = 1
    private val closed = AtomicBoolean(false)
    /** Монотонные часы: перевод времени в телефоне не должен ни рвать связь, ни прятать мёртвую. */
    private fun mono(): Long = System.nanoTime() / 1_000_000L
    @Volatile private var lastRx = mono()
    @Volatile var rttMs = -1
        private set
    private val assembling = HashMap<Int, Pair<Int, ByteArrayOutputStream>>()
    private val expected = HashMap<Int, Int>()

    fun start() {
        Thread({ readLoop() }, "tb-read").apply { isDaemon = true; start() }
        Thread({ writeLoop() }, "tb-write").apply { isDaemon = true; start() }
        Thread({ watchLoop() }, "tb-watch").apply { isDaemon = true; start() }
    }

    /**
     * Сторож тишины отдельно от записи: поток записи может надолго застрять в отправке картинки
     * или в самом сокете, а связь при этом уже пропала. 9 с без единого кадра — закрываем.
     */
    private fun watchLoop() {
        while (!closed.get()) {
            try { Thread.sleep(1000) } catch (_: InterruptedException) { return }
            if (mono() - lastRx > TIMEOUT_MS) { close("timeout"); return }
        }
    }

    val isOpen: Boolean get() = !closed.get()

    fun send(type: Int, data: ByteArray = EMPTY) {
        if (!closed.get()) ctl.offer(Frame(type, data))
    }

    /** Большой кадр (картинка, значок, список приложений): уходит частями в паузах между управляющими. */
    fun sendBulk(type: Int, data: ByteArray) {
        if (closed.get()) return
        synchronized(bulkLock) {
            if (bulk.size > 400) return // связь не успевает — лишнее выбрасываем
            val id = nextStream
            nextStream = if (nextStream >= 0xFFFF) 1 else nextStream + 1
            var off = 0
            var first = true
            do {
                val n = minOf(CHUNK_SIZE, data.size - off)
                val last = off + n >= data.size
                val o = Out().u16(id).u8((if (first) 1 else 0) or (if (last) 2 else 0))
                if (first) o.i32(data.size).u8(type)
                o.raw(data.copyOfRange(off, off + n))
                bulk.addLast(o.done())
                off += n
                first = false
            } while (off < data.size)
        }
        ctl.offer(WAKE)
    }

    fun bulkBacklog(): Int = synchronized(bulkLock) { bulk.size }

    fun close(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        try { conn.close() } catch (_: Exception) {}
        ctl.offer(WAKE)
        listener.onClosed(this, reason)
    }

    private fun writeLoop() {
        val out = io.output
        var lastPing = 0L
        try {
            while (!closed.get()) {
                var f = ctl.poll()
                if (f == null) {
                    val chunk = synchronized(bulkLock) { bulk.removeFirstOrNull() }
                    if (chunk != null) {
                        writeFrame(out, P.CHUNK, chunk)
                        continue
                    }
                    f = ctl.poll(250, TimeUnit.MILLISECONDS)
                }
                val now = mono()
                // раз в секунду (было 2 с): связь не засыпает (Bluetooth уходит в экономный режим после нескольких
                // секунд тишины — первое нажатие после паузы шло бы с задержкой), и задержка связи в журнале свежее
                if (isPad && now - lastPing > PING_MS) {
                    lastPing = now
                    writeFrame(out, P.PING, Out().i64(now).done())
                }
                if (now - lastRx > TIMEOUT_MS) { close("timeout"); break }
                if (f == null || f === WAKE) continue
                if (f.type == P.MOVE) f = mergeMoves(f)
                else if (f.type == P.POINT) while (ctl.peekFirst()?.type == P.POINT) f = ctl.pollFirst() ?: break
                writeFrame(out, f.type, f.data)
            }
        } catch (e: Exception) {
            close(e.message ?: "write")
        }
    }

    private fun mergeMoves(first: Frame): Frame {
        var dx = 0f
        var dy = 0f
        In(first.data).let { dx += it.f32(); dy += it.f32() }
        var merged = false
        while (true) {
            val next = ctl.peekFirst() ?: break
            if (next.type != P.MOVE) break
            ctl.pollFirst()
            In(next.data).let { dx += it.f32(); dy += it.f32() }
            merged = true
        }
        return if (merged) Frame(P.MOVE, Out().f32(dx).f32(dy).done()) else first
    }

    private fun writeFrame(out: DataOutputStream, type: Int, data: ByteArray) {
        val plain = ByteArray(data.size + 1)
        plain[0] = type.toByte()
        System.arraycopy(data, 0, plain, 1, data.size)
        val ct = tx.process(plain)
        out.writeInt(ct.size)
        out.write(ct)
        out.flush()
    }

    private fun readLoop() {
        val din = io.input
        try {
            while (!closed.get()) {
                val n = din.readInt()
                if (n < 17 || n > MAX_FRAME) throw IOException("bad frame $n")
                val ct = ByteArray(n)
                din.readFully(ct)
                val plain = rx.process(ct)
                lastRx = mono()
                val type = plain[0].toInt() and 0xff
                val data = plain.copyOfRange(1, plain.size)
                when (type) {
                    P.PING -> send(P.PONG, data)
                    P.PONG -> { rttMs = (mono() - In(data).i64()).toInt().coerceIn(0, 99999); listener.onFrame(this, type, data) }
                    P.CHUNK -> assemble(data)
                    P.BYE -> { close(if (data.isNotEmpty()) "bye:" + (data[0].toInt() and 0xff) else "bye"); return }
                    else -> listener.onFrame(this, type, data)
                }
            }
        } catch (e: Exception) {
            close(e.message ?: "read")
        }
    }

    private fun assemble(data: ByteArray) {
        val r = In(data)
        val id = r.u16()
        val flags = r.u8()
        if (flags and 1 != 0) {
            val total = r.i32()
            val type = r.u8()
            if (total < 0 || total > MAX_FRAME) throw IOException("bad bulk")
            // не больше нескольких сборок сразу и без заранее выделенных мегабайт: чужое устройство не должно
            // уметь съесть память обещаниями больших кадров
            if (assembling.size >= MAX_ASSEMBLING && !assembling.containsKey(id)) throw IOException("too many bulks")
            assembling[id] = type to ByteArrayOutputStream(minOf(total, 64 * 1024))
            expected[id] = total
        }
        val cur = assembling[id] ?: return
        val rest = data.size - (if (flags and 1 != 0) 8 else 3)
        // 1.2: части не могут прислать больше объявленного — иначе поток без последней части рос бы без предела
        val total = expected[id] ?: return
        if (cur.second.size() + rest > total) throw IOException("bulk overflow")
        cur.second.write(r.raw(rest))
        if (flags and 2 != 0) {
            assembling.remove(id)
            expected.remove(id)
            if (cur.second.size() != total) throw IOException("bulk size")
            listener.onFrame(this, cur.first, cur.second.toByteArray())
        }
    }

    companion object {
        val EMPTY = ByteArray(0)
        private val WAKE = Frame(-1, EMPTY)
        private const val CHUNK_SIZE = 2048
        private const val MAX_FRAME = 8 shl 20
        private const val MAX_ASSEMBLING = 4
        private const val TIMEOUT_MS = 9000L
        /** Пульт спрашивает «жив?» так часто. */
        private const val PING_MS = 1000L
    }
}
