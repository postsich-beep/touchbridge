package ua.touchbridge.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

class TcpConn(private val s: Socket) : Conn {
    init { s.tcpNoDelay = true; s.keepAlive = true }
    override val input: InputStream = s.getInputStream()
    override val output: OutputStream = s.getOutputStream()
    override val kind = "lan"
    override val address: String = (s.inetAddress?.hostAddress ?: "?") + ":" + s.port
    override fun close() { try { s.close() } catch (_: Exception) {} }
}

/**
 * Связь по Wi‑Fi в одной сети (или через точку доступа одного из телефонов).
 * Экран объявляет службу _touchbridge._tcp через mDNS (NSD), панель находит её без ввода адресов.
 */
object Lan {
    const val TYPE = "_touchbridge._tcp."
    const val ATTR_ID = "id"

    fun connect(host: String, port: Int, timeoutMs: Int = 3000): TcpConn {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), timeoutMs)
        return TcpConn(s)
    }

    /** Свои IPv4-адреса (для ручного подключения по IP). */
    fun myAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    } catch (_: Exception) { emptyList() }
}

/**
 * Пока управление идёт по Wi‑Fi, просим систему не усыплять радио: в режиме экономии пакеты приходят
 * пачками раз в ~100 мс, и курсор дёргается. На Android 10+ — режим низкой задержки (для приложения
 * на экране), иначе — «высокая производительность».
 */
class WifiBoost(private val ctx: Context, private val foreground: Boolean) {
    private var lock: WifiManager.WifiLock? = null

    @Suppress("DEPRECATION")
    fun on() {
        if (lock != null) return
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val mode = if (Build.VERSION.SDK_INT >= 29 && foreground) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            lock = wm.createWifiLock(mode, "touchbridge:link").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
    }

    fun off() {
        try { lock?.release() } catch (_: Exception) {}
        lock = null
    }
}

/** Объявление службы экрана в сети. */
class LanAdvertiser(ctx: Context) {
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    fun start(port: Int, id: String, name: String) {
        stop()
        val m = nsd ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "TB-" + id.take(8)
            serviceType = Lan.TYPE
            setPort(port)
            if (Build.VERSION.SDK_INT >= 21) {
                setAttribute(Lan.ATTR_ID, id)
                setAttribute("n", name.take(60))
            }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(s: NsdServiceInfo) {}
            override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) {}
        }
        listener = l
        try { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { listener = null }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        try { nsd?.unregisterService(l) } catch (_: Exception) {}
    }
}

/** Найденный в сети экран. */
class LanFound(val id: String, val name: String, val host: String, val port: Int)

/**
 * Поиск экранов в сети. NSD на старых Android умеет разрешать адрес только одной службы за раз,
 * поэтому найденные службы разрешаются по очереди.
 */
class LanScanner(private val ctx: Context, private val onFound: (LanFound) -> Unit) {
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var discovery: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var lock: WifiManager.MulticastLock? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun start() {
        val m = nsd ?: return
        stop()
        try {
            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            lock = wifi?.createMulticastLock("tb-nsd")?.apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) {}
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                main.post { queue.addLast(s); next() }
            }
        }
        discovery = l
        try { m.discoverServices(Lan.TYPE, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { discovery = null }
    }

    @Suppress("DEPRECATION")
    private fun next() {
        val m = nsd ?: return
        if (resolving || discovery == null) return
        val s = queue.removeFirstOrNull() ?: return
        resolving = true
        try {
            m.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    main.post { resolving = false; next() }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    val attrs = if (Build.VERSION.SDK_INT >= 21) info.attributes else emptyMap()
                    val id = attrs[Lan.ATTR_ID]?.let { String(it, Charsets.UTF_8) } ?: info.serviceName
                    val name = attrs["n"]?.let { String(it, Charsets.UTF_8) } ?: info.serviceName
                    main.post {
                        resolving = false
                        if (host != null && discovery != null) onFound(LanFound(id, name, host, info.port))
                        next()
                    }
                }
            })
        } catch (_: Exception) { resolving = false }
    }

    fun stop() {
        val l = discovery
        discovery = null
        queue.clear()
        resolving = false
        if (l != null) try { nsd?.stopServiceDiscovery(l) } catch (_: Exception) {}
        try { lock?.release() } catch (_: Exception) {}
        lock = null
    }
}
