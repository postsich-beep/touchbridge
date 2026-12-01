package ua.touchbridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ua.touchbridge.core.Bt
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.Computer
import ua.touchbridge.pad.Hid
import ua.touchbridge.pad.HidKeymap
import ua.touchbridge.pad.HidTrack
import ua.touchbridge.pad.Sched
import ua.touchbridge.pad.Speech
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.store.Pro
import ua.touchbridge.ui.Ui.add

/**
 * «Компьютер» (1.2): телефон — тачпад и клавиатура для компьютера, Mac или ТВ по Bluetooth (профиль HID,
 * Android 9+). На компьютере ничего ставить не нужно. Жесты — как на трекпаде MacBook (TrackEngine);
 * что делает жест на этой ОС — HidTrack и Computer. Экран минимальный: строка состояния, поле
 * тачпада и шесть кнопок внизу; всё остальное — в настройках компьютера.
 */
@SuppressLint("MissingPermission")
class HidActivity : Base(), Hid.Listener, HidTrack.Ui {
    private val main = Handler(Looper.getMainLooper())
    private var hid: Hid? = null
    private var track: HidTrack? = null
    private lateinit var engine: TrackEngine
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var dot: View
    private lateinit var proPill: TextView
    private lateinit var connectBox: LinearLayout
    private lateinit var hosts: LinearLayout
    private lateinit var surface: TrackSurface
    private var proHintAt = 0L
    private val proListener: () -> Unit = { applySettings(); render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }

