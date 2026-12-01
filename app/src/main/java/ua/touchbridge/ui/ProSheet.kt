package ua.touchbridge.ui

import android.app.Activity
import android.app.AlertDialog
import android.widget.LinearLayout
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.store.Pro
import ua.touchbridge.ui.Ui.add

/** Окно «TouchBridge Pro»: что даёт, цена из Play, купить или восстановить покупку. Без навязчивости. */
object ProSheet {
    fun show(a: Activity) {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dpi(22f), a.dpi(8f), a.dpi(22f), 0) }
        val items = listOf(
            tr("Жесты 3 и 4 пальцами — окна, рабочие столы, приложения", "Жести 3 і 4 пальцями — вікна, робочі столи, застосунки", "3- and 4-finger gestures — windows, desktops, apps"),
            tr("Прокрутка с инерцией и масштаб щипком", "Прокрутка з інерцією і масштаб щипком", "Momentum scrolling and pinch to zoom"),
            tr("Перетаскивание тремя пальцами, как в macOS", "Перетягування трьома пальцями, як у macOS", "Three-finger drag, like macOS"),
            tr("Профили macOS, Windows, Linux и ТВ — свои действия для каждого жеста", "Профілі macOS, Windows, Linux і ТВ — свої дії для кожного жесту", "macOS, Windows, Linux and TV profiles — your own action for each gesture"),
            tr("Быстрые клавиши: копировать, вставить, вкладки, снимок экрана", "Швидкі клавіші: копіювати, вставити, вкладки, знімок екрана", "Shortcuts: copy, paste, tabs, screenshot"),
        )
        for (s in items) col.add(Ui.text(a, "•  $s", 15f), 8f)
        val b = AlertDialog.Builder(a, ua.touchbridge.R.style.Theme_TB_Dialog).setTitle("TouchBridge Pro").setView(col)
        when {
            Pro.unlocked -> {
                col.add(Ui.text(a, tr("Pro включён. Спасибо!", "Pro увімкнено. Дякуємо!", "Pro is on. Thank you!"), 15f, C.OK), 16f)
                b.setPositiveButton("OK", null)
            }
            Pro.pending -> {
                col.add(Ui.text(a, tr("Оплата ещё идёт — Pro включится сам, когда Play её подтвердит.", "Оплата ще триває — Pro увімкнеться сам, коли Play її підтвердить.", "Payment is still in progress — Pro turns on once Play confirms it."), 14f, C.WARN), 16f)
                b.setPositiveButton("OK", null)
            }
            Pro.canBuy -> {
                col.add(Ui.text(a, tr("Одна покупка навсегда, на всех ваших устройствах с этим аккаунтом Google.", "Одна покупка назавжди, на всіх ваших пристроях з цим акаунтом Google.", "One purchase, forever, on all your devices with this Google account."), 13f, C.DIM), 16f)
                val label = Pro.price?.let { trf("Купить — {0}", "Купити — {0}", "Buy — {0}", it) } ?: tr("Купить", "Купити", "Buy")
                b.setPositiveButton(label) { _, _ -> if (!Pro.buy(a)) Ui.toast(a, tr("Google Play сейчас недоступен", "Google Play зараз недоступний", "Google Play is unavailable right now")) }
                b.setNeutralButton(tr("Восстановить", "Відновити", "Restore")) { _, _ -> Pro.restore(a); Ui.toast(a, tr("Проверяю покупки…", "Перевіряю покупки…", "Checking purchases…")) }
                b.setNegativeButton(tr("Не сейчас", "Не зараз", "Not now"), null)
            }
            else -> {
                col.add(Ui.text(a, tr("Покупка через Google Play на этом телефоне сейчас недоступна. Проверьте вход в Play Маркет и интернет.", "Покупка через Google Play на цьому телефоні зараз недоступна. Перевірте вхід у Play Маркет та інтернет.", "Google Play purchases aren't available on this phone right now. Check that you're signed in to the Play Store and online."), 14f, C.DIM), 16f)
                b.setPositiveButton(tr("Проверить ещё раз", "Перевірити ще раз", "Check again")) { _, _ -> Pro.restore(a) }
                b.setNegativeButton(tr("Закрыть", "Закрити", "Close"), null)
            }
        }
        b.show()
    }
}
