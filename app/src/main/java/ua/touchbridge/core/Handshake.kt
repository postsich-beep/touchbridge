package ua.touchbridge.core

import java.io.IOException
import java.util.Timer
import kotlin.concurrent.schedule

class VersionException(val peerVersion: Int) : IOException("protocol $peerVersion")

class Greeting(val io: PlainIo, val peer: Hello, val keys: SessionKeys)

/** Обмен HELLO и вывод ключей. Если за 10 с не уложились — соединение закрывается. */
object Handshake {
    fun run(conn: Conn, me: Hello, ecdh: Ecdh): Greeting {
        val isPad = me.role == P.ROLE_PAD
        val watchdog = Timer("tb-hs", true)
        var done = false
        watchdog.schedule(10_000) { if (!done) conn.close() }
        try {
            val io = PlainIo(conn)
            val mine = me.encode()
            io.write(P.HELLO, mine)
            val theirsBytes = io.read(P.HELLO)
            val theirs = Hello.decode(theirsBytes)
            if (theirs.version != P.VERSION) throw VersionException(theirs.version)
            if (theirs.role != (if (isPad) P.ROLE_SCREEN else P.ROLE_PAD)) throw IOException("role")
            val transcript = if (isPad) Crypto.sha256(mine, theirsBytes) else Crypto.sha256(theirsBytes, mine)
            val keys = SessionKeys(ecdh.shared(theirs.pubKey), transcript)
            done = true
            return Greeting(io, theirs, keys)
        } finally {
            done = true
            watchdog.cancel()
        }
    }
}
