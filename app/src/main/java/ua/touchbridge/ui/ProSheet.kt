package ua.touchbridge.ui

import android.app.Activity
import android.app.AlertDialog
import android.widget.LinearLayout
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.store.Pro
import ua.touchbridge.ui.Ui.add

/**
 * Окно «Too-Touch Pro»: что даёт Pro (коротко, по таблице FreePro), цена из Play, купить или восстановить.
 * Сверху — состояние: пробный (сколько дней осталось и спокойное предложение купить), «пробный закончился —
 * базовые функции остаются бесплатными», Pro включён, оплата идёт. Без навязчивости: открывается только
 * по нажатию на что-то из Pro (и один раз — когда закончился пробный, см. ProGate.noticeTrialEnd).
 */
object ProSheet {
    /** Открытое окно (слабая ссылка: экран могли закрыть, пока оно было на виду). */
    private var open: java.lang.ref.WeakReference<AlertDialog>? = null

    /** Что дал бы Pro — коротко, одной строкой на пункт. */
    fun items(): List<String> = listOf(
        tr("Прокрутка двумя пальцами, медиа-клавиши и громкость", "Прокрутка двома пальцями, медіа-клавіші та гучність", "Two-finger scrolling, media keys and volume"),
        tr("Жесты 3 и 4 пальцами и масштаб щипком", "Жести 3 і 4 пальцями та масштаб щипком", "3- and 4-finger gestures and pinch to zoom"),
        tr("Клавиатура, быстрые клавиши и голосовой ввод", "Клавіатура, швидкі клавіші та голосове введення", "Keyboard, shortcuts and voice typing"),
        tr("Несколько компьютеров", "Кілька комп'ютерів", "Several computers"),
        tr("Плавная прокрутка с инерцией", "Плавна прокрутка з інерцією", "Smooth momentum scrolling"),
        tr("Тонкие настройки: ускорение, жесты, перетаскивание тремя пальцами", "Тонкі налаштування: прискорення, жести, перетягування трьома пальцями", "Fine-tuning: acceleration, gestures, three-finger drag"),
        tr("Пульт: ③ Лента, ④ Голос, ① Экран, два пальца, плитки и ввод текста", "Пульт: ③ Стрічка, ④ Голос, ① Екран, два пальці, плитки та введення тексту", "Remote: ③ Feed, ④ Voice, ① Screen, two fingers, tiles and text input"),
    )

