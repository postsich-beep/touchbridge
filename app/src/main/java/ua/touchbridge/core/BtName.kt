package ua.touchbridge.core

import android.annotation.SuppressLint
import android.content.Context
import ua.touchbridge.pad.BtNamePlan

/**
 * Имя телефона в Bluetooth на время режима «Компьютер» (1.3): в списке устройств на компьютере телефон
 * называется «TouchBridge», как приложение. Настоящее имя запоминается и возвращается, когда экран
 * компьютера закрыт; если процесс убили раньше — при следующем запуске приложения (App).
 * Логика — BtNamePlan (проверяется тестами).
 */
@SuppressLint("MissingPermission")
object BtName {
    fun enter(ctx: Context, prefs: Prefs) {
        val a = Bt.adapter(ctx) ?: return
        val cur = try { a.name } catch (_: Exception) { null }
        val (backup, set) = BtNamePlan.enter(cur, prefs.btNameBackup)
        prefs.btNameBackup = backup
        if (set != null) try { a.setName(set) } catch (_: Exception) {}
    }

    fun leave(ctx: Context, prefs: Prefs) {
        if (prefs.btNameBackup.isEmpty()) return
        val a = Bt.adapter(ctx) ?: return
        val cur = try { a.name } catch (_: Exception) { null }
        val (backup, set) = BtNamePlan.leave(cur, prefs.btNameBackup)
        val ok = set == null || try { a.setName(set) } catch (_: Exception) { false }
        // не получилось вернуть (Bluetooth выключается) — попробуем при следующем запуске
        prefs.btNameBackup = if (ok) backup else prefs.btNameBackup
    }
}
