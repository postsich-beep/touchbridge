package ua.touchbridge.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import ua.touchbridge.BuildConfig
import ua.touchbridge.R
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.hex
import ua.touchbridge.core.tr
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Обновления из релизов GitHub: приложение само узнаёт о новой версии, скачивает APK и ставит его
 * поверх старой, настройки сохраняются. На Android 12+ после первого такого обновления следующие
 * могут ставиться без подтверждения (приложение становится «установщиком» самого себя).
 */
object Updater {
    class Info(val code: Int, val name: String, val apk: String, val size: Long, val sha256: String, val notes: String)

    private val main = Handler(Looper.getMainLooper())
    @Volatile var busy = false
        private set

    val enabled: Boolean get() = BuildConfig.UPDATE_REPO.isNotEmpty()

    private fun url(file: String) = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest/download/$file"

    private fun parse(s: String): Info? = try {
        val o = JSONObject(s)
        Info(o.getInt("versionCode"), o.optString("versionName"), o.optString("apk", "touchbridge.apk"),
            o.optLong("size"), o.optString("sha256"), o.optString("notes"))
    } catch (_: Exception) { null }

    /** Последняя известная новая версия (без сети). */
    fun known(ctx: Context): Info? = parse(Prefs(ctx).lastUpdateJson)?.takeIf { it.code > BuildConfig.VERSION_CODE }

