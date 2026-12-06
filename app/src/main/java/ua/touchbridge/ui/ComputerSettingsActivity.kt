package ua.touchbridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.Computer
import ua.touchbridge.pad.HidKeymap
import ua.touchbridge.pad.HidLink
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.store.Pro
import ua.touchbridge.ui.Ui.add

/**
 * Настройки режима «Компьютер» (1.2). Главное — сверху и коротко (ОС, скорость, прокрутка); назначения
 * жестов — свёрнутым разделом ниже. Пункты Pro видны всем, но без Pro открывают окно покупки.
 */
class ComputerSettingsActivity : Base() {
    private lateinit var col: LinearLayout
    private var gesturesOpen = false
    private val proListener: () -> Unit = { build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
    }

    override fun onStart() { super.onStart(); Pro.listen(proListener) }
    override fun onStop() { super.onStop(); Pro.unlisten(proListener) }

    private fun osName(os: String): String = when (os) {
        Computer.MAC -> "macOS"
        Computer.WIN -> "Windows"
        Computer.LINUX -> "Linux"
        Computer.TV -> tr("Телевизор", "Телевізор", "TV")
        else -> tr("Определить по имени", "Визначити за ім'ям", "Detect from its name")
    }

    private fun build() {
        val pro = Pro.unlocked
        col = Ui.column(this)
        col.add(Ui.title(this, tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad")))
        col.add(Ui.caption(this, tr("Телефон — тачпад и клавиатура по Bluetooth", "Телефон — тачпад і клавіатура через Bluetooth", "Your phone as a Bluetooth trackpad and keyboard")), 4f)

        col.add(proRow(pro), 12f)

        col.add(choice(tr("Компьютер", "Комп'ютер", "Computer"), (listOf("auto") + Computer.OSES).map { it to osName(it) }, prefs.compOs) { prefs.compOs = it }, 8f)
        // способ подключения (1.3): сменили — экран компьютера перезапустит связь новым способом, когда вернёмся
        val link = if (HidLink.useLe(this, prefs)) HidLink.LE else HidLink.CLASSIC
        col.add(choice(tr("Способ подключения", "Спосіб підключення", "Connection method"),
            listOf(HidLink.LE to HidActivity.linkName(true), HidLink.CLASSIC to HidActivity.linkName(false)), link) { prefs.compLink = it })
        col.add(choice(tr("Раскладка клавиатуры", "Розкладка клавіатури", "Keyboard layout"), HidKeymap.LAYOUTS.entries.map { it.key to it.value }, prefs.hidLayout) { prefs.hidLayout = it })

        // из роли «Компьютер» раньше не было пути ни к общим настройкам (язык, обновления), ни к смене роли
        col.add(updateBanner(), 8f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings")) { startActivity(Intent(this, SettingsActivity::class.java)) })
        col.add(Ui.row(this, "pad", tr("Сменить роль", "Змінити роль", "Change role")) {
            // экран компьютера закрываем совсем: иначе телефон остался бы «мышью» и под именем TouchBridge в другой роли
            HidActivity.release()
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        })

        col.add(sectionTitle(tr("Курсор", "Курсор", "Pointer")))
        col.add(choice(tr("Скорость", "Швидкість", "Speed"), SPEEDS.map { it.first.toString() to it.second() }, nearest(SPEEDS.map { it.first }, prefs.compSpeed).toString()) { prefs.compSpeed = it.toFloat() })
        col.add(proGate(pro, choice(tr("Ускорение", "Прискорення", "Acceleration"), ACCELS.map { it.first.toString() to it.second() }, nearest(ACCELS.map { it.first }, prefs.compAccel).toString()) { prefs.compAccel = it.toFloat() }))

        col.add(sectionTitle(tr("Прокрутка", "Прокрутка", "Scrolling")))
        col.add(switch(tr("Естественная", "Природна", "Natural"), tr("Страница идёт за пальцами, как на Mac", "Сторінка йде за пальцями, як на Mac", "Content follows your fingers, like a Mac"), prefs.compNatural) { prefs.compNatural = it })
        col.add(choice(tr("Скорость прокрутки", "Швидкість прокрутки", "Scroll speed"), SCROLLS.map { it.first.toString() to it.second() }, nearest(SCROLLS.map { it.first }, prefs.compScroll).toString()) { prefs.compScroll = it.toFloat() })
        col.add(proGate(pro, switch(tr("Инерция", "Інерція", "Momentum"), tr("Отпустили на ходу — страница докатывается; касание останавливает", "Відпустили на ходу — сторінка докочується; дотик зупиняє", "Flick and let go — the page keeps gliding; a touch stops it"), prefs.compMomentum) { prefs.compMomentum = it }))

        col.add(sectionTitle(tr("Нажатия", "Натискання", "Clicks")))
        col.add(switch(tr("Долгое касание — правый клик", "Довгий дотик — правий клік", "Long press — right click"), tr("Правый клик есть всегда: касание двумя пальцами", "Правий клік є завжди: дотик двома пальцями", "Right click is always a two-finger tap too"), prefs.compLongRight) { prefs.compLongRight = it })
        col.add(proGate(pro, switch(tr("Перетаскивание тремя пальцами", "Перетягування трьома пальцями", "Three-finger drag"), tr("Как в macOS. Жесты окон тогда — четырьмя пальцами", "Як у macOS. Жести вікон тоді — чотирма пальцями", "Like macOS. Window gestures then use four fingers"), prefs.compThreeDrag) { prefs.compThreeDrag = it }))

        col.add(sectionTitle(tr("Жесты", "Жести", "Gestures")))
        val os = Computer.effective(prefs.compOs, null)
        col.add(Ui.row(this, null, trf("Жесты 3 и 4 пальцами · {0}", "Жести 3 і 4 пальцями · {0}", "3- and 4-finger gestures · {0}", osName(os)),
            if (pro) tr("Нажмите, чтобы настроить", "Натисніть, щоб налаштувати", "Tap to customize") else "🔒 Pro",
            Ui.icon(this, if (gesturesOpen) "close" else "chevron", 20f, C.DIM)) {
            if (!pro) { ProSheet.show(this); return@row }
            gesturesOpen = !gesturesOpen; build()
        })
        if (pro && gesturesOpen) gestureRows(os)

        col.add(sectionTitle(tr("Если не работает", "Якщо не працює", "If it doesn't work")))
        col.add(logRow())
        col.add(footer())
        setContentView(Ui.scroll(this, col))
    }

    private fun proRow(pro: Boolean): View = Ui.row(this, "sparkle",
        if (pro) "Too-Touch Pro" else tr("Too-Touch Pro — больше жестов", "Too-Touch Pro — більше жестів", "Too-Touch Pro — more gestures"),
        if (pro) tr("Включено", "Увімкнено", "On") else (Pro.price ?: tr("Разовая покупка", "Разова покупка", "One-time purchase")),
        Ui.icon(this, "chevron", 20f, C.DIM)) { ProSheet.show(this) }

    private fun gestureRows(os: String) {
        val custom = Computer.parse(prefs.compGestures(os)).toMutableMap()
        val threeDrag = prefs.compThreeDrag
        val card = Ui.card(this)
        for (f in listOf(3, 4)) {
            for (dir in listOf(TrackEngine.DIR_UP, TrackEngine.DIR_DOWN, TrackEngine.DIR_LEFT, TrackEngine.DIR_RIGHT)) {
                val k = Computer.key(f, dir)
                val a = custom[k] ?: Computer.defaults(os)[k] ?: Computer.A.NONE
                val arrow = when (dir) { TrackEngine.DIR_UP -> "↑"; TrackEngine.DIR_DOWN -> "↓"; TrackEngine.DIR_LEFT -> "←"; else -> "→" }
                val off = f == 3 && threeDrag
                card.addView(Ui.row(this, null, trf("{0} пальца {1}", "{0} пальці {1}", "{0} fingers {1}", f, arrow),
                    if (off) tr("Занято перетаскиванием", "Зайнято перетягуванням", "Used for dragging") else HidActivity.actionName(a)) {
                    if (off) return@row
                    val choices = Computer.choices(os)
                    AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                        .setTitle(trf("{0} пальца {1}", "{0} пальці {1}", "{0} fingers {1}", f, arrow))
                        .setSingleChoiceItems(choices.map { HidActivity.actionName(it) }.toTypedArray(), choices.indexOf(a)) { d, i ->
                            custom[k] = choices[i]
                            prefs.setCompGestures(os, Computer.format(custom))
                            d.dismiss(); build()
                        }.show()
                })
            }
        }
        col.add(card)
        col.add(Ui.button(this, trf("Как в {0} по умолчанию", "Як у {0} за замовчуванням", "{0} defaults", osName(os)), "refresh") {
            prefs.setCompGestures(os, ""); build()
        }, 10f)
    }

    /** Пункт Pro без Pro: виден, но нажатие открывает окно Pro. */
    private fun proGate(pro: Boolean, v: View): View {
        if (pro) return v
        v.alpha = 0.45f
        val wrap = android.widget.FrameLayout(this)
        wrap.addView(v)
        wrap.addView(View(this).apply { setOnClickListener { ProSheet.show(this@ComputerSettingsActivity) } }, android.widget.FrameLayout.LayoutParams(-1, -1))
        return wrap
    }

    private fun switch(title: String, sub: String?, value: Boolean, set: (Boolean) -> Unit): View {
        val sw = Switch(this).apply { isChecked = value; setOnCheckedChangeListener { _, b -> set(b) } }
        return Ui.row(this, null, title, sub, sw) { sw.toggle() }
    }

    private fun choice(title: String, options: List<Pair<String, String>>, current: String, set: (String) -> Unit): View {
        val name = options.firstOrNull { it.first == current }?.second ?: options.first().second
        return Ui.row(this, null, title, name, Ui.icon(this, "chevron", 20f, C.DIM)) {
            AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == current }) { d, i ->
                    set(options[i].first)
                    d.dismiss()
                    build()
                }.show()
        }
    }

    private fun nearest(list: List<Float>, v: Float): Float = list.minByOrNull { kotlin.math.abs(it - v) } ?: v

    companion object {
        private val SPEEDS: List<Pair<Float, () -> String>> = listOf(
            0.6f to { tr("Медленно", "Повільно", "Slow") },
            0.8f to { tr("Ниже среднего", "Нижче середнього", "Below normal") },
            1f to { tr("Обычно", "Звичайно", "Normal") },
            1.3f to { tr("Быстрее", "Швидше", "Faster") },
            1.7f to { tr("Быстро", "Швидко", "Fast") },
        )
        private val ACCELS: List<Pair<Float, () -> String>> = listOf(
            0f to { tr("Выключено — ровно за пальцем", "Вимкнено — рівно за пальцем", "Off — exactly with the finger") },
            0.35f to { tr("Мягкое", "М'яке", "Gentle") },
            0.6f to { tr("Как на Mac", "Як на Mac", "Like a Mac") },
            1f to { tr("Сильное", "Сильне", "Strong") },
        )
        private val SCROLLS: List<Pair<Float, () -> String>> = listOf(
            0.6f to { tr("Медленно", "Повільно", "Slow") },
            1f to { tr("Обычно", "Звичайно", "Normal") },
            1.5f to { tr("Быстрее", "Швидше", "Faster") },
            2.2f to { tr("Быстро", "Швидко", "Fast") },
        )
    }
}
