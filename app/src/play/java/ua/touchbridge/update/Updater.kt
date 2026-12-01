package ua.touchbridge.update

import android.content.Context
import android.content.Intent

/**
 * Сборка для Google Play: приложение обновляет Play, а не оно само (правила Play запрещают скачивать и
 * ставить APK мимо Play). Тот же набор функций, что в сборке с GitHub, — но ничего не делает.
 */
object Updater {
    class Info(val code: Int, val name: String, val apk: String, val size: Long, val sha256: String, val notes: String)

    @Volatile var busy = false
    val enabled: Boolean get() = false

    fun known(ctx: Context): Info? = null
    fun check(ctx: Context, cb: (Info?) -> Unit) = cb(null)
    fun downloadAndInstall(ctx: Context, info: Info, progress: (Int) -> Unit, safe: () -> Boolean = { true }, done: (String?) -> Unit) = done(null)
    fun due(ctx: Context): Boolean = false
    fun backgroundCheck(ctx: Context, safe: () -> Boolean) {}
    fun prefetch(ctx: Context) {}
    fun installIfReady(ctx: Context) {}
    @Suppress("UNUSED_PARAMETER") fun notifyConfirm(ctx: Context, confirm: Intent) {}
}
