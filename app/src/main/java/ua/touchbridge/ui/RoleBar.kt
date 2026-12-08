package ua.touchbridge.ui

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.tr

/**
 * Шапка роли (1.9, просьба Алексея 08.12): в самом верху экрана роли — две крупные плитки.
 * Слева — кто этот телефон сейчас (залита синим, как выбранный режим): значок роли, «Этот телефон», роль и
 * её состояние («Подключено», «Жду пульт»…). Справа — «Сменить роль» со значком ⇄ и подсказкой, на что можно
 * сменить. Раньше «Сменить роль» была строкой внизу списка — её не находили.
 */
class RoleBar(private val a: Activity, role: String, onChange: (() -> Unit)? = null) {
    val view: LinearLayout = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
    private val status: TextView
    private val current: LinearLayout
    private val name = roleName(role)

    init {
        current = tile(true).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        current.addView(Ui.icon(a, roleIcon(role), 32f, C.BG))
        current.addView(Ui.text(a, tr("Этот телефон", "Цей телефон", "This phone"), 13f, C.BG).apply { alpha = 0.8f }, Ui.lp().apply { topMargin = a.dpi(12f) })
        current.addView(Ui.text(a, name, 20f, C.BG, Ui.bold).apply { maxLines = 2 }, Ui.lp().apply { topMargin = a.dpi(2f) })
        status = Ui.text(a, "", 13f, C.BG, Ui.bold).apply { maxLines = 2; visibility = View.GONE }
        current.addView(status, Ui.lp().apply { topMargin = a.dpi(4f) })
        current.contentDescription = tr("Этот телефон", "Цей телефон", "This phone") + ": " + name

        val change = tile(false).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (onChange != null) onChange()
                else a.startActivity(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true))
            }
        }
        val title = tr("Сменить роль", "Змінити роль", "Change role")
        val sub = others(role)
        change.addView(Ui.icon(a, "swap", 32f, C.TEXT))
        change.addView(Ui.text(a, title, 20f, C.TEXT, Ui.bold).apply { maxLines = 2 }, Ui.lp().apply { topMargin = a.dpi(12f) })
        change.addView(Ui.text(a, sub, 13f, C.DIM).apply { maxLines = 3 }, Ui.lp().apply { topMargin = a.dpi(4f) })
        change.contentDescription = "$title. $sub"

        view.addView(current, Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = a.dpi(6f) })
        view.addView(change, Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = a.dpi(6f) })
    }

    /** Состояние роли под её именем («Подключено», «Жду пульт»); пусто — строки нет. */
    fun status(s: CharSequence) {
        status.text = s
        status.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        current.contentDescription = tr("Этот телефон", "Цей телефон", "This phone") + ": " + name + (if (s.isEmpty()) "" else ". $s")
    }

    private fun tile(active: Boolean) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.TOP
        background = if (active) Ui.rounded(C.ACCENT, 24f, a) else Ui.pressable(Ui.rounded(C.CARD2, 24f, a))
        setPadding(a.dpi(18f), a.dpi(18f), a.dpi(18f), a.dpi(18f))
        minimumHeight = a.dpi(132f)
    }

    companion object {
        fun roleName(role: String) = when (role) {
            "screen" -> tr("Экран", "Екран", "Screen")
            "computer" -> tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad")
            else -> tr("Пульт", "Пульт", "Remote")
        }

        fun roleIcon(role: String) = when (role) {
            "screen" -> "screen_role"
            "computer" -> "laptop"
            else -> "pad"
        }

        /** На что можно сменить. */
        fun others(role: String) = when (role) {
            "screen" -> tr("Пульт или тачпад для компьютера", "Пульт або тачпад для комп'ютера", "Remote or computer trackpad")
            "computer" -> tr("Пульт или экран", "Пульт або екран", "Remote or screen")
            else -> tr("Экран или тачпад для компьютера", "Екран або тачпад для комп'ютера", "Screen or trackpad for a computer")
        }
    }
}
