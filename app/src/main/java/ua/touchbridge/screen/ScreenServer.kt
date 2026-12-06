package ua.touchbridge.screen

import android.annotation.SuppressLint
import android.bluetooth.BluetoothServerSocket
import android.os.Build
import android.os.Handler
import android.os.Looper
import ua.touchbridge.BuildConfig
import ua.touchbridge.core.Bt
import ua.touchbridge.core.BtConn
import ua.touchbridge.core.Conn
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Speke
import ua.touchbridge.core.Ecdh
import ua.touchbridge.core.Greeting
import ua.touchbridge.core.Handshake
import ua.touchbridge.core.Hello
import ua.touchbridge.core.In
import ua.touchbridge.core.LanAdvertiser
import ua.touchbridge.core.Link
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.SavedPad
import ua.touchbridge.core.TcpConn
import ua.touchbridge.core.hex
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.core.unhex
import java.net.ServerSocket

/**
 * Сервер стороны «Экран»: слушает Bluetooth и Wi‑Fi, проводит рукопожатие, сопряжение по коду,
 * передаёт команды службе. Одновременно управляет одна тач-панель — последняя подключившаяся.
 */
class ScreenServer(private val svc: ControlService) {
    private val prefs = Prefs(svc)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var btSocket: BluetoothServerSocket? = null
    @Volatile private var lanSocket: ServerSocket? = null
    private var advertiser: LanAdvertiser? = null
    @Volatile var active: Session? = null
        private set

    fun start() {
        if (running) return
        running = true
        Thread({ btLoop() }, "tb-bt-accept").apply { isDaemon = true; start() }
        if (prefs.lanEnabled) Thread({ lanLoop() }, "tb-lan-accept").apply { isDaemon = true; start() }
        publish()
    }

    fun stop() {
        running = false
        try { btSocket?.close() } catch (_: Exception) {}
        try { lanSocket?.close() } catch (_: Exception) {}
        advertiser?.stop()
        active?.link?.send(P.BYE, byteArrayOf(P.BYE_RESTART.toByte()))
        active?.link?.close("stop")
        if (active != null) { active = null; svc.onDisconnected() }
        ScreenHub.set(ScreenHub.Snap(ScreenHub.St.WAITING, note = tr("Служба остановлена", "Службу зупинено", "Service stopped")))
    }

    /** Bluetooth включили или выдали разрешение — перезапустить ожидание. */
    fun kickBluetooth() { try { btSocket?.close() } catch (_: Exception) {} }

    fun disconnect() {
        active?.let { it.link.send(P.BYE, byteArrayOf(P.BYE_USER.toByte())); main.postDelayed({ it.link.close("user") }, 150) }
    }

    /** Журнал (1.6): состояние экрана — только смена; сам код не пишем. */
    private var lastLogged = ""

    private fun publish() {
        val a = active
        val code = pending?.code
        val st = when { a != null -> "connected"; code != null -> "pairing"; else -> "waiting" }
        val line = st + "|" + (a?.link?.kind ?: "") + "|" + (btSocket != null) + "|" + ((lanSocket?.localPort ?: 0) > 0)
        if (line != lastLogged) {
            lastLogged = line
            ua.touchbridge.core.Events.log("screen-role", "state", "st" to st, "via" to (a?.link?.kind ?: ""),
                "bt_listening" to (btSocket != null), "lan_listening" to ((lanSocket?.localPort ?: 0) > 0))
        }
        ScreenHub.set(
            ScreenHub.Snap(
                state = when {
                    a != null -> ScreenHub.St.CONNECTED
                    code != null -> ScreenHub.St.PAIRING
                    else -> ScreenHub.St.WAITING
                },
                padName = a?.padName ?: pending?.padName ?: "",
                kind = a?.link?.kind ?: "",
                code = code,
                btListening = btSocket != null,
                lanPort = lanSocket?.localPort ?: 0,
            ),
        )
    }

