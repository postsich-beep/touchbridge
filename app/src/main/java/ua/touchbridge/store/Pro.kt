package ua.touchbridge.store

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import ua.touchbridge.core.Prefs
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pro (1.2): тачпад компьютера как у MacBook — жесты 3 и 4 пальцами, щипок, инерция, профили ОС, быстрые
 * клавиши, тонкие настройки. Сборка для Play — разовая покупка в приложении; сборка с GitHub — всё
 * включено (Store.FREE). Последнее известное состояние хранится, чтобы Pro работал и без сети.
 */
object Pro {
    @Volatile var unlocked = false
        private set
    /** Покупка оплачивается (например, наличными в терминале) — подтвердится позже. */
    @Volatile var pending = false
        private set
    /** Pro куплен в Play (в сборке с GitHub — всегда true). Отдельно от пробного периода. */
    @Volatile var owned = false
        internal set
    /** Сколько дней пробного Pro осталось (0 — пробного нет или он закончился). Заполняет пробный период. */
    @Volatile var trialDaysLeft = 0
        internal set
    /** Pro включён только благодаря пробному периоду. */
    val inTrial: Boolean get() = !owned && trialDaysLeft > 0
    /** Длина пробного периода в сборке для Play. */
    const val TRIAL_DAYS = 10
    /** Пробный Pro закончился, а человек ещё не видел сообщения об этом (показать один раз). */
    @Volatile var trialEndedUnseen = false
        internal set
    /** Сообщение об окончании пробного показано — больше не показывать. Реализует пробный период. */
    fun markTrialEndSeen(ctx: Context) { trialEndedUnseen = false }
    /** Цена из Play в валюте покупателя («$2.99», «109 ₴»); null — ещё не знаем. */
    @Volatile var price: String? = null
        internal set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun init(ctx: Context) {
        unlocked = Store.FREE || Prefs(ctx).proCached
        Store.start(ctx.applicationContext)
    }

    /** Магазин есть (сборка для Play и Play на телефоне ответил). */
    val canBuy: Boolean get() = !Store.FREE && Store.ready

    fun buy(a: Activity): Boolean = Store.buy(a)
    fun restore(ctx: Context) = Store.refresh(ctx.applicationContext)

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    internal fun set(ctx: Context, owned: Boolean, isPending: Boolean = false) {
        main.post {
            val v = Store.FREE || owned
            pending = isPending && !v
            if (v != unlocked || isPending) {
                unlocked = v
                Prefs(ctx).proCached = owned
            }
            changed()
        }
    }

    internal fun changed() { main.post { for (l in listeners) l() } }
}
