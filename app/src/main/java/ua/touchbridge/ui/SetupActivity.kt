package ua.touchbridge.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Events
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.ui.Ui.add

/**
 * Первый шаг (1.6): все разрешения телефона — до выбора роли, на одном экране и одной кнопкой.
 * Когда всё дано, экран показывает «Всё готово» и сам закрывается — не висит; дальше выбор роли
 * (MainActivity), потом — состояние подключения на экране роли.
 *
 * Обязательное — доступ к устройствам поблизости (на Android 6–11 — местоположение для поиска Bluetooth)
 * и включённый Bluetooth. Уведомления и микрофон — по желанию: отказ не держит человека на этом экране.
 */
class SetupActivity : Base() {
    /** Пункт списка: что за разрешение, зачем оно и обязательное ли. */
    private class Item(val key: String, val picto: String, val title: String, val why: String, val perms: Array<String>, val required: Boolean)

    private lateinit var list: LinearLayout
    private lateinit var main: View
    private lateinit var mainLabel: TextView
    private lateinit var extra: LinearLayout
    private lateinit var head: LinearLayout
    private var closing = false

    private fun items(): List<Item> {
        val r = ArrayList<Item>()
        val nearby = Bt.permissions(forScan = true, forAdvertise = true)
        if (nearby.isNotEmpty()) r.add(
            if (Build.VERSION.SDK_INT >= 31) Item("nearby", "nearby", tr("Устройства поблизости", "Пристрої поблизу", "Nearby devices"),
                tr("Чтобы телефон стал мышью и нашёл компьютер или другой телефон", "Щоб телефон став мишею і знайшов комп'ютер або інший телефон",
                    "So the phone can act as a mouse and find a computer or another phone"), nearby, true)
            else Item("nearby", "nearby", tr("Местоположение", "Місцезнаходження", "Location"),
                tr("Android до 12 версии без него не ищет Bluetooth. Где вы, приложение не узнаёт", "Android до 12 версії без нього не шукає Bluetooth. Де ви, застосунок не дізнається",
                    "Before Android 12, Bluetooth search needs it. The app never learns where you are"), nearby, true))
        if (Build.VERSION.SDK_INT >= 33) r.add(Item("notify", "notify", tr("Уведомления", "Сповіщення", "Notifications"),
            tr("Видно, что связь держится, когда экран погашен", "Видно, що зв'язок тримається, коли екран вимкнено", "Shows the link stays on while the screen is off"),
            arrayOf(Manifest.permission.POST_NOTIFICATIONS), false))
        r.add(Item("mic", "mic", tr("Микрофон", "Мікрофон", "Microphone"),
            tr("Чтобы диктовать текст. Можно и без него", "Щоб диктувати текст. Можна й без нього", "To dictate text. Optional"),
            arrayOf(Manifest.permission.RECORD_AUDIO), false))
        return r
    }

