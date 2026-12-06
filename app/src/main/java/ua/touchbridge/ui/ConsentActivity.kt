package ua.touchbridge.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import ua.touchbridge.BuildConfig
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.screen.ControlService
import ua.touchbridge.ui.Ui.add

/**
 * Раскрытие и согласие перед службой спецвозможностей (правила Google Play, 1.2): что служба делает и что
 * читает — до перехода в системные настройки. «Согласен» запоминает версию текста и время, «Не сейчас»
 * ничего не включает. Без согласия служба не принимает пульт, даже если её включили в обход приложения.
 */
class ConsentActivity : Base() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = Ui.column(this)
        col.add(Ui.icon(this, "screen_role", 48f, C.ACCENT).apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.START }, 8f)
        col.add(Ui.title(this, tr("Разрешите Too-Touch управлять этим устройством", "Дозвольте Too-Touch керувати цим пристроєм", "Allow Too-Touch to control this device")), 16f)
        col.add(Ui.text(this, tr(
            "Too-Touch использует службу спецвозможностей, чтобы нажимать, листать, прокручивать и печатать на этом устройстве — только по командам с вашего сопряжённого пульта. Сам по себе он ничего не делает.",
            "Too-Touch використовує службу спеціальних можливостей, щоб натискати, гортати, прокручувати й друкувати на цьому пристрої — лише за командами з вашого спареного пульта. Сам по собі він нічого не робить.",
            "Too-Touch uses the Accessibility Service to tap, swipe, scroll and type on this device — only on commands from your paired remote. It never acts on its own.",
        ), 15f), 12f)
        col.add(sectionTitle(tr("Что служба читает", "Що служба читає", "What it reads")))
        val items = arrayListOf(
            tr("текст в поле, где вы печатаете, — чтобы печатать с пульта (пароли — нет);", "текст у полі, де ви друкуєте, — щоб друкувати з пульта (паролі — ні);", "the text in the field you are typing in, so you can type from the remote (never passwords);"),
            tr("список установленных приложений — чтобы открывать их с пульта;", "список встановлених застосунків — щоб відкривати їх з пульта;", "the list of installed apps, so you can open them from the remote;"),
        )
        if (BuildConfig.STORE != "play") items.add(tr("картинку экрана — только пока включён «Мини-экран»;", "зображення екрана — лише поки увімкнено «Міні-екран»;", "a picture of the screen, only while Mini screen is on;"))
        items.add(tr("надписи на экране — чтобы проверить, что видео перелистнулось; это остаётся на этом устройстве.", "написи на екрані — щоб перевірити, що відео перегорнулося; це лишається на цьому пристрої.", "on-screen labels, to check that a swipe worked — this stays on this device."))
        for (s in items) col.add(Ui.text(this, "•  $s", 15f, C.DIM), 6f)
        col.add(Ui.text(this, tr(
            "В интернет и разработчику ничего не уходит. Данные идут только между вашими устройствами, в зашифрованном виде. Отключить можно в любой момент: Настройки → Спецвозможности.",
            "В інтернет і розробнику нічого не йде. Дані передаються лише між вашими пристроями, у зашифрованому вигляді. Вимкнути можна будь-коли: Налаштування → Спеціальні можливості.",
            "Nothing goes to the internet or to the developer. Data travels only between your devices, encrypted. You can turn it off at any time in Settings → Accessibility.",
        ), 15f), 14f)
        col.add(Ui.row(this, "help", tr("Политика конфиденциальности", "Політика конфіденційності", "Privacy policy"), null) { openUrl(PRIVACY_URL) }, 8f)

        // «Согласен» и «Не сейчас» — всегда на виду внизу, под большим пальцем (1.7): раньше их надо было
        // искать прокруткой под длинным текстом. Текст раскрытия — прямо над ними (правила Play соблюдены).
        val agree = Ui.button(this, tr("Согласен", "Згоден", "I agree"), "check", primary = true) {
            Consent.give(prefs)
            Consent.openSettings(this)
            Ui.toast(this, tr("Найдите Too-Touch → Вкл. → Разрешить, затем «Назад»", "Знайдіть Too-Touch → Увімк. → Дозволити, потім «Назад»", "Find Too-Touch → On → Allow, then press Back"))
            finish()
        }
        val later = Ui.button(this, tr("Не сейчас", "Не зараз", "Not now")) { finish() }
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val bottom = LinearLayout(this).apply {
            // горизонтально высоты мало — кнопки рядом, вертикально — друг под другом
            orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.BG)
            setPadding(dpi(Ui.PAD), dpi(12f), dpi(Ui.PAD), dpi(16f))
        }
        if (land) {
            bottom.addView(later, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dpi(12f) })
            bottom.addView(agree, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            bottom.addView(agree, Ui.lp())
            bottom.addView(later, Ui.lp().apply { topMargin = dpi(10f) })
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
        root.addView(Ui.scroll(this, col), Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(bottom, Ui.lp())
        setContentView(root)
    }

    companion object {
        const val PRIVACY_URL = "https://github.com/postsich-beep/touchbridge/blob/main/PRIVACY.md"
    }
}

/** Согласие на службу управления. Версию повышать, если по смыслу меняется текст раскрытия. */
object Consent {
    const val VERSION = 1

    fun given(p: Prefs): Boolean = p.a11yConsentVer >= VERSION

    fun give(p: Prefs) {
        p.a11yConsentAt = System.currentTimeMillis()
        p.a11yConsentVer = VERSION
    }

    /** Настройки спецвозможностей; на Pixel и чистом Android сразу подсвечивается пункт TouchBridge. */
    fun openSettings(ctx: Context) {
        val name = ComponentName(ctx, ControlService::class.java).flattenToString()
        val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", name)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", name) })
        try { ctx.startActivity(i) } catch (_: Exception) {
            try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
        }
    }

    /** Нет согласия — показать раскрытие; есть — сразу в настройки. */
    fun ask(ctx: Context) {
        if (given(Prefs(ctx))) openSettings(ctx) else ctx.startActivity(Intent(ctx, ConsentActivity::class.java))
    }
}