    /**
     * notice — показ «пробный закончился» при входе в роль: если Play сейчас недоступен, не пугать ошибкой
     * покупки, просто сказать, что базовое остаётся бесплатным.
     */
    fun show(a: Activity, notice: Boolean = false) {
        if (a.isFinishing) return
        open?.get()?.let { try { if (it.isShowing) it.dismiss() } catch (_: Exception) {} }
        val st = FreePro.status(Pro.unlocked, Pro.inTrial, Pro.pending)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dpi(22f), a.dpi(8f), a.dpi(22f), 0) }
        // сверху — где человек сейчас
        when (st) {
            FreePro.Status.TRIAL -> {
                col.add(Ui.text(a, ProGate.trialText(Pro.trialDaysLeft), 16f, C.TEXT, Ui.bold))
                col.add(Ui.text(a, tr("Всё уже работает. Понравится — купите Pro, и он останется навсегда.",
                    "Усе вже працює. Сподобається — купіть Pro, і він залишиться назавжди.",
                    "Everything already works. If you like it, buy Pro to keep it forever."), 13f, C.DIM), 4f)
            }
            FreePro.Status.FREE -> {
                col.add(Ui.text(a, tr("Пробный закончился — базовые функции остаются бесплатными.",
                    "Пробний закінчився — базові функції залишаються безкоштовними.",
                    "Your trial has ended — the basics stay free."), 16f, C.TEXT, Ui.bold))
                col.add(Ui.text(a, tr("Бесплатно навсегда: курсор, клик и правый клик, перетаскивание, один компьютер; на пульте — мышь одним пальцем и «Назад».",
                    "Безкоштовно назавжди: курсор, клік і правий клік, перетягування, один комп'ютер; на пульті — миша одним пальцем і «Назад».",
                    "Free forever: pointer, click and right click, drag, one computer; on the remote — one-finger mouse and Back."), 13f, C.DIM), 4f)
            }
            FreePro.Status.FULL -> col.add(Ui.text(a, tr("Pro включён. Спасибо!", "Pro увімкнено. Дякуємо!", "Pro is on. Thank you!"), 16f, C.OK, Ui.bold))
            FreePro.Status.PENDING -> col.add(Ui.text(a, tr("Оплата ещё идёт — Pro включится сам, когда Play её подтвердит.",
                "Оплата ще триває — Pro увімкнеться сам, коли Play її підтвердить.",
                "Payment is still in progress — Pro turns on once Play confirms it."), 16f, C.WARN))
        }
        // что даёт Pro
        for ((i, s) in items().withIndex()) col.add(Ui.text(a, "•  $s", 16f), if (i == 0) 16f else 6f)

        val b = AlertDialog.Builder(a, ua.touchbridge.R.style.Theme_TB_Dialog).setTitle("Too-Touch Pro").setView(col)
        val buyable = (st == FreePro.Status.TRIAL || st == FreePro.Status.FREE) && Pro.canBuy
        when {
            buyable -> {
                col.add(Ui.text(a, tr("Одна покупка навсегда, на всех ваших устройствах с этим аккаунтом Google.", "Одна покупка назавжди, на всіх ваших пристроях з цим акаунтом Google.", "One purchase, forever, on all your devices with this Google account."), 13f, C.DIM), 16f)
                val label = Pro.price?.let { trf("Купить — {0}", "Купити — {0}", "Buy — {0}", it) } ?: tr("Купить", "Купити", "Buy")
                b.setPositiveButton(label) { _, _ -> if (!Pro.buy(a)) Ui.toast(a, tr("Google Play сейчас недоступен", "Google Play зараз недоступний", "Google Play is unavailable right now")) }
                b.setNeutralButton(tr("Восстановить", "Відновити", "Restore")) { _, _ -> Pro.restore(a); Ui.toast(a, tr("Проверяю покупки…", "Перевіряю покупки…", "Checking purchases…")) }
                b.setNegativeButton(tr("Не сейчас", "Не зараз", "Not now"), null)
            }
            // без Play — в пробном и при сообщении «пробный закончился» не пугаем ошибкой покупки
            st == FreePro.Status.FREE && !notice -> {
                col.add(Ui.text(a, tr("Покупка через Google Play на этом телефоне сейчас недоступна. Проверьте вход в Play Маркет и интернет.", "Покупка через Google Play на цьому телефоні зараз недоступна. Перевірте вхід у Play Маркет та інтернет.", "Google Play purchases aren't available on this phone right now. Check that you're signed in to the Play Store and online."), 13f, C.DIM), 16f)
                b.setPositiveButton(tr("Проверить ещё раз", "Перевірити ще раз", "Check again")) { _, _ -> Pro.restore(a) }
                b.setNegativeButton(tr("Закрыть", "Закрити", "Close"), null)
            }
            else -> b.setPositiveButton("OK", null)
        }
        val d = b.create()
        // куплено, оплата подтвердилась или Play прислал цену, пока окно открыто, — показать его заново, уже верным
        val key = state()
        val l = object : () -> Unit {
            override fun invoke() {
                // экран закрыли вместе с окном (тогда «окно закрыто» не приходит) — больше не слушать
                if (a.isFinishing || a.isDestroyed) { Pro.unlisten(this); return }
                if (open?.get() === d && d.isShowing && state() != key) { d.dismiss(); show(a, notice) }
            }
        }
        Pro.listen(l)
        d.setOnDismissListener { Pro.unlisten(l); if (open?.get() === d) open = null }
        open = java.lang.ref.WeakReference(d)
        try { d.show() } catch (_: Exception) { Pro.unlisten(l); open = null }
    }

    private fun state(): String = "${FreePro.status(Pro.unlocked, Pro.inTrial, Pro.pending)}|${Pro.trialDaysLeft}|${Pro.canBuy}|${Pro.price}"
}