    private fun granted(i: Item) = i.perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun asked(i: Item) = prefs.seen("perm_asked_" + i.key)
    private fun btOk() = Bt.adapter(this) == null || Bt.isOn(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = Ui.column(this)
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(LogoView(this).apply { mode = LogoView.Mode.IDLE }, LinearLayout.LayoutParams(dpi(32f), dpi(32f)).apply { rightMargin = dpi(8f) })
        brand.addView(Wordmark.view(this, 16f))
        col.add(brand)
        // шапка меняется: «Сначала — разрешения» → «Всё готово»
        head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(head, 24f)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(list, 20f)
        extra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(extra, 8f)
        col.addView(View(this), Ui.lp(-1, 0, 1f))
        main = Ui.button(this, tr("Разрешить всё", "Дозволити все", "Allow all"), primary = true) { onMain() }
        mainLabel = ((main as LinearLayout).getChildAt(0) as TextView)
        col.add(main, 20f)
        setContentView(Ui.scroll(this, col))
        Events.log("ui", "setup shown", "missing" to items().filter { !granted(it) }.joinToString(" ") { it.key }, "bt_on" to Bt.isOn(this))
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun required() = items().filter { it.required }
    private fun allRequiredOk() = required().all { granted(it) } && btOk()
    /** Готово: обязательное есть, а про остальное человека уже спросили (отказ — тоже ответ). */
    private fun finished() = allRequiredOk() && items().all { granted(it) || asked(it) }

    private fun render() {
        head.removeAllViews()
        list.removeAllViews()
        extra.removeAllViews()
        val done = finished()
        if (done) {
            head.addView(Glass.picto(this, "done", 96f), LinearLayout.LayoutParams(dpi(96f), dpi(96f)))
            head.addView(Ui.title(this, tr("Всё готово", "Усе готово", "All set")), Ui.lp().apply { topMargin = dpi(12f) })
            head.addView(Ui.text(this, tr("Теперь выберите, что будет делать этот телефон.", "Тепер виберіть, що робитиме цей телефон.",
                "Now choose what this phone will do."), 16f, C.DIM), Ui.lp().apply { topMargin = dpi(6f) })
        } else {
            head.addView(Ui.title(this, tr("Сначала — разрешения", "Спочатку — дозволи", "First, permissions")))
            head.addView(Ui.text(this, tr("Это нужно один раз. Потом выберете, что будет делать телефон.", "Це потрібно один раз. Потім виберете, що робитиме телефон.",
                "You only do this once. Then you'll choose what this phone will do."), 16f, C.DIM), Ui.lp().apply { topMargin = dpi(6f) })
        }

        val all = items()
        // Bluetooth — сразу после доступа к устройствам: включить его можно, только когда доступ уже дан
        for ((n, i) in all.withIndex()) {
            list.add(row(i.picto, i.title, i.why, if (granted(i)) State.OK else if (asked(i) && !canAsk(i)) State.BLOCKED else if (asked(i)) State.NO else State.ASK) {
                if (!granted(i)) ask(listOf(i))
            }, if (n == 0) 0f else 10f)
            if (i.key == "nearby" && Bt.adapter(this) != null) list.add(row("bt", "Bluetooth",
                if (Bt.isOn(this)) tr("Включён", "Увімкнено", "On") else tr("Выключен — нажмите, чтобы включить", "Вимкнено — натисніть, щоб увімкнути", "Off — tap to turn on"),
                if (Bt.isOn(this)) State.OK else State.ASK, askLabel = tr("Включить", "Увімкнути", "Turn on")) { enableBt() }, 10f)
        }

        val nearby = all.firstOrNull { it.key == "nearby" }
        if (nearby != null && !granted(nearby) && asked(nearby)) {
            extra.add(Ui.text(this, tr("Без доступа к устройствам поблизости телефон не станет мышью и не найдёт другой телефон.",
                "Без доступу до пристроїв поблизу телефон не стане мишею і не знайде інший телефон.",
                "Without nearby devices access the phone can't act as a mouse or find another phone."), 13f, C.WARN), 6f)
        }
        // что-то обязательное не дали — можно идти дальше, но это решение человека, а не тупик
        if (!done && all.any { asked(it) }) extra.add(Ui.button(this, tr("Продолжить без этого", "Продовжити без цього", "Continue without it")) { close(skipped = true) }, 12f)

        mainLabel.text = when {
            done -> tr("Дальше", "Далі", "Next")
            all.any { !granted(it) && asked(it) && !canAsk(it) && it.required } -> tr("Открыть настройки", "Відкрити налаштування", "Open settings")
            all.all { granted(it) } && !btOk() -> tr("Включить Bluetooth", "Увімкнути Bluetooth", "Turn on Bluetooth")
            else -> tr("Разрешить всё", "Дозволити все", "Allow all")
        }
        // всё дано — показываем «Всё готово» и сами закрываемся (экран не должен висеть)
        if (done && !closing) {
            closing = true
            Events.log("ui", "setup done", "granted" to all.filter { granted(it) }.joinToString(" ") { it.key }, "bt_on" to Bt.isOn(this))
            main.postDelayed({ if (!isFinishing) close(skipped = false) }, AUTO_CLOSE_MS)
        }
    }

    private enum class State { OK, ASK, NO, BLOCKED }

    /** Строка разрешения: пиктограмма, что и зачем, справа — состояние. */
    private fun row(picto: String, title: String, why: String, st: State, askLabel: String = tr("Разрешить", "Дозволити", "Allow"), onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (st == State.OK) Glass.surface(this@SetupActivity, 24f) else Ui.glassPress(this@SetupActivity, 24f, strong = true)
            setPadding(dpi(12f), dpi(12f), dpi(16f), dpi(12f))
            minimumHeight = dpi(72f)
            contentDescription = "$title. $why"
            if (st != State.OK) { isClickable = true; setOnClickListener { onClick() } }
        }
        r.addView(Glass.picto(this, picto, 48f, dim = st == State.OK), LinearLayout.LayoutParams(dpi(48f), dpi(48f)).apply { rightMargin = dpi(12f) })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.text(this, title, 16f, C.TEXT, Ui.bold))
        t.addView(Ui.text(this, why, 13f, C.DIM))
        r.addView(t, Ui.lp(0, -2, 1f))
        r.addView(when (st) {
            State.OK -> Ui.icon(this, "check", 24f, C.OK).apply { contentDescription = tr("Разрешено", "Дозволено", "Allowed") }
            State.NO, State.BLOCKED -> Ui.text(this, tr("Не разрешено", "Не дозволено", "Not allowed"), 13f, C.WARN)
            State.ASK -> Ui.text(this, askLabel, 13f, C.ACCENT, Ui.bold)
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dpi(8f) })
        return r
    }

    /** Android ещё покажет окно разрешения (после «Больше не спрашивать» — только настройки приложения). */
    private fun canAsk(i: Item) = !asked(i) || i.perms.any { shouldShowRequestPermissionRationale(it) }

    private fun onMain() {
        if (finished()) { close(skipped = false); return }
        val all = items()
        val missing = all.filter { !granted(it) }
        val askable = missing.filter { canAsk(it) }
        when {
            askable.isNotEmpty() -> ask(askable)
            missing.any { it.required } -> openAppSettings()
            !btOk() -> enableBt()
            else -> close(skipped = false)
        }
    }

    private fun ask(items: List<Item>) {
        val one = items.singleOrNull()
        if (one != null && asked(one) && !canAsk(one)) { openAppSettings(); return }
        for (i in items) prefs.markSeen("perm_asked_" + i.key)
        requestPermissions(items.flatMap { it.perms.toList() }.distinct().toTypedArray(), REQ)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ) return
        // доступ дали, а Bluetooth выключен — сразу предложить включить (одним потоком, без лишнего нажатия)
        val nearby = items().firstOrNull { it.key == "nearby" }
        if ((nearby == null || granted(nearby)) && !btOk()) enableBt() else render()
    }

    private fun enableBt() {
        if (Bt.isOn(this)) { render(); return }
        val nearby = items().firstOrNull { it.key == "nearby" }
        if (nearby != null && !granted(nearby)) { ask(listOf(nearby)); return }
        Events.log("bt", "enable asked")
        try { startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT) }
        catch (_: Exception) { try { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {} }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BT) { Events.log("bt", "enable answer", "ok" to (resultCode == RESULT_OK)); render() }
    }

    private fun openAppSettings() {
        Events.log("perm", "app settings opened")
        try { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) } catch (_: Exception) {}
    }

    /** Экран сворачивается: дальше — выбор роли. */
    private fun close(skipped: Boolean) {
        if (isFinishing) return
        prefs.markSeen(DONE_KEY)
        if (skipped) Events.log("ui", "setup skipped", "missing" to items().filter { !granted(it) }.joinToString(" ") { it.key }, "bt_on" to Bt.isOn(this))
        setResult(RESULT_OK)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    companion object {
        private const val REQ = 41
        private const val REQ_BT = 42
        private const val AUTO_CLOSE_MS = 1_400L
        private const val DONE_KEY = "setup_16"

        /**
         * Показывать ли этот экран при запуске: впервые (пока его не прошли) — если чего-то не хватает;
         * потом — только если отозвали обязательный доступ к устройствам поблизости.
         */
        fun needed(ctx: Context, prefs: Prefs): Boolean {
            val nearby = Bt.permissions(forScan = true, forAdvertise = true)
            val nearbyOk = nearby.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            if (prefs.seen(DONE_KEY)) return !nearbyOk
            val others = ArrayList<String>()
            if (Build.VERSION.SDK_INT >= 33) others.add(Manifest.permission.POST_NOTIFICATIONS)
            others.add(Manifest.permission.RECORD_AUDIO)
            val othersOk = others.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            val btOk = Bt.adapter(ctx) == null || Bt.isOn(ctx)
            if (nearbyOk && othersOk && btOk) { prefs.markSeen(DONE_KEY); return false }
            return true
        }
    }
}
