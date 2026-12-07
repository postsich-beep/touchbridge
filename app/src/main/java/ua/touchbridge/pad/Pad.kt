package ua.touchbridge.pad

import android.bluetooth.BluetoothSocket
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import ua.touchbridge.BuildConfig
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Conn
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Ecdh
import ua.touchbridge.core.Field
import ua.touchbridge.core.Handshake
import ua.touchbridge.core.Hello
import ua.touchbridge.core.In
import ua.touchbridge.core.Lan
import ua.touchbridge.core.LanScanner
import ua.touchbridge.core.Link
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.SavedScreen
import ua.touchbridge.core.SessionKeys
import ua.touchbridge.core.Speke
import ua.touchbridge.core.Status
import ua.touchbridge.core.VersionException
import ua.touchbridge.core.Welcome
import ua.touchbridge.core.hex
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.core.unhex
import java.util.concurrent.CopyOnWriteArrayList

/** Куда подключаться: Bluetooth MAC или адрес в сети. */
class Target(val kind: String, val mac: String = "", val host: String = "", val port: Int = 0, val name: String = "", val expectId: String? = null)

/**
 * Сторона «Тач-панель»: подключение к экрану, вход или сопряжение по коду, автопереподключение,
 * состояние экрана (батарея, звук, поле ввода, приложения, мини-экран).
 */
object Pad {
    enum class St { IDLE, CONNECTING, NEED_CODE, CHECKING_CODE, CONNECTED, FAILED }
    enum class Ev { STATE, STATUS, FIELD, APPS, ICON, PREVIEW, CURSOR, TOAST, RTT }

    @Volatile var state = St.IDLE
        private set
    @Volatile var message: String? = null
        private set
    /** Сколько цифр в коде сопряжения — говорит экран (1.2: 6; старый экран: 3). */
    @Volatile var codeLen = 6
        private set
    @Volatile var screenName = ""
        private set
    /**
     * Сборка Too-Touch на экране (versionCode из рукопожатия; 0 — неизвестно). 1.8.1: экран старее
     * [FAST_FEED_SCREEN] листает «Ленту» с паузой — пульт просит обновить и его.
     */
    @Volatile var screenCode = 0
        private set
    /** Первая сборка, где шаг «Ленты» на экране уходит сразу (1.8.1: экран не читает себя перед свайпом). */
    const val FAST_FEED_SCREEN = 196
    @Volatile var screenId = ""
        private set
    @Volatile var kind = ""
        private set
    var welcome: Welcome? = null
        private set
    var status: Status? = null
        private set
    var field: Field = Field.NONE
        private set
    var apps: List<Pair<String, String>> = emptyList()
        private set
    val icons = HashMap<String, Bitmap>()
    var preview: Bitmap? = null
        private set
    var cursorNx = 0.5f
        private set
    var cursorNy = 0.5f
        private set
    var lastToast: String? = null
        private set
    val rtt: Int get() = link?.rttMs ?: -1