    @SuppressLint("MissingPermission")
    private fun btLoop() {
        while (running) {
            if (!Bt.isOn(svc) || !Bt.hasPermissions(svc, forScan = false, forAdvertise = false)) {
                sleep(3000); continue
            }
            val ss = try { Bt.listen(svc) } catch (_: Exception) { null }
            if (ss == null) { sleep(3000); continue }
            btSocket = ss
            publish()
            try {
                while (running) {
                    val s = ss.accept() ?: break
                    accepted(BtConn(s))
                }
            } catch (_: Exception) {
            } finally {
                try { ss.close() } catch (_: Exception) {}
                btSocket = null
                publish()
            }
            if (running) sleep(1000)
        }
    }

    private fun lanLoop() {
        while (running) {
            // сначала прежний порт: пульт переподключается по сохранённому адресу (после перезапуска службы)
            val ss = (if (prefs.lanPort > 0) try { ServerSocket(prefs.lanPort) } catch (_: Exception) { null } else null)
                ?: try { ServerSocket(0) } catch (_: Exception) { null }
            if (ss != null) prefs.lanPort = ss.localPort
            if (ss == null) { sleep(5000); continue }
            lanSocket = ss
            val adv = LanAdvertiser(svc)
            advertiser = adv
            adv.start(ss.localPort, prefs.installId.hex(), Bt.myName(svc))
            publish()
            try {
                while (running) accepted(TcpConn(ss.accept()))
            } catch (_: Exception) {
            } finally {
                adv.stop()
                try { ss.close() } catch (_: Exception) {}
                lanSocket = null
            }
            if (running) sleep(2000)
        }
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (_: InterruptedException) {}

    private fun accepted(conn: Conn) {
        Thread({
            try {
                val ecdh = Ecdh()
                val me = Hello(P.ROLE_SCREEN, prefs.installId, Bt.myName(svc), BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT, ecdh.publicKey)
                val g = Handshake.run(conn, me, ecdh)
                val s = Session(conn, g)
                s.start()
            } catch (_: Exception) {
                conn.close()
            }
        }, "tb-handshake").apply { isDaemon = true; start() }
    }

    /** Ожидающее сопряжение: показанный код и сколько попыток осталось. */
    private class Pending(val session: Session, val code: String, val padName: String, var attempts: Int = 3) {
        /** Идущий обмен SPEKE (между PAIR_SPEKE_A и PAIR_SPEKE_C). */
        var speke: Speke? = null
    }
    @Volatile private var pending: Pending? = null

    inner class Session(conn: Conn, val g: Greeting) : Link.Listener {
        val link = Link(conn, g.io, g.keys.screenToPad, g.keys.padToScreen, isPad = false, listener = this)
        val padId: String = g.peer.id.hex()
        val padName: String = g.peer.name
        val padSdk: Int = g.peer.sdk
        @Volatile var authed = false

        fun start() { link.start() }

        override fun onFrame(link: Link, type: Int, data: ByteArray) {
            if (!authed) { main.post { preAuth(type, data) }; return }
            if (active === this) svc.lastRxAt = android.os.SystemClock.uptimeMillis()
            if (type == P.PONG || type == P.PING) return
            main.post { if (active === this) svc.handle(this, type, data) }
        }

        private fun preAuth(type: Int, data: ByteArray) {
            try {
                when (type) {
                    P.AUTH -> {
                        val proof = In(data).bytes(64)
                        val known = prefs.pads.firstOrNull { it.id == padId }
                        if (known != null && Crypto.eq(proof, g.keys.authPad(known.key.unhex()))) {
                            link.send(P.AUTH_RESULT, Out().bool(true).bytes(g.keys.authScreen(known.key.unhex())).done())
                            prefs.savePad(known.copy(name = padName, lastUsed = System.currentTimeMillis()))
                            becomeActive()
                        } else {
                            link.send(P.AUTH_RESULT, Out().bool(false).bytes(ByteArray(0)).done())
                        }
                    }
                    P.PAIR_REQ -> {
                        if (!ScreenHub.pairingOpen && prefs.pads.isNotEmpty()) {
                            link.send(P.PAIR_RESULT, Out().u8(RESULT_CLOSED).str(tr(
                                "На экране откройте Too-Touch и нажмите «Подключить новый пульт»",
                                "На екрані відкрийте Too-Touch і натисніть «Підключити новий пульт»",
                                "On the screen device open Too-Touch and tap “Connect a new remote”",
                            )).done())
                            return
                        }
                        val code = Crypto.code()
                        pending?.let { if (it.session !== this) it.session.link.close("replaced") }
                        pending = Pending(this, code, padName)
                        svc.overlay.showCode(code, padName)
                        // длина кода — чтобы пульт показал столько клеток (старый пульт без неё ждёт 3)
                        link.send(P.PAIR_SHOWN, Out().u8(Crypto.CODE_LEN).done())
                        publish()
                    }
                    // 1.2: старое доказательство кода (HMAC) больше не принимаем — его можно было перебрать офлайн
                    P.PAIR_CODE -> {
                        val p = pending
                        if (p == null || p.session !== this) return
                        wrongCode(p)
                    }
                    // 1.2, SPEKE: пульт прислал g^x — отвечаем своим g^y; ключ — только после подтверждения пульта
                    P.PAIR_SPEKE_A -> {
                        val p = pending
                        if (p == null || p.session !== this) return
                        val sp = Speke(p.code, g.keys.transcript)
                        if (!sp.finish(In(data).bytes(Speke.LEN), iAmPad = false)) { wrongCode(p); return }
                        p.speke = sp
                        link.send(P.PAIR_SPEKE_B, Out().bytes(sp.pub).done())
                    }
                    P.PAIR_SPEKE_C -> {
                        val p = pending
                        if (p == null || p.session !== this) return
                        val sp = p.speke ?: return
                        p.speke = null
                        if (Crypto.eq(In(data).bytes(64), sp.padConfirm())) {
                            val key = Crypto.random(32)
                            prefs.savePad(SavedPad(padId, padName, key.hex(), System.currentTimeMillis()))
                            link.send(P.PAIR_RESULT, Out().u8(RESULT_OK).str("").bytes(Speke.xor(key, sp.keyMask())).bytes(sp.screenConfirm()).done())
                            pending = null
                            svc.overlay.hideCode()
                            becomeActive()
                        } else wrongCode(p)
                    }
                }
            } catch (_: Exception) {
                link.close("bad frame")
            }
        }

        /** Неверный код: минус попытка; попытки кончились — новый код на экране. */
        private fun wrongCode(p: Pending) {
            p.attempts--
            if (p.attempts > 0) {
                link.send(P.PAIR_RESULT, Out().u8(RESULT_WRONG).str(trf("Неверный код, осталось попыток: {0}", "Невірний код, залишилось спроб: {0}", "Wrong code, attempts left: {0}", p.attempts)).u8(p.attempts).done())
            } else {
                val code = Crypto.code()
                pending = Pending(this, code, padName)
                svc.overlay.showCode(code, padName)
                link.send(P.PAIR_RESULT, Out().u8(RESULT_NEW_CODE).str(tr(
                    "Неверный код. На экране новый код",
                    "Невірний код. На екрані новий код",
                    "Wrong code. A new code is on the screen",
                )).done())
                publish()
            }
        }

        private fun becomeActive() {
            authed = true
            val old = active
            active = this
            if (old != null && old !== this) {
                // прежняя панель уходит: всё, что она держала (палец, «×2», мини-экран), отпускаем
                svc.onDisconnected()
                old.link.send(P.BYE, byteArrayOf(P.BYE_REPLACED.toByte())); main.postDelayed({ old.link.close("replaced") }, 200)
            }
            svc.onConnected(this)
            publish()
        }

        override fun onClosed(link: Link, reason: String) {
            ua.touchbridge.core.Events.log("screen-role", "closed", "reason" to reason, "via" to link.kind)
            main.post {
                if (pending?.session === this) { pending = null; svc.overlay.hideCode() }
                if (active === this) {
                    active = null
                    svc.onDisconnected()
                }
                publish()
            }
        }
    }

    companion object {
        const val RESULT_OK = 0
        const val RESULT_WRONG = 1
        const val RESULT_NEW_CODE = 2
        const val RESULT_CLOSED = 3
    }
}
