package ua.touchbridge.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import ua.touchbridge.core.L
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.HostPolicy
import ua.touchbridge.pad.KnownHosts
import java.text.SimpleDateFormat
import java.util.Date

/**
 * «Ваши компьютеры» (1.7): короткий список знакомых компьютеров с быстрым выбором — на экране компьютера, пока
 * компьютер не подключён, и в окне по значку компьютера, когда подключён. Строка: значок, имя, когда подключались
 * (или «Подключено» / «Рядом»), справа — «убрать» или отметка Pro (бесплатно второй и следующие компьютеры).
 * Система стиля 1.5: поверхность без рамки, скругления 24/14/8, акцент — только у подключённого.
 */
object HostsView {
    fun title(): String = tr("Ваши компьютеры", "Ваші комп'ютери", "Your computers")

    /** Карточка со строками; [onPick] — выбрать, [onRemove] — убрать, [onLocked] — компьютер только в Pro. */
    fun card(ctx: Context, rows: List<HostPolicy.Row>, onPick: (HostPolicy.Row) -> Unit, onRemove: (HostPolicy.Row) -> Unit, onLocked: () -> Unit): LinearLayout {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(C.CARD, 24f, ctx)
            setPadding(ctx.dpi(8f), ctx.dpi(6f), ctx.dpi(4f), ctx.dpi(6f))
        }
        for (r in rows) box.addView(row(ctx, r, onPick, onRemove, onLocked))
        return box
    }

    private fun row(ctx: Context, r: HostPolicy.Row, onPick: (HostPolicy.Row) -> Unit, onRemove: (HostPolicy.Row) -> Unit, onLocked: () -> Unit): View {
        val on = r.state == HostPolicy.State.CONNECTED
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(56f)
            setPadding(ctx.dpi(8f), ctx.dpi(6f), ctx.dpi(4f), ctx.dpi(6f))
            background = Ui.pressable(Ui.rounded(0, 14f, ctx))
            isClickable = true
            setOnClickListener { if (r.locked) onLocked() else if (!on) onPick(r) }
            contentDescription = r.name + ". " + sub(ctx, r) + if (r.locked) ". Pro" else ""
        }
        val fg = if (r.locked) C.DIM else C.TEXT
        line.addView(Ui.icon(ctx, "laptop", 24f, if (on) C.ACCENT else fg).apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = ctx.dpi(14f)
        })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(ctx, r.name, 16f, fg).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val s = sub(ctx, r)
        if (s.isNotEmpty()) texts.addView(Ui.text(ctx, s, 13f, if (on) C.ACCENT else C.DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        line.addView(texts, Ui.lp(0, -2, 1f))
        when {
            // только в Pro: отметка вместо «убрать»; нажатие — окно Pro
            r.locked -> line.addView(Ui.text(ctx, "🔒 Pro", 13f, C.TEXT, Ui.bold).apply {
                background = Ui.rounded(C.CARD2, 8f, ctx)
                setPadding(ctx.dpi(10f), ctx.dpi(5f), ctx.dpi(10f), ctx.dpi(5f))
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ctx.dpi(8f) })
            r.removable -> line.addView(Ui.icon(ctx, "close", 20f, C.DIM).apply {
                setPadding(ctx.dpi(14f), ctx.dpi(14f), ctx.dpi(14f), ctx.dpi(14f))
                background = Ui.pressable(Ui.rounded(0, 24f, ctx))
                contentDescription = tr("Убрать из списка", "Прибрати зі списку", "Remove from list") + ": " + r.name
                isClickable = true
                setOnClickListener { onRemove(r) }
                layoutParams = LinearLayout.LayoutParams(ctx.dpi(48f), ctx.dpi(48f))
            })
        }
        return line
    }

    /** Вторая строка: подключён, рядом или когда подключались; классический способ — с пометкой. */
    fun sub(ctx: Context, r: HostPolicy.Row): String = when (r.state) {
        HostPolicy.State.CONNECTED -> tr("Подключено", "Підключено", "Connected")
        HostPolicy.State.NEARBY -> tr("Рядом", "Поруч", "Nearby")
        HostPolicy.State.IDLE -> listOf(whenText(ctx, r.last),
            if (r.link == KnownHosts.CLASSIC) tr("классический Bluetooth", "класичний Bluetooth", "classic Bluetooth") else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** Когда подключались последний раз: «только что», «сегодня, 14:05», «вчера, 18:40» или дата. */
    fun whenText(ctx: Context, last: Long): String {
        val now = System.currentTimeMillis()
        val time = { SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a", L.locale).format(Date(last)) }
        return when (KnownHosts.whenOf(last, now)) {
            KnownHosts.When.NEVER -> ""
            KnownHosts.When.JUST_NOW -> tr("только что", "щойно", "just now")
            KnownHosts.When.TODAY -> trf("сегодня, {0}", "сьогодні, {0}", "today, {0}", time())
            KnownHosts.When.YESTERDAY -> trf("вчера, {0}", "вчора, {0}", "yesterday, {0}", time())
            KnownHosts.When.EARLIER -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, L.locale).format(Date(last))
        }
    }
}
