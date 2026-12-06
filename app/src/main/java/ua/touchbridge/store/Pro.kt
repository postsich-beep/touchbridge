package ua.touchbridge.store

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import ua.touchbridge.core.Prefs
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pro (1.2): тачпад компьютера как у MacBook — жесты 3 и 4 пальцами, щипок, инерция, профили ОС, быстрые
 * клавиши, тонкие настройки. Сборка для Play — разовая покупка в приложении и 10 дней пробного Pro с первого
 * запуска (1.7, Trial); сборка с GitHub — всё включено (Store.FREE), пробного нет. Последнее известное состояние
 * покупки хранится, чтобы Pro работал и без сети.
 */
object Pro {
    /** Pro работает: сборка с GitHub, куплен или идёт пробный. */
    @Volatile var unlocked = false
        private set
    /** Покупка оплачивается (например, наличными в терминале) — подтвердится позже. */
    @Volatile var pending = false
        private set
    /** Pro куплен в Play (в сборке с GitHub — всегда true). Отдельно от пробного периода. */
    @Volatile var owned = false
        internal set
    /** Сколько дней пробного Pro осталось, с округлением вверх (0 — пробного нет, он закончился или Pro куплен). */
    @Volatile var trialDaysLeft = 0
        internal set
    /** Pro включён только благодаря пробному периоду. */
    val inTrial: Boolean get() = !owned && trialDaysLeft > 0
    /** Длина пробного периода в сборке для Play. */
    const val TRIAL_DAYS = 10
    /** Пробный Pro закончился, а человек ещё не видел сообщения об этом (показать один раз). */
    @Volatile var trialEndedUnseen = false
        internal set
    /** Сообщение об окончании пробного показано — больше не показывать (флаг хранится). */
    fun markTrialEndSeen(ctx: Context) {
        Prefs(ctx).trialEndSeen = true
        endSeen = true
        if (trialEndedUnseen) { trialEndedUnseen = false; changed() }
    }
    /** Цена из Play в валюте покупателя («$0.99», «41,99 ₴»); null — ещё не знаем. */
    @Volatile var price: String? = null
        internal set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private var app: Context? = null
    private var trial: Trial? = null
    @Volatile private var endSeen = false
    /** Play уже ответил о покупках (или ждать перестали) — можно говорить, что пробный закончился. */
    @Volatile private var purchasesKnown = false
    /** Сколько окон приложения видно: пересчёт пробного и покупок — при возвращении в приложение. */
    private var shown = 0
    private val nextTick = Runnable { tick() }

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        val prefs = Prefs(c)
        owned = Store.FREE || prefs.proCached
        if (!Store.FREE) {
            endSeen = prefs.trialEndSeen
            val markStore = object : TrialStore {
                override fun read(): String? = prefs.trialMark.ifEmpty { null }
                override fun write(value: String) { prefs.trialMark = value }
            }
            val t = Trial(AndroidTrialClock(c), PrefsTrialStore.record(c), markStore, Store.trialClouds(c))
            trial = t
            t.onChange = { main.post { update() } }
            t.tick()
            t.load()
            (c as? Application)?.registerActivityLifecycleCallbacks(Watch)
            // Play может не ответить совсем (нет Play Маркета) — тогда о конце пробного скажем без него
            main.postDelayed({ purchasesKnown = true; update() }, WAIT_PURCHASES_MS)
        }
        update(notify = false)
        Store.start(c)
    }

    /** Магазин есть (сборка для Play и Play на телефоне ответил). */
    val canBuy: Boolean get() = !Store.FREE && Store.ready

    fun buy(a: Activity): Boolean = Store.buy(a)
    fun restore(ctx: Context) = Store.refresh(ctx.applicationContext)

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    /** Ответ Play о покупке (сборка play). Пробный покупке не мешает: купили во время пробного — owned = true. */
    internal fun set(ctx: Context, owned: Boolean, isPending: Boolean = false) {
        main.post {
            if (!Store.FREE) this.owned = owned
            pending = isPending && !owned
            purchasesKnown = true
            Prefs(ctx).proCached = owned
            update(notify = false)
            changed()
        }
    }

    internal fun changed() { main.post { for (l in listeners) l() } }

    /** Пересчитать пробный (дни идут) и состояние Pro. */
    private fun tick() {
        val t = trial ?: return
        try { t.tick() } catch (_: Exception) {}
        update()
    }

    /** Состояние из покупки и пробного; слушателям — только если что-то изменилось. Главный поток. */
    private fun update(notify: Boolean = true) {
        val st = trial?.state
        val v = ProView.of(Store.FREE, owned, st, endSeen, purchasesKnown)
        val same = v.unlocked == unlocked && v.trialDaysLeft == trialDaysLeft && v.trialEndedUnseen == trialEndedUnseen
        owned = v.owned
        trialDaysLeft = v.trialDaysLeft
        trialEndedUnseen = v.trialEndedUnseen
        unlocked = v.unlocked
        // пока приложение живо — пересчитать, когда сменится число дней или пробный закончится
        main.removeCallbacks(nextTick)
        if (st != null && st.started && st.active && !owned) main.postDelayed(nextTick, (st.leftMs - 1) % Trial.DAY + 1 + 1000)
        if (notify && !same) changed()
    }

    /** Возвращение в приложение: дни пробного идут, покупка могла подтвердиться (оплата наличными) или вернуться. */
    private object Watch : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(a: Activity) {
            if (shown++ == 0) { tick(); app?.let { Store.refresh(it) } }
        }
        override fun onActivityStopped(a: Activity) { shown = (shown - 1).coerceAtLeast(0) }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    private const val WAIT_PURCHASES_MS = 10_000L
}
