package ua.touchbridge.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import ua.touchbridge.core.tr
import ua.touchbridge.ui.Ui.add

/**
 * Начало: выбор роли устройства. Одна и та же программа на обоих устройствах —
 * здесь решаем, кто «Экран», а кто «Тач-панель». В следующий раз роль открывается сразу.
 */
class MainActivity : Base() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val choose = intent.getBooleanExtra(EXTRA_CHOOSE, false)
        // в прошлый раз приложение упало — роль сразу не открываем: если падает её экран, иначе из этого не выйти
        crashed = prefs.crashNew
        if (crashed) prefs.crashNew = false
        if (!choose && !crashed && savedInstanceState == null && prefs.openRoleOnStart && prefs.role.isNotEmpty()) {
            openRole(prefs.role)
            finish()
            return
        }
        build()
    }

    private var crashed = false

    private fun build() {
        val col = Ui.column(this, 22f)
        col.add(LogoView(this).apply { mode = LogoView.Mode.IDLE }, 8f).layoutParams =
            LinearLayout.LayoutParams(dpi(150f), dpi(150f)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dpi(8f) }
        col.add(Ui.title(this, "TouchBridge").apply { gravity = Gravity.CENTER; textSize = 30f })
        col.add(Ui.caption(this, tr(
            "Управляйте телефоном или планшетом на расстоянии. Второе устройство — тачпад и пульт.",
            "Керуйте телефоном або планшетом на відстані. Другий пристрій — тачпад і пульт.",
            "Control a phone or tablet from a distance. The second device becomes a touchpad and remote.",
        )).apply { gravity = Gravity.CENTER; textSize = 15f }, 6f)
        col.add(updateBanner(), 16f)
        if (crashed) col.add(Ui.row(this, "help",
            tr("В прошлый раз приложение закрылось с ошибкой", "Минулого разу застосунок закрився з помилкою", "Last time the app closed with an error"),
            tr("Выберите роль ещё раз. Нажмите, чтобы посмотреть ошибку", "Виберіть роль ще раз. Натисніть, щоб переглянути помилку", "Pick a role again. Tap to see the error")) {
            info(tr("Ошибка", "Помилка", "Error"), prefs.crashText)
        }.apply { background = Ui.pressable(Ui.rounded(C.CARD, 16f, this@MainActivity, C.WARN, 1f)); setPadding(dpi(12f), dpi(8f), dpi(12f), dpi(8f)) }, 10f)

        col.add(sectionTitle(tr("Кем будет это устройство?", "Ким буде цей пристрій?", "What is this device?")), 6f)
        col.add(roleCard("screen_role", tr("Экран", "Екран", "Screen"),
            tr("Этим устройством будут управлять. Поставьте его, где удобно смотреть.",
                "Цим пристроєм керуватимуть. Поставте його, де зручно дивитися.",
                "This device will be controlled. Place it where it's easy to watch.")) { choose("screen") })
        col.add(roleCard("pad", tr("Тач-панель", "Тач-панель", "Touchpad"),
            tr("Это устройство станет тачпадом и пультом в руке.",
                "Цей пристрій стане тачпадом і пультом у руці.",
                "This device becomes a touchpad and remote in your hand.")) { choose("pad") }, 12f)
        col.add(roleCard("laptop", tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Trackpad for a computer"),
            tr("Телефон станет тачпадом и клавиатурой для компьютера, Mac или ТВ. Там ничего ставить не нужно.",
                "Телефон стане тачпадом і клавіатурою для комп'ютера, Mac або ТВ. Там нічого встановлювати не треба.",
                "Your phone becomes a trackpad and keyboard for a computer, Mac or TV. Nothing to install there.")) { choose("computer") }, 12f)

        col.add(sectionTitle(tr("Как это работает", "Як це працює", "How it works")), 10f)
        col.add(Ui.text(this, Help.howItWorks, 14f, C.DIM))

        col.add(sectionTitle(tr("Ещё", "Ще", "More")), 10f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings")) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.add(footer())
        setContentView(Ui.scroll(this, col))
    }

    private fun roleCard(icon: String, title: String, sub: String, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.pressable(Ui.rounded(C.CARD, 22f, this@MainActivity, C.LINE, 1f))
            setPadding(dpi(18f), dpi(20f), dpi(18f), dpi(20f))
            isClickable = true
            setOnClickListener { onClick() }
        }
        card.addView(Ui.icon(this, icon, 44f).apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = dpi(18f)
        })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.text(this, title, 21f, C.TEXT, Ui.bold))
        t.addView(Ui.text(this, sub, 14f, C.DIM))
        card.addView(t, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(Ui.icon(this, "chevron", 22f, C.DIM))
        return card
    }

    private fun choose(role: String) {
        // ушли из роли «Компьютер» — телефон больше не мышь (и возвращает себе имя в Bluetooth)
        if (role != "computer") HidActivity.release()
        // и наоборот: ушли из «Тач-панели» — связь с экраном не держим
        if (role != "pad") ua.touchbridge.pad.Pad.disconnect()
        prefs.role = role
        openRole(role)
    }

    private fun openRole(role: String) {
        val cls = when (role) {
            "screen" -> ScreenActivity::class.java
            "computer" -> HidActivity::class.java
            else -> PadActivity::class.java
        }
        startActivity(Intent(this, cls))
    }

    companion object {
        const val EXTRA_CHOOSE = "choose"
    }
}