        // строка состояния: точка связи, имя компьютера и ОС, Pro, настройки
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(16f), dpi(10f), dpi(6f), dpi(6f)) }
        dot = View(this)
        bar.addView(dot, LinearLayout.LayoutParams(dpi(10f), dpi(10f)).apply { rightMargin = dpi(12f) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title = Ui.text(this, "", 16f, C.TEXT, Ui.bold).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        sub = Ui.text(this, "", 12f, C.DIM).apply { maxLines = 1 }
        texts.addView(title); texts.addView(sub)
        bar.addView(texts, Ui.lp(0, -2, 1f))
        proPill = Ui.text(this, "PRO", 12f, C.BG, Ui.bold).apply {
            background = Ui.pressable(Ui.rounded(C.ACCENT, 12f, this@HidActivity))
            setPadding(dpi(12f), dpi(5f), dpi(12f), dpi(5f))
            contentDescription = "TouchBridge Pro"
            setOnClickListener { proSheet() }
        }
        bar.addView(proPill, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(4f) })
        bar.addView(iconButton("help", tr("Жесты", "Жести", "Gestures")) { surface.hint = hintText() })
        bar.addView(iconButton("settings", tr("Настройки компьютера", "Налаштування комп'ютера", "Computer settings")) {
            // в свои настройки — связь с компьютером не рвём
            toSettings = true
            startActivity(Intent(this, ComputerSettingsActivity::class.java))
        })
        root.addView(bar)

        // как подключить — пока компьютер не подключён
        connectBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16f), dpi(4f), dpi(16f), dpi(8f)) }
        hosts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(connectBox)

        surface = TrackSurface(this)
        root.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))

        val keys = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dpi(6f), dpi(2f), dpi(6f), dpi(8f)) }
        fun key(icon: String, label: String, f: () -> Unit) = keys.addView(Ui.icon(this, icon, 24f).apply {
            setPadding(dpi(10f), dpi(10f), dpi(10f), dpi(10f))
            background = Ui.pressable(Ui.rounded(C.CARD, 14f, this@HidActivity, C.LINE, 1f))
            contentDescription = label
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(0, dpi(48f), 1f).apply { setMargins(dpi(3f), 0, dpi(3f), 0) })
        key("keyboard", tr("Напечатать текст", "Надрукувати текст", "Type text")) { typeDialog() }
        key("mic", tr("Диктовать", "Диктувати", "Dictate")) { dictate() }
        key("dots", tr("Клавиши", "Клавіші", "Keys")) { keysSheet() }
        key("play", tr("Пауза / воспроизведение", "Пауза / відтворення", "Play / pause")) { track?.perform(Computer.A.PLAY_PAUSE) }
        key("vol_down", tr("Тише", "Тихіше", "Volume down")) { track?.perform(Computer.A.VOL_DOWN) }
        key("vol_up", tr("Громче", "Гучніше", "Volume up")) { track?.perform(Computer.A.VOL_UP) }
        root.addView(keys)
        setContentView(root)

        val sched = object : Sched {
            override fun post(delayMs: Long, r: () -> Unit): Any { val run = Runnable { r() }; main.postDelayed(run, delayMs); return run }
            override fun cancel(token: Any?) { (token as? Runnable)?.let { main.removeCallbacks(it) } }
        }
        // классы профиля HID есть только в Android 9+, на старых даже не создаём их
        val h = if (Build.VERSION.SDK_INT >= 28) Hid(this, this) else null
        hid = h
        val t = if (h != null) HidTrack(h, this) else null
        track = t
        engine = TrackEngine(sched, t ?: object : ua.touchbridge.pad.TrackOut {
            override fun move(dx: Float, dy: Float) {}
            override fun button(b: Int, down: Boolean) {}
            override fun scroll(wx: Float, wy: Float) {}
            override fun zoom(step: Int) {}
            override fun swipe(fingers: Int, dir: Int) {}
            override fun tap(fingers: Int) {}
        })
        surface.engine = engine
        surface.onFirstTouch = { prefs.compHintsSeen = true }
        if (!prefs.compHintsSeen) surface.hint = hintText()
    }

    private fun iconButton(icon: String, label: String, f: () -> Unit) = Ui.icon(this, icon, 22f, C.DIM).apply {
        setPadding(dpi(13f), dpi(13f), dpi(13f), dpi(13f))
        background = Ui.pressable(Ui.rounded(0, 24f, this@HidActivity))
        contentDescription = label
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(dpi(48f), dpi(48f))
    }

    private var toSettings = false

    override fun onStart() {
        super.onStart()
        Pro.listen(proListener)
        applySettings()
        toSettings = false
        if (parked != null && parked === hid) {
            // вернулись из настроек компьютера — профиль Bluetooth так и работал
            parked = null
            render()
            return
        }
        if (Build.VERSION.SDK_INT < 28) {
            title.text = tr("Нужен Android 9 или новее", "Потрібен Android 9 або новіший", "Needs Android 9 or newer")
            surface.message = title.text.toString()
            return
        }
        if (!Bt.hasPermissions(this, forScan = false, forAdvertise = true)) {
            requestPermissions(Bt.permissions(forScan = false, forAdvertise = true), 1)
            return
        }
        hid?.start()
        render()
    }

    override fun onStop() {
        super.onStop()
        Pro.unlisten(proListener)
        engine.cancel()
        track?.reset()
        if (toSettings && hid != null) parked = hid else hid?.stop()
    }

    /** Настройки компьютера → движок и сочетания. */
    private fun applySettings() {
        val pro = Pro.unlocked
        engine.pro = pro
        engine.speed = prefs.compSpeed
        engine.accel = if (pro) prefs.compAccel else 0.6f
        engine.natural = prefs.compNatural
        engine.scrollSpeed = 1f
        engine.momentum = prefs.compMomentum
        engine.longPressRight = prefs.compLongRight
        engine.threeDrag = pro && prefs.compThreeDrag
        val t = track ?: return
        val os = currentOs()
        t.os = os
        t.pro = pro
        t.threeDrag = engine.threeDrag
        t.custom = Computer.parse(prefs.compGestures(os))
        t.notchDp = HidTrack.notchFor(prefs.compScroll)
    }

    private fun currentOs(): String = Computer.effective(prefs.compOs, hid?.host?.let { Bt.deviceName(it) })

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) { hid?.start(); render() }
    }

    override fun onHidState(registered: Boolean, host: BluetoothDevice?, connecting: Boolean) {
        if (host == null) { engine.cancel(); track?.reset() }
        applySettings()
        render()
    }

    override fun onHidError(msg: String) {
        title.text = tr("Не получилось", "Не вийшло", "Didn't work")
        sub.text = ""
        surface.message = trf("Этот телефон не поддерживает режим Bluetooth-мыши ({0})", "Цей телефон не підтримує режим Bluetooth-миші ({0})", "This phone does not support Bluetooth mouse mode ({0})", msg)
    }

    private fun osName(os: String): String = when (os) {
        Computer.MAC -> "macOS"
        Computer.WIN -> "Windows"
        Computer.LINUX -> "Linux"
        else -> tr("Телевизор", "Телевізор", "TV")
    }

    private fun render() {
        val h = hid ?: return
        val host = h.host
        val pro = Pro.unlocked
        proPill.visibility = if (pro) View.GONE else View.VISIBLE
        dot.background = Ui.rounded(if (host != null) C.OK else if (h.registered) C.WARN else C.BAD, 5f, this)
        val os = currentOs()
        if (host != null) {
            title.text = Bt.deviceName(host)
            sub.text = osName(os) + (if (prefs.compOs == "auto") " · " + tr("авто", "авто", "auto") else "") + (if (pro) " · Pro" else "")
            surface.message = null
            connectBox.visibility = View.GONE
            return
        }
        title.text = if (h.registered) tr("Компьютер не подключён", "Комп'ютер не підключено", "No computer connected") else tr("Запускаю…", "Запускаю…", "Starting…")
        sub.text = trf("Имя этого телефона: {0}", "Ім'я цього телефона: {0}", "This phone's name: {0}", Bt.myName(this))
        surface.message = null
        connectBox.visibility = View.VISIBLE
        connectBox.removeAllViews()
        connectBox.add(Ui.text(this, trf(
            "На компьютере, Mac или ТВ откройте настройки Bluetooth → «Добавить устройство» и выберите «{0}». Или нажмите на компьютер ниже, если он уже был подключён.",
            "На комп'ютері, Mac або ТВ відкрийте налаштування Bluetooth → «Додати пристрій» і виберіть «{0}». Або натисніть на комп'ютер нижче, якщо він уже підключався.",
            "On the computer, Mac or TV open Bluetooth settings → “Add device” and pick “{0}”. Or tap the computer below if it was connected before.",
            Bt.myName(this)), 14f, C.DIM))
        hosts.removeAllViews()
        hosts.addView(chipButton(tr("Сделать видимым (2 мин)", "Зробити видимим (2 хв)", "Make visible (2 min)"), primary = true) {
            try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)) } catch (_: Exception) {}
        })
        val bonded = try { Bt.adapter(this)?.bondedDevices?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
        // сначала то, что похоже на компьютер или ТВ: наушники и колонки в этом списке не нужны
        val sorted = bonded.sortedBy { d ->
            val cls = try { d.bluetoothClass?.majorDeviceClass ?: 0 } catch (_: Exception) { 0 }
            when (cls) { android.bluetooth.BluetoothClass.Device.Major.COMPUTER -> 0; android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO -> 2; else -> 1 }
        }
        for (d in sorted) hosts.addView(chipButton(Bt.deviceName(d)) { h.connect(d); Ui.toast(this, tr("Подключаюсь…", "Підключаюся…", "Connecting…")) })
        connectBox.add(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(hosts) }, 10f)
    }

    private fun chipButton(label: String, primary: Boolean = false, f: () -> Unit) = Ui.text(this, label, 14f, if (primary) C.BG else C.TEXT, Ui.bold).apply {
        background = Ui.pressable(if (primary) Ui.rounded(C.ACCENT, 18f, this@HidActivity) else Ui.rounded(C.CARD, 18f, this@HidActivity, C.LINE, 1f))
        setPadding(dpi(14f), dpi(9f), dpi(14f), dpi(9f))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(8f) }
        setOnClickListener { f() }
    }

    // ------------------------------------------------------------------ подсказки и Pro

    private fun hintText(): String {
        val base = tr(
            "1 палец — курсор · касание — клик\nКасание двумя — правый клик\nДва пальца — прокрутка\nКоснитесь дважды и ведите — перетащить",
            "1 палець — курсор · дотик — клік\nДотик двома — правий клік\nДва пальці — прокрутка\nТоркніться двічі й ведіть — перетягнути",
            "1 finger — pointer · tap — click\nTwo-finger tap — right click\nTwo fingers — scroll\nTap twice and slide — drag",
        )
        val more = tr(
            "\n\nPro: 3 пальца ↑ ↓ ← → — окна и рабочие столы · 4 пальца — свои действия · щипок — масштаб · касание тремя — средняя кнопка",
            "\n\nPro: 3 пальці ↑ ↓ ← → — вікна й робочі столи · 4 пальці — свої дії · щипок — масштаб · дотик трьома — середня кнопка",
            "\n\nPro: 3 fingers ↑ ↓ ← → — windows and desktops · 4 fingers — your own actions · pinch — zoom · three-finger tap — middle click",
        )
        return base + more
    }

    override fun showAction(a: Computer.A) { surface.flash(actionName(a)) }

    override fun showZoom(step: Int) { surface.flash(if (step > 0) "＋" else "－") }

    override fun proOnly(what: Int) {
        val now = System.currentTimeMillis()
        if (now - proHintAt < 20_000) return
        proHintAt = now
        surface.flash(if (what == TrackEngine.PRO_PINCH) tr("Масштаб щипком — в Pro", "Масштаб щипком — у Pro", "Pinch to zoom is in Pro")
        else tr("Жесты 3 и 4 пальцами — в Pro", "Жести 3 і 4 пальцями — у Pro", "3- and 4-finger gestures are in Pro"))
    }

    override fun haptic(kind: Int) {
        if (!prefs.haptics) return
        surface.performHapticFeedback(if (kind == TrackEngine.HAPTIC_CLICK) android.view.HapticFeedbackConstants.LONG_PRESS else android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun proSheet() = ProSheet.show(this)

    // ------------------------------------------------------------------ клавиши

    private fun keysSheet() {
        val os = currentOs()
        val pro = Pro.unlocked
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16f), dpi(8f), dpi(16f), dpi(8f)) }
        var row: LinearLayout? = null
        var dialog: AlertDialog? = null
        val keys = Computer.keys(os)
        for ((i, k) in keys.withIndex()) {
            if (i % 3 == 0) { row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; grid.addView(row) }
            val free = k in FREE_KEYS
            val label = keyName(k, os) + if (!free && !pro) " 🔒" else ""
            row!!.addView(Ui.text(this, label, 14f, if (!free && !pro) C.DIM else C.TEXT, Ui.bold).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                background = Ui.pressable(Ui.rounded(C.CARD, 12f, this@HidActivity, C.LINE, 1f))
                setPadding(dpi(4f), dpi(12f), dpi(4f), dpi(12f))
                setOnClickListener {
                    if (!free && !pro) { dialog?.dismiss(); proSheet(); return@setOnClickListener }
                    track?.key(k)
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dpi(3f), dpi(3f), dpi(3f), dpi(3f)) })
        }
        dialog = AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Клавиши", "Клавіші", "Keys") + " · " + osName(os))
            .setView(ScrollView(this).apply { addView(grid) })
            .setPositiveButton(tr("Готово", "Готово", "Done"), null)
            .show()
    }

    private fun keyName(k: Computer.Key, os: String): String {
        val cmd = if (os == Computer.MAC) "⌘" else "Ctrl+"
        return when (k) {
            Computer.Key.ESC -> "Esc"
            Computer.Key.ENTER -> if (os == Computer.TV) "OK" else "Enter ↵"
            Computer.Key.TAB -> "Tab ⇥"
            Computer.Key.BACKSPACE -> "⌫"
            Computer.Key.DELETE -> "Del ⌦"
            Computer.Key.UP -> "↑"
            Computer.Key.DOWN -> "↓"
            Computer.Key.LEFT -> "←"
            Computer.Key.RIGHT -> "→"
            Computer.Key.COPY -> tr("Копировать", "Копіювати", "Copy") + "\n" + cmd + "C"
            Computer.Key.PASTE -> tr("Вставить", "Вставити", "Paste") + "\n" + cmd + "V"
            Computer.Key.CUT -> tr("Вырезать", "Вирізати", "Cut") + "\n" + cmd + "X"
            Computer.Key.UNDO -> tr("Отменить", "Скасувати", "Undo") + "\n" + cmd + "Z"
            Computer.Key.REDO -> tr("Повторить", "Повторити", "Redo")
            Computer.Key.SELECT_ALL -> tr("Выделить всё", "Виділити все", "Select all")
            Computer.Key.FIND -> tr("Найти", "Знайти", "Find")
            Computer.Key.NEW_TAB -> tr("Новая вкладка", "Нова вкладка", "New tab")
            Computer.Key.CLOSE_TAB -> tr("Закрыть вкладку", "Закрити вкладку", "Close tab")
            Computer.Key.REOPEN_TAB -> tr("Вернуть вкладку", "Повернути вкладку", "Reopen tab")
            Computer.Key.REFRESH -> tr("Обновить", "Оновити", "Refresh")
            Computer.Key.SCREENSHOT -> tr("Снимок экрана", "Знімок екрана", "Screenshot")
            Computer.Key.LOCK -> tr("Заблокировать", "Заблокувати", "Lock")
            Computer.Key.APP_SWITCH -> tr("Другое окно", "Інше вікно", "Switch app")
        }
    }

    // ------------------------------------------------------------------ текст и голос

    private fun typeDialog() {
        val layout = prefs.hidLayout
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(20f), dpi(12f), dpi(20f), 0) }
        val input = EditText(this).apply { setTextColor(C.TEXT); hint = tr("Текст для компьютера", "Текст для комп'ютера", "Text for the computer") }
        box.addView(input)
        val lay = Ui.text(this, trf("Раскладка на компьютере: {0} (нажмите, чтобы сменить)", "Розкладка на комп'ютері: {0} (натисніть, щоб змінити)", "Keyboard layout on the computer: {0} (tap to change)",
            HidKeymap.LAYOUTS[layout] ?: layout), 13f, C.DIM).apply { setPadding(0, dpi(8f), 0, 0) }
        box.addView(lay)
        val d = AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setView(box)
            .setPositiveButton(tr("Напечатать", "Надрукувати", "Type")) { _, _ -> type(input.text.toString()) }
            .setNeutralButton("↵") { _, _ -> type(input.text.toString() + "\n") }
            .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
        lay.setOnClickListener { d.dismiss(); pickLayout { typeDialog() } }
    }

    private fun pickLayout(then: () -> Unit) {
        val codes = HidKeymap.LAYOUTS.keys.toList()
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Раскладка на компьютере", "Розкладка на комп'ютері", "Keyboard layout on the computer"))
            .setItems(HidKeymap.LAYOUTS.values.toTypedArray()) { _, i -> prefs.hidLayout = codes[i]; then() }.show()
    }

    private fun type(text: String) {
        val skipped = hid?.type(text, prefs.hidLayout) ?: 0
        if (skipped > 0) Ui.toast(this, trf("Пропущено символов: {0} — их нет на раскладке компьютера", "Пропущено символів: {0} — їх немає на розкладці комп'ютера", "Skipped characters: {0} — not on the computer's layout", skipped))
    }

    private var speech: Speech? = null

    private fun dictate() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        Ui.toast(this, tr("Говорите…", "Говоріть…", "Speak…"))
        speech?.stop()
        speech = Speech(this, object : Speech.Callback {
            override fun onListening() {}
            override fun onLevel(rms: Float) {}
            override fun onPartial(text: String) {}
            override fun onFinal(text: String) { type("$text ") }
            override fun onError(msg: String) { Ui.toast(this@HidActivity, msg) }
        }).also { it.start(prefs.voiceLang) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (hid?.host != null && prefs.volumeKeys) when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { track?.perform(Computer.A.VOL_UP); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { track?.perform(Computer.A.VOL_DOWN); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        speech?.stop()
        if (parked === hid) release()
        super.onDestroy()
    }

    companion object {
        /** Связь с компьютером, оставленная на время своих настроек. */
        @Volatile private var parked: Hid? = null

        /** Ни одного окна приложения не видно — отпустить Bluetooth-мышь (App). */
        fun release() { parked?.stop(); parked = null }

        /** Клавиши без Pro: то, без чего не обойтись (Esc, Enter, стрелки). */
        val FREE_KEYS = setOf(Computer.Key.ESC, Computer.Key.ENTER, Computer.Key.TAB, Computer.Key.BACKSPACE, Computer.Key.DELETE,
            Computer.Key.UP, Computer.Key.DOWN, Computer.Key.LEFT, Computer.Key.RIGHT)

        /** Название действия жеста для подписей и списков. */
        fun actionName(a: Computer.A): String = when (a) {
            Computer.A.NONE -> tr("Ничего", "Нічого", "Nothing")
            Computer.A.OVERVIEW -> tr("Обзор окон", "Огляд вікон", "Window overview")
            Computer.A.APP_WINDOWS -> tr("Окна приложения", "Вікна застосунку", "App windows")
            Computer.A.DESK_PREV -> tr("← Рабочий стол", "← Робочий стіл", "← Desktop")
            Computer.A.DESK_NEXT -> tr("Рабочий стол →", "Робочий стіл →", "Desktop →")
            Computer.A.SHOW_DESKTOP -> tr("Показать рабочий стол", "Показати робочий стіл", "Show desktop")
            Computer.A.APP_SWITCH -> tr("Другое приложение", "Інший застосунок", "Switch app")
            Computer.A.BACK -> tr("Назад", "Назад", "Back")
            Computer.A.FORWARD -> tr("Вперёд", "Вперед", "Forward")
            Computer.A.SEARCH -> tr("Поиск", "Пошук", "Search")
            Computer.A.MIDDLE_CLICK -> tr("Средняя кнопка", "Середня кнопка", "Middle click")
            Computer.A.PLAY_PAUSE -> tr("Пауза / воспроизведение", "Пауза / відтворення", "Play / pause")
            Computer.A.NEXT_TRACK -> tr("Следующий трек", "Наступний трек", "Next track")
            Computer.A.PREV_TRACK -> tr("Предыдущий трек", "Попередній трек", "Previous track")
            Computer.A.VOL_UP -> tr("Громче", "Гучніше", "Volume up")
            Computer.A.VOL_DOWN -> tr("Тише", "Тихіше", "Volume down")
            Computer.A.MUTE -> tr("Без звука", "Без звуку", "Mute")
            Computer.A.HOME -> tr("Домой", "Додому", "Home")
        }
    }
}
