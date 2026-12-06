package ua.touchbridge.core

import android.annotation.SuppressLint
import android.content.Context
import ua.touchbridge.pad.BtNamePlan

/**
 * Имя телефона в Bluetooth на время режима «Компьютер» (1.3): в списке устройств на компьютере телефон
 * называется «TouchBridge», как приложение. Настоящее имя запоминается и возвращается, когда экран
 * компьютера закрыт. Не вышло (Bluetooth был выключен) — вернёт App, как только Bluetooth включат, или
 * при следующем запуске приложения. Логика — BtNamePlan (проверяется тестами).
 */
@SuppressLint("MissingPermission")
object BtName {
    /** Экран компьютера сейчас держит имя «TouchBridge» (App тогда имя не возвращает). */
    @Volatile var inUse = false
    /** Имя, которое только что вернули (Android применяет смену имени с задержкой). */
    @Volatile private var recent: String? = null

    fun enter(ctx: Context, prefs: Prefs) {
        inUse = true
        val a = Bt.adapter(ctx) ?: return
        val cur = try { a.name } catch (_: Exception) { null }
        val (backup, set) = BtNamePlan.enter(cur, prefs.btNameBackup, recent)
        prefs.btNameBackup = backup
        if (set != null) try { a.setName(set) } catch (_: Exception) {}
    }

    fun leave(ctx: Context, prefs: Prefs) {
        inUse = false
        restore(ctx, prefs)
    }

    /** Вернуть настоящее имя, если оно сохранено (экран компьютера закрыт). */
    fun restore(ctx: Context, prefs: Prefs) {
        val saved = prefs.btNameBackup
        if (saved.isEmpty() || inUse) return
        val a = Bt.adapter(ctx) ?: return
        val cur = try { a.name } catch (_: Exception) { null }
        val (backup, set) = BtNamePlan.leave(cur, saved)
        val ok = set == null || try { a.setName(set) } catch (_: Exception) { false }
        if (ok && set != null) recent = set
        // не получилось вернуть (Bluetooth выключается) — попробуем, когда его включат
        prefs.btNameBackup = if (ok) backup else saved
    }
}
