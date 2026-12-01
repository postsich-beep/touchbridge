package ua.touchbridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Crypto
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Lan
import ua.touchbridge.core.tr
import ua.touchbridge.screen.ControlService
import ua.touchbridge.screen.ScreenHub
import ua.touchbridge.ui.Ui.add

/**
 * Роль «Экран»: проверка всего, что нужно (служба, Bluetooth, батарея, особенности Xiaomi),
 * состояние подключения, крупный код сопряжения, список разрешённых тач-панелей.
 */
class ScreenActivity : Base() {
    private lateinit var logo: LogoView
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var codeText: TextView
    private lateinit var checks: LinearLayout
    private lateinit var padsBox: LinearLayout
    private lateinit var actions: LinearLayout
    private var askedDiscoverable = false
    private val hubListener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.role = "screen"
        val col = Ui.column(this, 20f)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        logo = LogoView(this)
        head.addView(logo, LinearLayout.LayoutParams(dpi(84f), dpi(84f)))
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(14f), 0, 0, 0) }
        ht.addView(Ui.title(this, tr("Экран", "Екран", "Screen")))
        statusTitle = Ui.text(this, "", 16f, C.TEXT, Ui.bold)
        statusSub = Ui.text(this, "", 13f, C.DIM)
        ht.addView(statusTitle)
        ht.addView(statusSub)
        head.addView(ht, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.add(head)
        col.add(updateBanner(), 12f)

        codeText = Ui.text(this, "", 48f, C.TEXT, Ui.bold).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            letterSpacing = 0.08f
            background = Ui.rounded(C.CARD, 22f, this@ScreenActivity, C.ACCENT, 2f)
            setPadding(0, dpi(16f), 0, dpi(16f))
        }
        col.add(codeText, 14f)

        actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(actions, 10f)

        col.add(sectionTitle(tr("Подготовка", "Підготовка", "Setup")), 8f)
        checks = Ui.card(this)
        col.add(checks)

        col.add(sectionTitle(tr("Тач-панели с доступом", "Тач-панелі з доступом", "Allowed touchpads")), 8f)
        padsBox = Ui.card(this)
        col.add(padsBox)

        col.add(sectionTitle(tr("Ещё", "Ще", "More")), 8f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings")) { startActivity(Intent(this, SettingsActivity::class.java)) })
        col.add(Ui.row(this, "pad", tr("Сменить роль", "Змінити роль", "Change role"),
            tr("Сделать это устройство тач-панелью", "Зробити цей пристрій тач-панеллю", "Make this device the touchpad")) {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true))
        })
        col.add(Ui.row(this, "help", tr("Как пользоваться", "Як користуватися", "How to use")) { info("TouchBridge", Help.howItWorks) })
        col.add(footer())
        setContentView(Ui.scroll(this, col))
    }

    override fun onResume() {
        super.onResume()
        ScreenHub.listen(hubListener)
        ScreenHub.service?.applyRole()
        if (prefs.pads.isEmpty()) ScreenHub.openPairing()
        render()
        // сначала — раскрытие и согласие (правила Play), потом системные окна разрешений
        if (!Consent.given(prefs)) {
            if (!askedConsent) { askedConsent = true; startActivity(Intent(this, ConsentActivity::class.java)) }
            return
        }
        // один раз сами спрашиваем нужные разрешения: Bluetooth и уведомление о подключении
        if (!askedPerms) {
            askedPerms = true
            val need = Bt.permissions(forScan = false, forAdvertise = true).toMutableList()
            if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
            val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), REQ_BT); return }
        }
        if (!serviceOn()) askService() else maybeAskDiscoverable()
    }

    private var askedPerms = false
    private var askedConsent = false

    override fun onPause() {
        super.onPause()
        ScreenHub.unlisten(hubListener)
    }

    private fun serviceOn() = ControlService.isEnabled(this) && ScreenHub.service != null
    private fun btPerm() = Bt.hasPermissions(this, forScan = false, forAdvertise = true)

    /** Первый запуск: сделать экран видимым для поиска, когда всё готово. */
    private fun maybeAskDiscoverable() {
        if (askedDiscoverable || !serviceOn() || !Bt.isOn(this) || !btPerm()) return
        if (prefs.pads.isNotEmpty() && !ScreenHub.pairingOpen) return
        askedDiscoverable = true
        makeDiscoverable()
    }

    @SuppressLint("MissingPermission")
    private fun makeDiscoverable() {
        try {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        } catch (_: Exception) {}
    }

    private fun render() {
        val s = ScreenHub.snap
        val on = serviceOn()
        logo.mode = when {
            !on -> LogoView.Mode.OFFLINE
            s.state == ScreenHub.St.CONNECTED -> LogoView.Mode.LINKED
            else -> LogoView.Mode.SEARCH
        }
        val via = if (s.kind == "lan") "Wi‑Fi" else "Bluetooth"
        when {
            !on -> {
                statusTitle.text = tr("Служба выключена", "Службу вимкнено", "Service is off")
                statusSub.text = tr("Включите её ниже — без неё управлять нельзя", "Увімкніть її нижче — без неї керувати не можна", "Turn it on below — it is required")
            }
            s.state == ScreenHub.St.CONNECTED -> {
                statusTitle.text = tr("Подключено", "Підключено", "Connected")
                statusSub.text = s.padName + " · " + via
            }
            s.state == ScreenHub.St.PAIRING -> {
                statusTitle.text = tr("Введите код на тач-панели", "Введіть код на тач-панелі", "Enter the code on the touchpad")
                statusSub.text = s.padName
            }
            else -> {
                statusTitle.text = tr("Жду тач-панель", "Чекаю тач-панель", "Waiting for the touchpad")
                statusSub.text = tr("Имя для поиска: ", "Ім'я для пошуку: ", "Name in search: ") + Bt.myName(this)
            }
        }
        codeText.visibility = if (s.code != null) View.VISIBLE else View.GONE
        codeText.text = s.code?.let { Crypto.pretty(it) } ?: ""

        actions.removeAllViews()
        if (on && s.state == ScreenHub.St.CONNECTED) {
            actions.add(Ui.button(this, tr("Отключить панель", "Відключити панель", "Disconnect the touchpad"), "close") { ScreenHub.service?.disconnect() })
        } else if (on) {
            val open = ScreenHub.pairingOpen
            actions.add(Ui.button(this,
                if (open) tr("Сделать видимым (5 мин)", "Зробити видимим (5 хв)", "Make visible (5 min)")
                else tr("Подключить новую тач-панель", "Підключити нову тач-панель", "Connect a new touchpad"),
                "add", primary = !open) {
                ScreenHub.openPairing()
                makeDiscoverable()
                render()
            })
            val ips = Lan.myAddresses()
            if (prefs.lanEnabled && s.lanPort > 0 && ips.isNotEmpty()) {
                actions.add(Ui.caption(this, "Wi‑Fi: " + ips.joinToString(", ") { "$it:${s.lanPort}" }).apply { gravity = Gravity.CENTER }, 8f)
            }
        }
        renderChecks(on)
        renderPads()
    }

    private fun checkRow(ok: Boolean, title: String, sub: String, button: String?, onClick: () -> Unit): View {
        val mark = Ui.icon(this, if (ok) "check" else "close", 22f, if (ok) C.OK else C.WARN)
        val trailing: View? = if (!ok && button != null) Ui.text(this, button, 14f, C.ACCENT, Ui.bold).apply {
            setPadding(dpi(12f), dpi(8f), dpi(4f), dpi(8f))
        } else null
        val r = Ui.row(this, null, title, sub, trailing, if (ok) null else onClick)
        r.addView(mark, 0)
        (mark.layoutParams as LinearLayout.LayoutParams).rightMargin = dpi(14f)
        return r
    }

    private fun renderChecks(on: Boolean) {
        checks.removeAllViews()
        checks.addView(checkRow(on, tr("Служба управления", "Служба керування", "Control service"),
            if (on) tr("Включена", "Увімкнена", "Enabled") else tr("Спецвозможности → TouchBridge → Вкл.", "Спец. можливості → TouchBridge → Увімк.", "Accessibility → TouchBridge → On"),
            tr("Включить", "Увімкнути", "Turn on")) {
            Consent.ask(this)
        })
        // «Ограниченные настройки» бывают только у установленного не из Play
        if (!on && Build.VERSION.SDK_INT >= 33 && !fromPlay()) {
            checks.addView(Ui.row(this, null, tr("Переключатель серый?", "Перемикач сірий?", "Switch greyed out?"),
                tr("Откройте сведения о приложении → ⋮ → «Разрешить ограниченные настройки»",
                    "Відкрийте відомості про застосунок → ⋮ → «Дозволити обмежені налаштування»",
                    "Open app info → ⋮ → “Allow restricted settings”")) {
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            })
        }
        val btOn = Bt.isOn(this)
        val perm = btPerm()
        checks.addView(checkRow(btOn && perm, "Bluetooth",
            when { !perm -> tr("Нужно разрешение «Устройства поблизости»", "Потрібен дозвіл «Пристрої поблизу»", "Needs the “Nearby devices” permission")
                !btOn -> tr("Выключен", "Вимкнено", "Off")
                else -> tr("Готов", "Готово", "Ready") },
            if (!perm) tr("Разрешить", "Дозволити", "Allow") else tr("Включить", "Увімкнути", "Turn on")) {
            if (!perm) requestPermissions(Bt.permissions(forScan = false, forAdvertise = true), REQ_BT)
            else enableBt()
        })
        if (Build.VERSION.SDK_INT >= 33) {
            val n = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            checks.addView(checkRow(n, tr("Уведомление о подключении", "Сповіщення про підключення", "Connection notification"),
                tr("Необязательно: видно, кто подключён, и кнопка «Отключить»", "Необов'язково: видно, хто підключений, і кнопка «Відключити»", "Optional: shows who is connected, with a Disconnect button"),
                tr("Разрешить", "Дозволити", "Allow")) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF) })
        }
        if (Build.VERSION.SDK_INT >= 23) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            val play = ua.touchbridge.BuildConfig.STORE == "play"
            val ok = pm.isIgnoringBatteryOptimizations(packageName)
            checks.addView(checkRow(ok, tr("Батарея без ограничений", "Батарея без обмежень", "Unrestricted battery"),
                tr("Чтобы система не усыпляла связь", "Щоб система не присипляла зв'язок", "So the system does not put the link to sleep"),
                tr("Разрешить", "Дозволити", "Allow")) {
                // сборка для Play без прямого запроса (правила Play): открываем список, там «Без ограничений»
                try {
                    if (play) throw IllegalStateException()
                    @SuppressLint("BatteryLife")
                    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                    startActivity(i)
                } catch (_: Exception) {
                    if (play) Ui.toast(this, tr("Найдите TouchBridge → «Без ограничений»", "Знайдіть TouchBridge → «Без обмежень»", "Find TouchBridge → “Unrestricted”"))
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
                }
            })
        }
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            checks.addView(Ui.row(this, "lab", tr("Xiaomi: автозапуск", "Xiaomi: автозапуск", "Xiaomi: autostart"),
                tr("Нажмите и разрешите автозапуск TouchBridge", "Натисніть і дозвольте автозапуск TouchBridge", "Tap and allow TouchBridge autostart")) {
                info("Xiaomi", Help.xiaomi)
                openMiuiAutostart()
            })
        }
    }

    private fun openMiuiAutostart() {
        val tries = listOf(
            Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )
        for (i in tries) try { startActivity(i); return } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun enableBt() {
        try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun renderPads() {
        padsBox.removeAllViews()
        val pads = prefs.pads.sortedByDescending { it.lastUsed }
        if (pads.isEmpty()) {
            padsBox.addView(Ui.caption(this, tr("Пока нет. Первая тач-панель подключится по коду.", "Поки немає. Перша тач-панель підключиться за кодом.", "None yet. The first touchpad connects with a code.")))
            return
        }
        for (p in pads) {
            padsBox.addView(Ui.row(this, "pad", p.name, tr("Нажмите, чтобы забыть", "Натисніть, щоб забути", "Tap to forget")) {
                android.app.AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                    .setTitle(p.name)
                    .setMessage(tr("Забыть эту тач-панель? Для нового подключения понадобится код.", "Забути цю тач-панель? Для нового підключення знадобиться код.", "Forget this touchpad? It will need a code to connect again."))
                    .setPositiveButton(tr("Забыть", "Забути", "Forget")) { _, _ -> prefs.forgetPad(p.id); render() }
                    .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
            })
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT) {
            ScreenHub.service?.kickBluetooth()
            if (btPerm() && !Bt.isOn(this)) enableBt()
        }
        render()
        if (!serviceOn()) askService() else maybeAskDiscoverable()
    }

    /** Один раз за открытие — подсказка включить службу управления с кнопкой в настройки. */
    private var askedService = false
    private fun askService() {
        if (askedService) return
        askedService = true
        if (!Consent.given(prefs)) return
        android.app.AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Включите службу управления", "Увімкніть службу керування", "Turn on the control service"))
            .setMessage(Help.accessibility)
            .setPositiveButton(tr("Открыть настройки", "Відкрити налаштування", "Open settings")) { _, _ -> Consent.openSettings(this) }
            .setNegativeButton(tr("Позже", "Пізніше", "Later"), null).show()
    }

    /** Установлено из Google Play (тогда «ограниченных настроек» нет). */
    private fun fromPlay(): Boolean = try {
        val inst = if (Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(packageName).installingPackageName
        else @Suppress("DEPRECATION") packageManager.getInstallerPackageName(packageName)
        inst == "com.android.vending"
    } catch (_: Exception) { false }

    companion object {
        private const val REQ_BT = 1
        private const val REQ_NOTIF = 2
    }
}
