package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Events
import ua.touchbridge.core.EventLog
import ua.touchbridge.core.Prefs

/**
 * Список «Ваши компьютеры» ([KnownHosts]) — один на процесс, в своих настройках «tb_hosts» (1.7). При первом
 * запуске 1.7 в него попадает последний компьютер прошлой версии (Prefs.compLastHost) — человек, который уже
 * подключал компьютер, видит его сразу.
 */
@SuppressLint("MissingPermission")
object HostsStore {
    @Volatile private var hosts: KnownHosts? = null
    @Volatile private var sp: SharedPreferences? = null

    fun get(ctx: Context): KnownHosts {
        hosts?.let { return it }
        synchronized(this) {
            hosts?.let { return it }
            val p = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            sp = p
            val text = p.getString(KEY, null)
            val k = if (text != null) KnownHosts(text) else KnownHosts().also { migrate(ctx, it); p.edit().putString(KEY, it.format()).apply() }
            hosts = k
            return k
        }
    }

    fun save() {
        val k = hosts ?: return
        sp?.edit()?.putString(KEY, k.format())?.apply()
    }

    /** Компьютер стал мышью: запомнить (имя, время, способ). */
    fun used(ctx: Context, addr: String, name: String?, link: String) {
        val k = get(ctx)
        val fresh = k.get(addr) == null
        if (k.touch(addr, name, link, System.currentTimeMillis(), bonded(ctx))) save()
        if (fresh) Events.log("hid", "computer remembered", "device" to name, "addr" to EventLog.mac(addr), "link" to link, "count" to k.all().size)
    }

    /** Адреса сопряжённых устройств заглавными; null — не узнать (Bluetooth выключен или нет разрешения). */
    fun bonded(ctx: Context): Set<String>? = try {
        val a = Bt.adapter(ctx)
        if (a == null || !a.isEnabled) null else a.bondedDevices?.map { it.address.uppercase() }?.toSet()
    } catch (_: Exception) { null }

    private fun migrate(ctx: Context, k: KnownHosts) {
        val last = Prefs(ctx).compLastHost
        val link = when {
            last.startsWith(HidLe.PREFIX) -> KnownHosts.LE
            last.startsWith(HidClassic.PREFIX) -> KnownHosts.CLASSIC
            else -> return
        }
        val addr = last.substringAfter(':')
        if (addr.isEmpty()) return
        val name = try { Bt.adapter(ctx)?.bondedDevices?.firstOrNull { it.address.equals(addr, ignoreCase = true) }?.let { Bt.deviceName(it) } } catch (_: Exception) { null }
        k.seed(addr, name, link)
        Events.log("hid", "computers migrated", "device" to name, "addr" to EventLog.mac(addr), "link" to link)
    }

    private const val FILE = "tb_hosts"
    private const val KEY = "list"
}