    private val main = Handler(Looper.getMainLooper())
    private val io: Handler by lazy { Handler(HandlerThread("tb-pad").apply { start() }.looper) }
    private val listeners = CopyOnWriteArrayList<(Ev) -> Unit>()
    @Volatile private var link: Link? = null
    private var keys: SessionKeys? = null
    private var target: Target? = null
    private var wanted = false
    private var backoff = 1000L
    @Volatile private var connecting: BluetoothSocket? = null
    @Volatile private var connectingConn: Conn? = null
    private var scanner: LanScanner? = null
    private lateinit var app: Context
    private lateinit var prefs: Prefs
    private var generation = 0
    private var wifiBoost: ua.touchbridge.core.WifiBoost? = null

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        prefs = Prefs(app)
        wifiBoost = ua.touchbridge.core.WifiBoost(app, foreground = true)
    }

    fun listen(l: (Ev) -> Unit) { listeners.add(l) }
    fun unlisten(l: (Ev) -> Unit) { listeners.remove(l) }
    private fun emit(e: Ev) = main.post { listeners.forEach { it(e) } }

    private fun setState(s: St, msg: String? = null) {
        // журнал (1.6): пульт ↔ экран — только смена состояния; код сопряжения сюда не попадает
        if (s != state || msg != message) ua.touchbridge.core.Events.log("pad", "state", "st" to s.name, "msg" to msg, "via" to link?.kind)
        state = s
        message = msg
        emit(Ev.STATE)
    }

    val isConnected: Boolean get() = state == St.CONNECTED && link?.isOpen == true

    fun send(type: Int, data: ByteArray = Link.EMPTY) {
        if (state == St.CONNECTED) link?.send(type, data)
    }

    // ------------------------------------------------------------------ подключение

    /** Подключиться к сохранённому экрану (по Bluetooth или сети — как получилось в прошлый раз). */
    fun connectSaved(sc: SavedScreen) {
        val list = ArrayList<Target>()
        val bt = if (sc.bt.isNotEmpty()) Target("bt", mac = sc.bt, name = sc.name, expectId = sc.id) else null
        val lan = if (sc.host.isNotEmpty() && sc.port > 0) Target("lan", host = sc.host, port = sc.port, name = sc.name, expectId = sc.id) else null
        if (sc.lastKind == "lan") { lan?.let { list.add(it) }; bt?.let { list.add(it) } }
        else { bt?.let { list.add(it) }; lan?.let { list.add(it) } }
        startTargets(list, sc.name, sc.id)
    }

    fun connect(t: Target) = startTargets(listOf(t), t.name, t.expectId)

    private var targets: List<Target> = emptyList()

    private fun startTargetsLogged(list: List<Target>) {
        ua.touchbridge.core.Events.log("pad", "connect", "targets" to list.joinToString(" ") { it.kind + (if (it.kind == "bt") " " + ua.touchbridge.core.EventLog.mac(it.mac) else "") })
    }

    private fun startTargets(list: List<Target>, name: String, id: String?) {
        startTargetsLogged(list)
        disconnectInternal()
        if (list.isEmpty()) { setState(St.FAILED, tr("Нет адреса экрана", "Немає адреси екрана", "No address for this screen")); return }
        wanted = true
        backoff = 1000L
        targets = list
        screenName = name
        screenId = id ?: ""
        val gen = ++generation
        if (id != null) watchLan(id)
        setState(St.CONNECTING)
        io.post { attemptAll(gen) }
    }

    /** Пока подключаемся к знакомому экрану, слушаем сеть: вдруг у него сменился IP. */
    private fun watchLan(id: String) {
        main.post {
            scanner?.stop()
            scanner = LanScanner(app) { f ->
                if (f.id == id) {
                    val sc = prefs.screens.firstOrNull { it.id == id } ?: return@LanScanner
                    if (sc.host != f.host || sc.port != f.port) {
                        sc.host = f.host; sc.port = f.port
                        prefs.saveScreen(sc)
                        targets = targets.filter { it.kind != "lan" } + Target("lan", host = f.host, port = f.port, name = sc.name, expectId = id)
                    }
                }
            }.also { it.start() }
        }
    }

    private fun stopScanner() = main.post { scanner?.stop(); scanner = null }

    private fun attemptAll(gen: Int) {
        var lastError: String? = null
        for (t in targets.toList()) {
            if (gen != generation) return
            // разные версии — дальше не пробуем, но и не висим в «Подключаюсь…»: ниже станет FAILED
            if (!wanted) break
            try {
                attempt(t, gen)
                return
            } catch (e: VersionException) {
                lastError = tr(
                    "Разные версии Too-Touch. Обновите приложение на обоих устройствах",
                    "Різні версії Too-Touch. Оновіть застосунок на обох пристроях",
                    "Different Too-Touch versions. Update the app on both devices",
                )
                wanted = false
            } catch (e: Exception) {
                lastError = humanError(e)
            }
        }
        if (gen != generation) return
        if (wanted) {
            setState(St.CONNECTING, tr("Экран не отвечает, пробую снова…", "Екран не відповідає, пробую знову…", "Screen not answering, retrying…"))
            val delay = backoff
            backoff = (backoff * 2).coerceAtMost(8000)
            io.postDelayed({ if (gen == generation && wanted) attemptAll(gen) }, delay)
        } else {
            setState(St.FAILED, lastError)
        }
    }

    private fun attempt(t: Target, gen: Int) {
        val conn: Conn = when (t.kind) {
            "bt" -> Bt.connect(app, t.mac) { connecting = it }
            else -> Lan.connect(t.host, t.port)
        }
        connecting = null
        connectingConn = conn
        if (gen != generation) { conn.close(); return }
        val ecdh = Ecdh()
        val me = Hello(P.ROLE_PAD, prefs.installId, Bt.myName(app), BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT, ecdh.publicKey)
        val g = try { Handshake.run(conn, me, ecdh) } catch (e: Exception) { conn.close(); throw e }
        val id = g.peer.id.hex()
        if (t.expectId != null && t.expectId.isNotEmpty() && t.expectId != id) { conn.close(); throw java.io.IOException("other screen") }
        connectingConn = null
        if (gen != generation) { conn.close(); return }
        screenId = id
        screenName = g.peer.name
        screenCode = g.peer.appVersion
        ua.touchbridge.core.Events.log("pad", "screen version", "code" to screenCode, "mine" to BuildConfig.VERSION_CODE)
        kind = conn.kind
        keys = g.keys
        val l = Link(conn, g.io, g.keys.padToScreen, g.keys.screenToPad, isPad = true, listener = listener)
        link = l
        currentTarget = t
        l.start()
        val saved = prefs.screens.firstOrNull { it.id == id }
        if (saved != null) l.send(P.AUTH, Out().bytes(g.keys.authPad(saved.key.unhex())).done())
        else l.send(P.PAIR_REQ)
    }

    private var currentTarget: Target? = null

    /** Идущее сопряжение SPEKE (1.2). */
    @Volatile private var speke: Speke? = null

    fun submitCode(code: String) {
        val k = keys ?: return
        setState(St.CHECKING_CODE)
        if (code.length >= 6) {
            // 1.2: SPEKE — код не уходит ни в каком виде, который можно перебрать офлайн (2048-битная
            // арифметика — не в главном потоке)
            io.post {
                val sp = Speke(code, k.transcript)
                speke = sp
                link?.send(P.PAIR_SPEKE_A, Out().bytes(sp.pub).done())
            }
        } else {
            // старый экран (код короче)
            speke = null
            link?.send(P.PAIR_CODE, Out().bytes(k.codeProof(code)).done())
        }
    }

    /** Понятная фраза вместо текста исключения (раньше на экран шёл сырой «read failed, socket might closed»). */
    private fun humanError(e: Exception): String {
        val m = (e.message ?: "").lowercase(java.util.Locale.ROOT)
        return when {
            e is VersionException -> tr("Версии приложения не совпадают — обновите оба устройства", "Версії застосунку не збігаються — оновіть обидва пристрої", "App versions differ — update both devices")
            "timeout" in m || "timed out" in m -> tr("Устройство не ответило. Откройте на нём Too-Touch → «Экран»", "Пристрій не відповів. Відкрийте на ньому Too-Touch → «Екран»", "The device didn't answer. Open Too-Touch → “Screen” on it")
            "refused" in m || "socket" in m || "read failed" in m || "connect" in m -> tr("Это не экран Too-Touch или он сейчас закрыт", "Це не екран Too-Touch або він зараз закритий", "This isn't a Too-Touch screen, or it is closed right now")
            else -> tr("Не удалось подключиться. Попробуйте ещё раз", "Не вдалося підключитися. Спробуйте ще раз", "Couldn't connect. Please try again")
        }
    }

    /** Отключиться по желанию пользователя (без автопереподключения). */
    fun disconnect() {
        disconnectInternal()
        setState(St.IDLE)
    }

    private fun disconnectInternal() {
        wifiBoost?.off()
        wanted = false
        generation++
        stopScanner()
        try { connecting?.close() } catch (_: Exception) {}
        connecting = null
        connectingConn?.close()
        connectingConn = null
        link?.let { it.send(P.BYE); val l = it; main.postDelayed({ l.close("user") }, 120) }
        link = null
        welcome = null
        status = null
        preview = null
        field = Field.NONE
    }

    /** Возобновить подключение к последнему экрану (приложение снова на экране). */
    fun resumeLast(): Boolean {
        if (state == St.CONNECTED || state == St.CONNECTING || state == St.NEED_CODE || state == St.CHECKING_CODE) return true
        val id = prefs.lastScreenId
        val sc = prefs.screens.firstOrNull { it.id == id } ?: prefs.screens.maxByOrNull { it.lastUsed } ?: return false
        connectSaved(sc)
        return true
    }

    // ------------------------------------------------------------------ кадры от экрана

    private val listener = object : Link.Listener {
        override fun onFrame(link: Link, type: Int, data: ByteArray) {
            if (link !== this@Pad.link) return
            when (type) {
                P.PREVIEW_FRAME -> {
                    val r = In(data); r.u16(); r.u16()
                    val jpeg = r.bytes()
                    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
                    main.post { preview = bmp; listeners.forEach { it(Ev.PREVIEW) } }
                }
                P.APP_ICON -> {
                    val r = In(data)
                    val pkg = r.str(256)
                    val png = r.bytes()
                    val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return
                    main.post { icons[pkg] = bmp; listeners.forEach { it(Ev.ICON) } }
                }
                P.PONG -> emit(Ev.RTT)
                else -> main.post { onMain(link, type, data) }
            }
        }

        override fun onClosed(link: Link, reason: String) {
            main.post {
                if (link !== this@Pad.link) return@post
                this@Pad.link = null
                wifiBoost?.off()
                welcome = null
                // экран сам отключил пульт или к нему подключился другой — не возвращаемся (иначе два пульта
                // выбивали бы друг друга по кругу, а «Отключить» на экране не работало бы)
                if (wanted && (reason == "bye:${P.BYE_USER}" || reason == "bye:${P.BYE_REPLACED}")) {
                    wanted = false
                    setState(St.FAILED, if (reason == "bye:${P.BYE_USER}")
                        tr("Экран отключил пульт", "Екран відключив пульт", "The screen disconnected the remote")
                    else tr("К экрану подключился другой пульт", "До екрана підключився інший пульт", "Another remote connected to the screen"))
                } else if (wanted && state != St.FAILED) {
                    setState(St.CONNECTING, tr("Связь потеряна, переподключаюсь…", "Зв'язок втрачено, перепідключаюся…", "Connection lost, reconnecting…"))
                    // в сети у экрана мог смениться адрес или порт — ищем его, пока переподключаемся
                    if (screenId.isNotEmpty()) watchLan(screenId)
                    val gen = generation
                    io.postDelayed({ if (gen == generation && wanted) attemptAll(gen) }, 800)
                } else if (state != St.FAILED) {
                    setState(St.IDLE)
                }
            }
        }
    }

    private fun onMain(l: Link, type: Int, data: ByteArray) {
        val r = In(data)
        when (type) {
            P.AUTH_RESULT -> {
                val ok = r.bool()
                val proof = r.bytes(64)
                val saved = prefs.screens.firstOrNull { it.id == screenId }
                val k = keys
                if (ok && saved != null && k != null && Crypto.eq(proof, k.authScreen(saved.key.unhex()))) {
                    onAuthed(saved)
                } else {
                    // экран нас забыл (или его переустановили) — нужно новое сопряжение
                    prefs.forgetScreen(screenId)
                    l.send(P.PAIR_REQ)
                }
            }
            P.PAIR_SHOWN -> { codeLen = if (r.has()) r.u8().coerceIn(3, 8) else 3; setState(St.NEED_CODE) }
            P.PAIR_SPEKE_B -> {
                val sp = speke ?: return
                if (!sp.finish(r.bytes(Speke.LEN), iAmPad = true)) { speke = null; setState(St.NEED_CODE, tr("Не удалось подключиться. Попробуйте ещё раз", "Не вдалося підключитися. Спробуйте ще раз", "Couldn't connect. Please try again")); return }
                l.send(P.PAIR_SPEKE_C, Out().bytes(sp.padConfirm()).done())
            }
            P.PAIR_RESULT -> {
                val res = r.u8()
                val msg = r.str(1024)
                when (res) {
                    0 -> {
                        var key = r.bytes(64)
                        val sp = speke
                        if (sp != null) {
                            speke = null
                            // экран тоже должен знать K (иначе это подмена) — и только тогда снимаем маску с ключа
                            val confirm = if (r.has()) r.bytes(64) else ByteArray(0)
                            if (!Crypto.eq(confirm, sp.screenConfirm())) {
                                wanted = false
                                setState(St.FAILED, tr("Не удалось подключиться. Попробуйте ещё раз", "Не вдалося підключитися. Спробуйте ще раз", "Couldn't connect. Please try again"))
                                l.close("pair")
                                return
                            }
                            key = Speke.xor(key, sp.keyMask())
                        }
                        val t = currentTarget
                        val sc = SavedScreen(screenId, screenName, key.hex())
                        fillAddress(sc, t, l)
                        prefs.saveScreen(sc)
                        onAuthed(sc)
                    }
                    // фразы — на языке пульта, а не экрана (на экране может стоять другой язык)
                    1 -> setState(St.NEED_CODE, if (r.has()) trf("Неверный код, осталось попыток: {0}", "Невірний код, залишилось спроб: {0}", "Wrong code, attempts left: {0}", r.u8()) else msg)
                    2 -> setState(St.NEED_CODE, tr("Неверный код. На экране новый код", "Невірний код. На екрані новий код", "Wrong code. A new code is on the screen"))
                    3 -> { wanted = false; setState(St.FAILED, tr(
                        "На экране откройте Too-Touch и нажмите «Подключить новый пульт»",
                        "На екрані відкрийте Too-Touch і натисніть «Підключити новий пульт»",
                        "On the screen device open Too-Touch and tap “Connect a new remote”",
                    )); l.close("closed") }
                    else -> { wanted = false; setState(St.FAILED, msg); l.close("closed") }
                }
            }
            P.WELCOME -> { welcome = Welcome.decode(data); emit(Ev.STATE) }
            P.STATUS -> { status = Status.decode(data); emit(Ev.STATUS) }
            P.FIELD_STATE -> { field = Field.decode(data); emit(Ev.FIELD) }
            P.APPS -> {
                val n = r.i32().coerceIn(0, 5000)
                val list = ArrayList<Pair<String, String>>(n)
                repeat(n) { list.add(r.str(256) to r.str(256)) }
                apps = list
                emit(Ev.APPS)
            }
            P.CURSOR -> { cursorNx = r.f32(); cursorNy = r.f32(); emit(Ev.CURSOR) }
            P.TOAST -> { lastToast = r.str(1024); emit(Ev.TOAST) }
            P.BYE -> l.close("bye")
        }
    }

    private fun fillAddress(sc: SavedScreen, t: Target?, l: Link) {
        if (l.kind == "bt") sc.bt = l.address
        else {
            val hp = l.address.split(':')
            if (hp.size == 2) { sc.host = hp[0]; sc.port = hp[1].toIntOrNull() ?: 0 }
        }
        if (t != null) {
            if (t.kind == "bt" && sc.bt.isEmpty()) sc.bt = t.mac
            if (t.kind == "lan" && sc.host.isEmpty()) { sc.host = t.host; sc.port = t.port }
        }
        sc.lastKind = l.kind
        sc.lastUsed = System.currentTimeMillis()
    }

    private fun onAuthed(sc: SavedScreen) {
        val l = link ?: return
        val fresh = prefs.screens.firstOrNull { it.id == sc.id } ?: sc
        fresh.name = screenName
        fillAddress(fresh, currentTarget, l)
        prefs.saveScreen(fresh)
        prefs.lastScreenId = fresh.id
        backoff = 1000L
        stopScanner()
        if (l.kind == "lan") wifiBoost?.on()
        setState(St.CONNECTED)
    }

    /** Снимок экрана больше не нужен (мини-экран выключили). */
    fun clearPreview() { preview = null }
}
