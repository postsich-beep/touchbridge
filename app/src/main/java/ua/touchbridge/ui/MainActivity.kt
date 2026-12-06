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
 * здесь решаем, кто «Экран», кто «Пульт», а кто «Тачпад для компьютера». С 1.6 этот экран — первый при каждом
 * запуске (сразу открыть роль можно включить в настройках).
 */
class MainActivity : Base() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val choose = intent.getBooleanExtra(EXTRA_CHOOSE, false)
        // в прошлый раз приложение упало — роль сразу не открываем: если падает её экран, иначе из этого не выйти
        crashed = prefs.crashNew
        if (crashed) prefs.crashNew = false
        if (!choose && !crashed && savedInstanceState == null && prefs.openRoleOnStart && prefs.role.isNotEmpty()) {
            startActivity(Intent(this, roleClass(prefs.role)))
            finish()
            return
        }
        build()
    }

    private var crashed = false

    /**
     * Первый экран (система стиля 1.5): сверху сразу вопрос, компьютер — первой и самой крупной плиткой
     * (ради него приложение ищут в магазине), две роли для двух телефонов — ниже, под общей подписью.
     * Три разных слова: Тачпад для компьютера, Пульт, Экран — «Тач-панель» и «Тачпад» путали.
     *
     * Эргономика (1.7): на высоком экране свободное место — над вопросом, плитки ролей опускаются под большой
     * палец; на низком экране всё как раньше, с прокруткой. Если название роли не помещается в половину
     * ширины (длинные языки, крупный шрифт системы), две плитки встают друг под другом строками.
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
            // ошибка и всё, что ей предшествовало, — одним файлом журнала (1.6)
            android.app.AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                .setTitle(tr("Ошибка", "Помилка", "Error")).setMessage(prefs.crashText)
                .setNeutralButton(tr("Отправить журнал", "Надіслати журнал", "Send log")) { _, _ -> ua.touchbridge.core.Events.share(this) }
                .setPositiveButton("OK", null).show()
        }.apply { background = Ui.pressable(Ui.rounded(C.CARD, 24f, this@MainActivity)); setPadding(dpi(12f), dpi(8f), dpi(12f), dpi(8f)) }, 12f)

        // свободное место высокого экрана — сюда (прокрутка растягивает колонку до высоты окна)
        col.addView(View(this), Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        col.add(Ui.title(this, tr("Что будет делать этот телефон?", "Що робитиме цей телефон?", "What will this phone do?")), 24f)

        // компьютер — первым и крупнее всех
        col.add(roleTile("laptop", tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad"),
            tr("Тачпад и клавиатура для Windows, Mac или ТВ. На компьютер ничего ставить не нужно.",
                "Тачпад і клавіатура для Windows, Mac або ТВ. На комп'ютер нічого встановлювати не треба.",
                "Trackpad and keyboard for Windows, Mac or TV. Nothing to install on the computer."), big = true) { choose("computer") }, 16f)

        // две роли для двух телефонов — рядом, а если названия не помещаются — строками друг под другом
        col.add(sectionTitle(tr("Два телефона", "Два телефони", "Two phones")))
        val padTitle = tr("Пульт", "Пульт", "Remote")
        val padSub = tr("Управляет другим телефоном", "Керує іншим телефоном", "Controls another phone")
        val screenTitle = tr("Экран", "Екран", "Screen")
        val screenSub = tr("Этим телефоном будут управлять", "Цим телефоном керуватимуть", "This phone will be controlled")
        if (pairFits(padTitle, screenTitle)) {
            val pair = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.addView(roleTile("pad", padTitle, padSub) { choose("pad") },
                Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = dpi(6f) })
            pair.addView(roleTile("screen_role", screenTitle, screenSub) { choose("screen") },
                Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dpi(6f) })
            col.add(pair)
        } else {
            col.add(roleLine("pad", padTitle, padSub) { choose("pad") })
            col.add(roleLine("screen_role", screenTitle, screenSub) { choose("screen") }, 12f)
        }

        col.add(Ui.row(this, "help", tr("Как это работает", "Як це працює", "How it works"), trailing = Ui.icon(this, "chevron", 20f, C.DIM)) {
            info(tr("Как это работает", "Як це працює", "How it works"), Help.overview)
        }, 16f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings"), trailing = Ui.icon(this, "chevron", 20f, C.DIM)) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.add(footer())
        setContentView(Ui.scroll(this, col))
    }

    /** Помещаются ли оба названия в половину ширины экрана одной строкой (с учётом шрифта системы). */
    private fun pairFits(vararg titles: String): Boolean {
        val probe = Ui.text(this, "", 20f, C.TEXT, Ui.bold)
        val half = (resources.displayMetrics.widthPixels - dpi(Ui.PAD * 2) - dpi(12f)) / 2 - dpi(40f)
        return titles.all { probe.paint.measureText(it) <= half }
    }

    /** Плитка роли: поверхность без рамки, скругление 24, значок 32. Крупная — во всю ширину, со стрелкой. */
    private fun roleTile(icon: String, title: String, sub: String, big: Boolean = false, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.pressable(Ui.rounded(if (big) C.CARD2 else C.CARD, 24f, this@MainActivity))
            setPadding(dpi(20f), dpi(20f), dpi(20f), dpi(20f))
            minimumHeight = dpi(if (big) 160f else 132f)
            isClickable = true
            isFocusable = true
            contentDescription = "$title. $sub"
            setOnClickListener { onClick() }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.icon(this, icon, 32f))
        top.addView(View(this), Ui.lp(0, 1, 1f))
        if (big) top.addView(Ui.icon(this, "chevron", 24f, C.DIM))
        card.addView(top)
        card.addView(Ui.text(this, title, 20f, C.TEXT, Ui.bold), Ui.lp().apply { topMargin = dpi(16f) })
        card.addView(Ui.text(this, sub, if (big) 16f else 13f, C.DIM), Ui.lp().apply { topMargin = dpi(4f) })
        return card
    }

    /** Та же плитка строкой во всю ширину: значок слева, название и описание, стрелка (узкий экран, длинный язык). */
    private fun roleLine(icon: String, title: String, sub: String, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.pressable(Ui.rounded(C.CARD, 24f, this@MainActivity))
            setPadding(dpi(20f), dpi(16f), dpi(16f), dpi(16f))
            minimumHeight = dpi(88f)
            isClickable = true
            isFocusable = true
            contentDescription = "$title. $sub"
            setOnClickListener { onClick() }
        }
        card.addView(Ui.icon(this, icon, 32f).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dpi(16f) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(this, title, 20f, C.TEXT, Ui.bold))
        texts.addView(Ui.text(this, sub, 13f, C.DIM), Ui.lp().apply { topMargin = dpi(2f) })
        card.addView(texts, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(Ui.icon(this, "chevron", 24f, C.DIM))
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

    private fun roleClass(role: String): Class<*> = when (role) {
        "screen" -> ScreenActivity::class.java
        "computer" -> HidActivity::class.java
        else -> PadActivity::class.java
    }

    private fun openRole(role: String) {
        val cls = roleClass(role)
        if (isTaskRoot) { startActivity(Intent(this, cls)); return }
        // выбор роли открыли поверх старой роли («Сменить роль»): стопку собираем заново — снизу выбор роли,
        // сверху новая роль. Иначе «Назад» из новой роли вёл бы в старую роль или во второй такой же выбор.
        startActivities(arrayOf(
            Intent(this, MainActivity::class.java).putExtra(EXTRA_CHOOSE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            Intent(this, cls),
        ))
    }

    companion object {
        const val EXTRA_CHOOSE = "choose"
    }
}
