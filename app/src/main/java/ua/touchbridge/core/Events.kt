package ua.touchbridge.core

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Журнал событий приложения (1.6) — см. [EventLog]. Хранится в файле приложения (переживает перезапуск
 * и сбой), выгружается одним файлом JSON через «Поделиться»: человек присылает его разработчику.
 *
 * Пишется из любого потока; в файл — отдельным потоком, при сбое — сразу ([now]).
 */
object Events {
    private val buf = EventLog()
    @Volatile private var file: File? = null
    @Volatile private var app: Context? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "events").apply { isDaemon = true } }
    /** Файл больше этого — переписываем последними событиями из памяти. */
    private const val FILE_MAX = 600_000L

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        val f = File(c.filesDir, "events.tsv")
        file = f
        // старые события (до перезапуска или сбоя) — в начало журнала; файл небольшой, читаем сразу
        try {
            if (f.exists()) {
                val old = f.readLines(Charsets.UTF_8).takeLast(EventLog.MAX).mapNotNull { EventLog.fromLine(it) }
                buf.addOld(old)
            }
        } catch (_: Exception) {}
    }

    /** Записать событие: категория (app, screen, perm, bt, hid, pad, screen-role, update, crash, ui), что случилось и подробности. */
    fun log(cat: String, msg: String, vararg data: Pair<String, Any?>) {
        val e = make(cat, msg, data)
        buf.add(e)
        io.execute { append(e) }
    }

    /** То же, но в файл — сразу, в этом потоке: процесс вот-вот умрёт (сбой). */
    fun now(cat: String, msg: String, vararg data: Pair<String, Any?>) {
        val e = make(cat, msg, data)
        buf.add(e)
        append(e)
    }

    private fun make(cat: String, msg: String, data: Array<out Pair<String, Any?>>): EventLog.E =
        EventLog.E(System.currentTimeMillis(), cat, EventLog.clip(msg),
            data.filter { it.second != null }.map { it.first to EventLog.clip(it.second.toString()) })

    @Synchronized private fun append(e: EventLog.E) {
        val f = file ?: return
        try {
            if (f.length() > FILE_MAX) {
                // переписать последними событиями из памяти — файл не растёт бесконечно
                f.writeText(buf.all().joinToString("\n", postfix = "\n") { EventLog.toLine(it) }, Charsets.UTF_8)
            } else f.appendText(EventLog.toLine(e) + "\n", Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    /** Очистить журнал (кнопка в настройках). */
    fun clear() {
        buf.clear()
        io.execute { synchronized(this) { try { file?.delete() } catch (_: Exception) {} } }
    }

    val count: Int get() = buf.size

    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Шапка выгрузки: приложение, телефон, язык, роль и состояние разрешений — без личных данных. */
    private fun head(ctx: Context): EventLog.Obj {
        val prefs = Prefs(ctx)
        val perms = EventLog.Obj()
        if (Build.VERSION.SDK_INT >= 31) {
            perms.put("nearby_connect", granted(ctx, Manifest.permission.BLUETOOTH_CONNECT))
            perms.put("nearby_scan", granted(ctx, Manifest.permission.BLUETOOTH_SCAN))
            perms.put("nearby_advertise", granted(ctx, Manifest.permission.BLUETOOTH_ADVERTISE))
        } else perms.put("location_for_bt", granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION))
        if (Build.VERSION.SDK_INT >= 33) perms.put("notifications", granted(ctx, Manifest.permission.POST_NOTIFICATIONS))
        perms.put("microphone", granted(ctx, Manifest.permission.RECORD_AUDIO))
        val a11y = try {
            val list = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            list.contains(ctx.packageName)
        } catch (_: Exception) { false }
        perms.put("accessibility_service", a11y)
        val bt = EventLog.Obj()
            .put("on", Bt.isOn(ctx))
            .put("le_advertiser", try { Bt.adapter(ctx)?.bluetoothLeAdvertiser != null } catch (_: Exception) { false })
            .put("computer_link", if (ua.touchbridge.pad.HidLink.useLe(ctx, prefs)) "le" else "classic")
        return EventLog.Obj()
            .put("format", "too-touch-log/1")
            .put("created", stamp(System.currentTimeMillis(), true))
            .put("app", EventLog.Obj()
                .put("name", "Too-Touch")
                .put("version", ua.touchbridge.BuildConfig.VERSION_NAME)
                .put("code", ua.touchbridge.BuildConfig.VERSION_CODE)
                .put("store", ua.touchbridge.BuildConfig.STORE))
            .put("device", EventLog.Obj()
                .put("maker", Build.MANUFACTURER)
                .put("model", Build.MODEL)
                .put("android", Build.VERSION.RELEASE)
                .put("sdk", Build.VERSION.SDK_INT))
            .put("language", L.lang)
            .put("role", prefs.role)
            .put("bluetooth", bt)
            .put("permissions", perms)
            .put("last_crash", prefs.crashText.ifEmpty { null })
            .put("events_count", buf.size)
    }

    private fun stamp(t: Long, zone: Boolean): String =
        SimpleDateFormat(if (zone) "yyyy-MM-dd'T'HH:mm:ssZ" else "yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(t))

    /** Файл выгрузки в кэше приложения (папка, которую отдаёт [ShareProvider]). Старые выгрузки удаляются. */
    fun exportFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, ShareProvider.DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "too-touch-log-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"
        val f = File(dir, name)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        f.writeText(buf.export(head(ctx)) { fmt.format(Date(it)) }, Charsets.UTF_8)
        return f
    }

    /** «Отправить журнал»: собрать файл JSON и открыть системное «Поделиться» (Telegram, почта, Диск…). */
    fun share(a: Activity) {
        log("app", "log shared")
        try {
            val f = exportFile(a)
            val uri = ShareProvider.uri(a, f)
            val send = Intent(Intent.ACTION_SEND)
                .setType("application/json")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Too-Touch " + ua.touchbridge.BuildConfig.VERSION_NAME + " — " + f.name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(f.name, uri)
            a.startActivity(Intent.createChooser(send, tr("Отправить журнал", "Надіслати журнал", "Send log"))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            log("app", "log share failed", "error" to e.javaClass.simpleName)
            ua.touchbridge.ui.Ui.toast(a, tr("Не удалось собрать журнал", "Не вдалося зібрати журнал", "Couldn't prepare the log"))
        }
    }
}