    private fun open(u: String, timeout: Int): HttpURLConnection {
        var link = u
        repeat(5) {
            val c = URL(link).openConnection() as HttpURLConnection
            c.connectTimeout = timeout
            c.readTimeout = timeout
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "TouchBridge/" + BuildConfig.VERSION_NAME)
            val code = c.responseCode
            if (code in 300..399) {
                link = c.getHeaderField("Location") ?: throw IOException("redirect")
                c.disconnect()
            } else return c
        }
        throw IOException("too many redirects")
    }

    /** Проверить новую версию. cb вызывается в главном потоке: Info — есть новая, null — нет или ошибка. */
    fun check(ctx: Context, cb: (Info?) -> Unit) {
        if (!enabled) { cb(null); return }
        val app = ctx.applicationContext
        Thread {
            val res = try {
                val c = open(url("version.json"), 15000)
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                val txt = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                c.disconnect()
                val p = Prefs(app)
                p.lastUpdateCheck = System.currentTimeMillis()
                p.lastUpdateJson = txt
                parse(txt)?.takeIf { it.code > BuildConfig.VERSION_CODE }.also {
                    ua.touchbridge.core.Events.log("update", "check", "found" to (it?.name ?: "none"))
                }
            } catch (e: Exception) { ua.touchbridge.core.Events.log("update", "check failed", "error" to (e.message ?: e.javaClass.simpleName)); null }
            main.post { cb(res) }
        }.start()
    }

    /**
     * Скачать и поставить. progress — проценты, done — текст ошибки или null. safe — можно ли ставить прямо
     * сейчас (проверяется ещё раз после загрузки: пока качали, к экрану мог подключиться пульт; установка
     * остановила бы службу посреди работы). Нельзя — файл остаётся, поставим в следующий раз.
     */
    fun downloadAndInstall(ctx: Context, info: Info, progress: (Int) -> Unit, safe: () -> Boolean = { true }, done: (String?) -> Unit) {
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        Thread {
            ua.touchbridge.core.Events.log("update", "download", "version" to info.name)
            val err = try {
                val f = download(app, info) { p -> main.post { progress(p) } }
                if (safe()) { ua.touchbridge.core.Events.log("update", "install", "version" to info.name); install(app, f) } else ready = info
                null
            } catch (e: Exception) {
                ua.touchbridge.core.Events.log("update", "failed", "error" to (e.message ?: e.javaClass.simpleName))
                e.message ?: tr("Ошибка обновления", "Помилка оновлення", "Update failed")
            } finally { busy = false }
            main.post { done(err) }
        }.start()
    }

    private fun download(ctx: Context, info: Info, progress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "upd").apply { mkdirs() }
        val f = File(dir, "touchbridge.apk")
        if (f.exists() && ready(ctx, f, info)) return f
        val tmp = File(dir, "touchbridge.part")
        val c = open(url(info.apk), 30000)
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        val total = c.contentLength.toLong().takeIf { it > 0 } ?: info.size
        var got = 0L
        var last = -1
        c.inputStream.use { inp ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    val p = if (total > 0) (got * 100 / total).toInt() else -1
                    if (p != last) { last = p; progress(p) }
                }
            }
        }
        c.disconnect()
        f.delete()
        if (!tmp.renameTo(f)) throw IOException("rename")
        if (!ready(ctx, f, info)) { f.delete(); throw IOException(tr("Файл обновления повреждён", "Файл оновлення пошкоджено", "Update file is corrupted")) }
        return f
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().hex()
    }

    @Suppress("DEPRECATION")
    private fun ready(ctx: Context, f: File, info: Info): Boolean {
        if (info.sha256.isNotEmpty() && !sha256(f).equals(info.sha256, true)) return false
        val pi = ctx.packageManager.getPackageArchiveInfo(f.path, 0) ?: return false
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        return pi.packageName == ctx.packageName && code > BuildConfig.VERSION_CODE
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName), flags)
            s.commit(pi.intentSender)
        }
    }

    /** Пора ли снова спрашивать GitHub (не чаще раза в час). */
    fun due(ctx: Context): Boolean {
        val p = Prefs(ctx)
        return enabled && p.autoUpdate && !busy && System.currentTimeMillis() - p.lastUpdateCheck > CHECK_EVERY_MS
    }

    /** Для экрана (служба): если связи сейчас нет — проверить, скачать и поставить (если её всё ещё нет). */
    fun backgroundCheck(ctx: Context, safe: () -> Boolean) {
        if (!safe()) return
        val waiting = ready
        if (waiting != null) { ready = null; downloadAndInstall(ctx, waiting, {}, safe) {}; return }
        if (!due(ctx)) return
        check(ctx) { info -> if (info != null && safe()) downloadAndInstall(ctx, info, {}, safe) {} }
    }

    @Volatile private var ready: Info? = null

    /** Для тач-панели: тихо скачать новую версию, пока пультом пользуются. Ставится в installIfReady. */
    fun prefetch(ctx: Context) {
        if (!due(ctx) && known(ctx) == null) return
        val app = ctx.applicationContext
        val go: (Info?) -> Unit = { info ->
            // по одной загрузке за раз: две сразу писали бы в один и тот же файл
            if (info != null && !busy) {
                busy = true
                Thread {
                    try { download(app, info) {}; ready = info } catch (_: Exception) {} finally { busy = false }
                }.start()
            }
        }
        if (due(ctx)) check(ctx, go) else go(known(ctx))
    }

    /** Поставить скачанное обновление (пульт свернули — перезапуск приложения никому не мешает). */
    fun installIfReady(ctx: Context) {
        val info = ready ?: return
        ready = null
        downloadAndInstall(ctx, info, {}) {}
    }

    private const val CHECK_EVERY_MS = 3600_000L

    fun notifyConfirm(ctx: Context, confirm: Intent) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("update", tr("Обновления", "Оновлення", "Updates"), NotificationManager.IMPORTANCE_DEFAULT))
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val pi = PendingIntent.getActivity(ctx, 3, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, "update") else @Suppress("DEPRECATION") Notification.Builder(ctx)
            nm.notify(8, b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(tr("Обновление Too-Touch готово", "Оновлення Too-Touch готове", "Too-Touch update ready"))
                .setContentText(tr("Нажмите, чтобы установить", "Натисніть, щоб встановити", "Tap to install"))
                .setAutoCancel(true).setContentIntent(pi).build())
        } catch (_: Exception) {}
    }
}

/** Ответ системного установщика: если нужно подтверждение — показываем его (или уведомление). */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm: Intent = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else i.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                // из фона Android 10+ молча не открывает окна — тогда сразу уведомление
                if (!ua.touchbridge.App.anyVisible) { Updater.notifyConfirm(ctx, confirm); return }
                try { ctx.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { Updater.notifyConfirm(ctx, confirm) }
            }
        }
    }
}
