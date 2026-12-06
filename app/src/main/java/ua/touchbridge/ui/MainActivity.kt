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
 * здесь решаем, кто «Экран», кто «Пульт», а кто «Тачпад для компьютера». В следующий раз роль открывается сразу.
 */
class MainActivity : Base() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val choose = intent.getBooleanExtra(EXTRA_CHOOSE, false)
        // в прошлый раз приложение упало — роль сразу не открываем: если падает её экран, иначе из этого не выйти
        crashed = prefs.crashNew
        if (crashed) prefs.crashNew = false
        chooseMode = choose
        // 1.6: сначала разрешения (SetupActivity), потом роль, потом подключение
        val setup = savedInstanceState == null && SetupActivity.needed(this, prefs)
        if (!setup && !choose && !crashed && savedInstanceState == null && prefs.openRoleOnStart && prefs.role.isNotEmpty()) {
            openRole(prefs.role)
            finish()
            return
        }
        build()
        if (setup) startActivityForResult(Intent(this, SetupActivity::class.java), REQ_SETUP)
    }

    /** Открыли «Сменить роль» — роль сразу не открываем, даже после экрана разрешений. */
    private var chooseMode = false

    /** Разрешения выданы, экран разрешений свернулся: роль уже выбрана раньше — открыть её сразу. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SETUP && resultCode == RESULT_OK && !chooseMode && !crashed && prefs.openRoleOnStart && prefs.role.isNotEmpty()) {
            openRole(prefs.role)
            finish()
        }
    }

    private var crashed = false

    /**
     * Первый экран (система стиля 1.5): сверху сразу вопрос, компьютер — первой и самой крупной плиткой
     * (ради него приложение ищут в магазине), две роли для двух телефонов — ниже, под общей подписью.
     * Три разных слова: Тачпад для компьютера, Пульт, Экран — «Тач-панель» и «Тачпад» путали.
     */
    private fun build() {
        val col = Ui.column(this)
        // шапка: знак и название — небольшие, роль видна без прокрутки
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(LogoView(this).apply { mode = LogoView.Mode.IDLE }, LinearLayout.LayoutParams(dpi(40f), dpi(40f)).apply { rightMargin = dpi(8f) })
        head.addView(Wordmark.view(this, 20f))
        col.add(head)
        col.add(updateBanner(), 16f)
        if (crashed) col.add(Ui.row(this, "help",
            tr("В прошлый раз приложение закрылось с ошибкой", "Минулого разу застосунок закрився з помилкою", "Last time the app closed with an error"),
            tr("Выберите роль ещё раз. Нажмите, чтобы посмотреть ошибку", "Виберіть роль ще раз. Натисніть, щоб переглянути помилку", "Pick a role again. Tap to see the error")) {
            // ошибка и всё, что ей предшествовало, — одним файлом журнала
            android.app.AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                .setTitle(tr("Ошибка", "Помилка", "Error")).setMessage(prefs.crashText)
                .setNeutralButton(tr("Отправить журнал", "Надіслати журнал", "Send log")) { _, _ -> ua.touchbridge.core.Events.share(this) }
                .setPositiveButton("OK", null).show()
        }.apply { background = Ui.glassPress(this@MainActivity, 24f); setPadding(dpi(12f), dpi(8f), dpi(12f), dpi(8f)) }, 12f)

        col.add(Ui.title(this, tr("Что будет делать этот телефон?", "Що робитиме цей телефон?", "What will this phone do?")), 24f)

        // компьютер — первым и крупнее всех
        col.add(roleTile("computer", tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad"),
            tr("Тачпад и клавиатура для Windows, Mac или ТВ. На компьютер ничего ставить не нужно.",
                "Тачпад і клавіатура для Windows, Mac або ТВ. На комп'ютер нічого встановлювати не треба.",
                "Trackpad and keyboard for Windows, Mac or TV. Nothing to install on the computer."), big = true) { choose("computer") }, 16f)

        // две роли для двух телефонов — рядом
        col.add(sectionTitle(tr("Два телефона", "Два телефони", "Two phones")))
        val pair = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pair.addView(roleTile("remote", tr("Пульт", "Пульт", "Remote"),
            tr("Управляет другим телефоном", "Керує іншим телефоном", "Controls another phone")) { choose("pad") },
            Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = dpi(6f) })
        pair.addView(roleTile("screen_role", tr("Экран", "Екран", "Screen"),
            tr("Этим телефоном будут управлять", "Цим телефоном керуватимуть", "This phone will be controlled")) { choose("screen") },
            Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dpi(6f) })
        col.add(pair)

        col.add(Ui.row(this, "help", tr("Как это работает", "Як це працює", "How it works"), trailing = Ui.icon(this, "chevron", 20f, C.DIM)) {
            info(tr("Как это работает", "Як це працює", "How it works"), Help.howItWorks)
        }, 16f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings"), trailing = Ui.icon(this, "chevron", 20f, C.DIM)) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.add(logRow())
        col.add(footer())
        setContentView(Ui.scroll(this, col))
    }

    /**
     * Плитка роли: стекло, скругление 24, пиктограмма (1.6, PictoSet): синий — этот телефон, серый — другое
     * устройство. Крупная — во всю ширину, со стрелкой.
     */
    private fun roleTile(picto: String, title: String, sub: String, big: Boolean = false, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.glassPress(this@MainActivity, 24f, strong = big)
            setPadding(dpi(20f), dpi(20f), dpi(20f), dpi(20f))
            minimumHeight = dpi(if (big) 160f else 132f)
            isClickable = true
            isFocusable = true
            contentDescription = "$title. $sub"
            setOnClickListener { onClick() }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Glass.picto(this, picto, if (big) 72f else 56f))
        top.addView(View(this), Ui.lp(0, 1, 1f))
        if (big) top.addView(Ui.icon(this, "chevron", 24f, C.DIM))
        card.addView(top)
        card.addView(Ui.text(this, title, 20f, C.TEXT, Ui.bold), Ui.lp().apply { topMargin = dpi(16f) })
        card.addView(Ui.text(this, sub, if (big) 16f else 13f, C.DIM), Ui.lp().apply { topMargin = dpi(4f) })
        return card
    }

    private fun choose(role: String) {
        // ушли из роли «Компьютер» — телефон больше не мышь (и возвращает себе имя в Bluetooth)
        if (role != "computer") HidActivity.release()
        // и наоборот: ушли из «Тач-панели» — связь с экраном не держим
        if (role != "pad") ua.touchbridge.pad.Pad.disconnect()
        prefs.role = role
        ua.touchbridge.core.Events.log("ui", "role chosen", "role" to role)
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
        private const val REQ_SETUP = 40
    }
}
