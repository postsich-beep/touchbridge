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
import ua.touchbridge.pad.HidLink
import ua.touchbridge.pad.HidLe
import ua.touchbridge.pad.HidTrack
import ua.touchbridge.pad.ConnectFlow
import ua.touchbridge.pad.HostPolicy
import ua.touchbridge.pad.HostsStore
import ua.touchbridge.pad.KnownHosts
import ua.touchbridge.pad.Sched
import ua.touchbridge.pad.Speech
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.pad.VisibleAsk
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
    /** Прокрутка вокруг шагов подключения: в альбомной ориентации и на маленьких экранах они не помещаются. */
    private lateinit var connectScroll: android.widget.ScrollView
    private lateinit var keysRow: LinearLayout
    /** Знак Too-Touch над шагами подключения: пока ждём компьютер, точки бегут; ошибка — знак приглушён. */
    private lateinit var mark: LogoView
    /** Последняя ошибка канала (HidLe.OFF — Bluetooth выключен); сбрасывается, когда всё заработало. */
    private var lastError: String? = null
    private lateinit var surface: TrackSurface
    /** «Ваши компьютеры» в строке состояния — когда компьютер подключён и есть из чего выбирать (1.7). */
    private lateinit var hostsBtn: View
    /** Компьютер был подключён при прошлой перерисовке — успех («Подключено к …», вибрация) только при переходе. */
    private var wasHost = false
    /** Этап затянулся — перерисовать, чтобы показать подсказку. */
    private val stallCheck = Runnable { if (!isFinishing) render() }
    private var proHintAt = 0L
    /** Кнопки внизу, которые требуют Pro (метка «Pro» без него — см. applySettings). */
    private var proKeys: List<Pair<View, FreePro.F>> = emptyList()
    private val proListener: () -> Unit = { applySettings(); render() }
    /** Классический способ (1.8): экран сам просит Android сделать телефон видимым — без шага на телефоне. */
    private val vis = VisibleAsk()
    /** На экране шаги первого подключения классическим способом, профиль мыши готов: телефону нужно быть видимым. */
    private var needVisible = false
    /** Экран на переднем плане (окно Android можно открыть только поверх видимого экрана). */
    private var resumedNow = false
    private val visCheck = Runnable { maybeAskVisible() }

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
        sub = Ui.text(this, "", 12f, C.DIM).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        title.setOnClickListener { if (hid?.host != null) { diag = !diag; render() } }
        texts.addView(title); texts.addView(sub)
        bar.addView(texts, Ui.lp(0, -2, 1f))
        proPill = Ui.text(this, "PRO", 12f, C.BG, Ui.bold).apply {
            background = Ui.pressable(Ui.rounded(C.ACCENT, 12f, this@HidActivity))
            setPadding(dpi(12f), dpi(5f), dpi(12f), dpi(5f))
            contentDescription = "Too-Touch Pro"
            setOnClickListener { proSheet() }
        }
        // значок PRO на рабочем экране не показываем (система стиля 1.5): Pro — в настройках
        // 1.7: свои компьютеры — переключиться одним нажатием, не закрывая тачпад
        hostsBtn = iconButton("laptop", HostsView.title()) { hostsSheet() }.apply { visibility = View.GONE }
        bar.addView(hostsBtn)
        bar.addView(iconButton("help", tr("Жесты", "Жести", "Gestures")) { surface.hint = hintText() })
        bar.addView(iconButton("settings", tr("Настройки компьютера", "Налаштування комп'ютера", "Computer settings")) {
            // в свои настройки — связь с компьютером не рвём
            toSettings = true
            startActivity(Intent(this, ComputerSettingsActivity::class.java))
        })
        root.addView(bar)

        // как подключить — пока компьютер не подключён
        // (пока он не подключён, тачпад и клавиши скрыты: всё место — шагам, см. render)
        connectBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16f), dpi(4f), dpi(16f), dpi(16f)) }
        connectScroll = android.widget.ScrollView(this).apply { visibility = View.GONE; addView(connectBox, android.widget.FrameLayout.LayoutParams(-1, -2)) }
        root.addView(connectScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        surface = TrackSurface(this)
        root.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))

        val keys = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dpi(6f), dpi(2f), dpi(6f), dpi(8f)) }
        fun key(icon: String, label: String, f: () -> Unit) = keys.addView(Ui.icon(this, icon, 24f).apply {
            setPadding(dpi(10f), dpi(10f), dpi(10f), dpi(10f))
            background = Ui.pressable(Ui.rounded(C.CARD2, 14f, this@HidActivity))
            contentDescription = label
            // отклик полезен: человек смотрит на экран компьютера, а не на телефон
            setOnClickListener { if (prefs.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); f() }
        }, LinearLayout.LayoutParams(0, dpi(48f), 1f).apply { setMargins(dpi(3f), 0, dpi(3f), 0) })
        key("keyboard", tr("Напечатать текст", "Надрукувати текст", "Type text")) { typeDialog() }
        key("mic", tr("Диктовать", "Диктувати", "Dictate")) { dictate() }
        key("keys", tr("Клавиши", "Клавіші", "Keys")) { keysSheet() }
        key("play", tr("Пауза / воспроизведение", "Пауза / відтворення", "Play / pause")) { track?.perform(Computer.A.PLAY_PAUSE) }
        key("vol_down", tr("Тише", "Тихіше", "Volume down")) { track?.perform(Computer.A.VOL_DOWN) }
        key("vol_up", tr("Громче", "Гучніше", "Volume up")) { track?.perform(Computer.A.VOL_UP) }
        root.addView(keys)
        keysRow = keys
        proKeys = listOf(keys.getChildAt(0) to FreePro.F.TYPE_TEXT, keys.getChildAt(1) to FreePro.F.DICTATION)
        mark = LogoView(this).apply { mode = LogoView.Mode.SEARCH }
        setContentView(root)

        val sched = object : Sched {
            override fun post(delayMs: Long, r: () -> Unit): Any { val run = Runnable { r() }; main.postDelayed(run, delayMs); return run }
            override fun cancel(token: Any?) { (token as? Runnable)?.let { main.removeCallbacks(it) } }
        }
        // классы профиля HID есть только в Android 9+, на старых даже не создаём их
        val h = if (Build.VERSION.SDK_INT >= 28) Hid(this, this, HidLink.useLe(this, prefs)) else null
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
        openedAt = android.os.SystemClock.uptimeMillis()
        vis.opened()
        Pro.listen(proListener)
        ProGate.noticeTrialEnd(this)
        applySettings()
        toSettings = false
        val h = hid
        // способ подключения сменили в настройках (в том числе ушли оттуда «Домой» и вернулись) — экран заново,
        // с новым способом; старый канал остановится в onStop
        if (h != null && h.le != HidLink.useLe(this, prefs)) {
            if (parked === h) parked = null
            recreate()
            return
        }
        // чужой «припаркованный» канал (другой экземпляр экрана) — остановить: два сразу мешают друг другу
        if (parked != null && parked !== h) releaseNow()
        if (parked != null && parked === h) {
            // вернулись из настроек компьютера (или вернулись на экран, пока компьютер ещё держится, 1.7) —
            // профиль Bluetooth так и работал: курсор сразу, без переподключения
            parked = null
            main0.removeCallbacks(graceEnd)
            ua.touchbridge.core.Events.log("hid", "resumed", "connected" to (h?.host != null))
            wasHost = h?.host != null
            render()
            return
        }
        if (Build.VERSION.SDK_INT < 28) {
            title.text = tr("Нужен Android 9 или новее", "Потрібен Android 9 або новіший", "Needs Android 9 or newer")
            surface.message = title.text.toString()
            keysRow.visibility = View.GONE
            return
        }
        if (!Bt.hasPermissions(this, forScan = SCAN, forAdvertise = true)) {
            // сами спрашиваем один раз: если экран перезапустится после отказа, окно разрешения не должно
            // выскакивать по кругу — дальше только по кнопке «Разрешить»
            if (!askedPerm) { askedPerm = true; requestPermissions(Bt.permissions(forScan = SCAN, forAdvertise = true), 1) }
            else { lastError = PERM; render() }
            return
        }
        if (lastError == PERM) lastError = null
        wasHost = false
        hid?.start(openedAt)
        // компьютер выбрали в списке, и для него сменился способ подключения — ждать (звать) именно его
        pendingPick?.let { pendingPick = null; hid?.pick(it) }
        render()
        // в роли «Компьютер» обновление тоже скачивается заранее (ставится, когда приложение свернут)
        ua.touchbridge.update.Updater.prefetch(this)
    }

    /** Разрешение «Устройства поблизости»: спросить ещё раз или, если Android больше не спрашивает, — в настройки приложения. */
    private fun askPermission() {
        if (permDenied) {
            try { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))) } catch (_: Exception) {}
        } else requestPermissions(Bt.permissions(forScan = SCAN, forAdvertise = true), 1)
    }
    private var permDenied = false
    private var askedPerm = false

    override fun onResume() {
        super.onResume()
        resumedNow = true
        // вернулись на экран (или закрылось окно Android) — может, пора спросить видимость
        main.post(visCheck)
    }

    override fun onPause() {
        resumedNow = false
        main.removeCallbacks(visCheck)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        Pro.unlisten(proListener)
        engine.cancel()
        track?.reset()
        main.removeCallbacks(stallCheck)
        val h = hid
        when {
            toSettings && h != null -> parked = h
            // 1.7: компьютер подключён, экран закрыли (погасили, переключились на другое приложение) — связь держим
            // ещё [GRACE_MS]: вернулись — курсор сразу, без нового подключения; не вернулись — отпускаем
            h != null && h.host != null && !isFinishing && !isChangingConfigurations -> {
                parked = h
                ua.touchbridge.core.Events.log("hid", "kept for return", "grace_ms" to GRACE_MS)
            }
            else -> h?.stop()
        }
    }

    /** Когда экран открыли (для журнала: время этапов подключения). */
    private var openedAt = 0L

    /** Настройки компьютера → движок и сочетания. */
    private fun applySettings() {
        val pro = Pro.unlocked
        engine.pro = pro
        engine.speed = prefs.compSpeed
        // без Pro — то же ускорение, что по умолчанию в Pro: курсор такой же плавный (FreePro)
        engine.accel = FreePro.compAccel(pro, prefs.compAccel)
        engine.natural = prefs.compNatural
        engine.scrollSpeed = 1f
        engine.momentum = FreePro.compMomentum(pro, prefs.compMomentum)
        engine.longPressRight = prefs.compLongRight
        engine.threeDrag = FreePro.compThreeDrag(pro, prefs.compThreeDrag)
        for ((v, f) in proKeys) ProGate.mark(v, !FreePro.allowed(f, pro))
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
        if (requestCode == 2) {
            // микрофон для диктовки: разрешили — сразу слушаем, чтобы не казалось, что кнопка не работает
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) dictate()
            else Ui.toast(this, tr("Без микрофона голосовой ввод не работает", "Без мікрофона голосове введення не працює", "Voice input needs the microphone"))
            return
        }
        if (requestCode != 1) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            if (lastError == PERM) lastError = null
            hid?.start()
        } else {
            lastError = PERM
            // «Больше не спрашивать» — дальше только через настройки приложения
            permDenied = permissions.isNotEmpty() && permissions.none { shouldShowRequestPermissionRationale(it) }
        }
        render()
    }

    override fun onHidState(registered: Boolean, host: BluetoothDevice?, connecting: Boolean) {
        // экран закрыт, а компьютер ушёл — держать больше нечего (иначе телефон объявлялся бы в фоне)
        if (host == null && parked != null && parked === hid && (!toSettings || !ua.touchbridge.App.anyVisible)) { releaseNow(); return }
        if (host != null && !wasHost) connected(host)
        wasHost = host != null
        if (host == null) { engine.cancel(); track?.reset() }
        else {
            // роль запоминаем, когда компьютер действительно подключился: заглянуть сюда из «Тач-панели» — не значит
            // сменить роль телефона (иначе приложение дальше открывалось бы здесь)
            if (prefs.role != "computer") prefs.role = "computer"
            showSteps = false
        }
        // ошибка снимается, когда всё заработало: LE — когда телефон снова виден (объявление могло не начаться)
        val h = hid
        if (host != null || (registered && (h == null || !h.le || h.visible))) { if (lastError != PERM) lastError = null }
        applySettings()
        render()
    }

    override fun onHidError(msg: String) {
        lastError = msg
        render()
    }

    /** Компьютер подключился (1.7): ясное «Подключено к …» на тачпаде и лёгкая вибрация. */
    private fun connected(host: BluetoothDevice) {
        surface.flash(trf("Подключено к «{0}»", "Підключено до «{0}»", "Connected to “{0}”", Bt.deviceName(host)))
        if (prefs.haptics) window.decorView.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /**
     * Компьютер не принял телефон. 1.6: без шагов на телефоне и без его настроек Bluetooth — подключает компьютер,
     * телефон только ждёт; если сопряжение сорвалось, его повторяют на компьютере.
     */
    override fun onHidRefused(device: BluetoothDevice) {
        if (isFinishing) return
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Компьютер не принял телефон", "Комп'ютер не прийняв телефон", "The computer didn't accept the phone"))
            .setMessage(trf(
                "Добавьте «Too-Touch» на компьютере ещё раз и подтвердите запрос на обоих экранах.\n\nНе вышло снова — на компьютере удалите «Too-Touch» и «{0}» из устройств Bluetooth, если они там есть, и добавьте «Too-Touch» заново.",
                "Додайте «Too-Touch» на комп'ютері ще раз і підтвердьте запит на обох екранах.\n\nНе вийшло знову — на комп'ютері видаліть «Too-Touch» і «{0}» з пристроїв Bluetooth, якщо вони там є, і додайте «Too-Touch» заново.",
                "Add “Too-Touch” on the computer again and confirm the request on both screens.\n\nFailed again? On the computer, remove “Too-Touch” and “{0}” from Bluetooth devices, if listed, and add “Too-Touch” again.",
                realName()))
            .setPositiveButton(tr("Готово", "Готово", "Done"), null)
            .show()
    }

    private fun osName(os: String): String = when (os) {
        Computer.MAC -> "macOS"
        Computer.WIN -> "Windows"
        Computer.LINUX -> "Linux"
        else -> tr("Телевизор", "Телевізор", "TV")
    }

    /** Журнал (1.6): что человек видит на экране компьютера — заголовок состояния и ошибка, только при смене. */
    private var lastUi = ""

    private fun render() {
        renderNow()
        val t = title.text.toString()
        val key = t + "|" + (lastError ?: "")
        if (key != lastUi) {
            lastUi = key
            ua.touchbridge.core.Events.log("ui", "computer screen", "title" to t, "sub" to sub.text.toString().substringBefore('\n'), "error" to lastError)
        }
    }

    private fun renderNow() {
        needVisible = false
        val h = hid ?: return
        val host = h.host
        val pro = Pro.unlocked
        proPill.visibility = if (pro) View.GONE else View.VISIBLE
        main.removeCallbacks(stallCheck)
        hostsBtn.visibility = if (host != null && hostRows(h).size >= 2) View.VISIBLE else View.GONE
        // связь LE медленнее 16 мс — курсор идёт рывками: точка жёлтая, а интервал виден в строке ниже
        val slowLink = host != null && h.le && h.linkMs > ua.touchbridge.pad.LinkPace.SLOW_MS
        dot.background = Ui.rounded(if (host != null && !slowLink) C.OK else if (h.registered || slowLink) C.WARN else C.BAD, 5f, this)
        val os = currentOs()
        if (host != null) {
            title.text = Bt.deviceName(host)
            sub.text = osName(os) + (if (prefs.compOs == "auto") " · " + tr("авто", "авто", "auto") else "") +
                (if (h.le && h.linkMs > 0f) " · " + trf("связь {0} мс", "зв'язок {0} мс", "link {0} ms", Math.round(h.linkMs).toString()) else "") +
                // диагностика по нажатию на имя компьютера: по ней видно, где теряется плавность
                (if (diag) "\n" + trf("отчётов/с {0} · ответ {1} мс · повторов {2}", "звітів/с {0} · відповідь {1} мс · повторів {2}", "reports/s {0} · ack {1} ms · retries {2}",
                    h.rate.toString(), if (h.ackMs >= 0) h.ackMs.toString() else "–", h.retries.toString()) else "")
            if (diag) { title.removeCallbacks(diagTick); title.postDelayed(diagTick, 1_000) }
            surface.message = null
            connectScroll.visibility = View.GONE
            surface.visibility = View.VISIBLE
            keysRow.visibility = View.VISIBLE
            return
        }
        surface.message = null
        connectScroll.visibility = View.VISIBLE
        surface.visibility = View.GONE
        keysRow.visibility = View.GONE
        connectBox.removeAllViews()
        // один и тот же знак при каждой перерисовке — иначе бег точек начинался бы заново
        connectBox.addView(mark, LinearLayout.LayoutParams(dpi(88f), dpi(88f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(8f) })
        mark.mode = LogoView.Mode.OFFLINE
        if (lastError == HidLe.OFF && Bt.isOn(this)) lastError = null
        val err = lastError
        if (err == PERM) {
            title.text = tr("Нужно разрешение", "Потрібен дозвіл", "Permission needed")
            sub.text = ""
            connectBox.add(Ui.text(this, tr("Разрешите доступ к устройствам поблизости — без него телефон не может стать Bluetooth-мышью.",
                "Дозвольте доступ до пристроїв поблизу — без нього телефон не може стати Bluetooth-мишею.",
                "Allow access to nearby devices — without it the phone can't act as a Bluetooth mouse."), 14f, C.DIM))
            if (permDenied) {
                // Android больше не показывает окно разрешения — только через настройки приложения
                connectBox.add(Ui.text(this, tr("Откроются настройки приложения: Разрешения → «Устройства поблизости» → «Разрешить».",
                    "Відкриються налаштування застосунку: Дозволи → «Пристрої поблизу» → «Дозволити».",
                    "App settings will open: Permissions → “Nearby devices” → “Allow”."), 14f, C.DIM), 6f)
                connectBox.add(chips(chipButton(tr("Открыть настройки", "Відкрити налаштування", "Open settings"), primary = true) { askPermission() }), 10f)
            } else connectBox.add(chips(chipButton(tr("Разрешить", "Дозволити", "Allow"), primary = true) { askPermission() }), 10f)
            connectBox.add(roleRow(), 14f)
            return
        }
        if (!Bt.isOn(this)) {
            title.text = tr("Bluetooth выключен", "Bluetooth вимкнено", "Bluetooth is off")
            sub.text = ""
            connectBox.add(chips(chipButton(tr("Включить Bluetooth", "Увімкнути Bluetooth", "Turn on Bluetooth"), primary = true) {
                try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) { openBtSettings() }
            }))
            connectBox.add(roleRow(), 14f)
            return
        }
        if (err != null) {
            title.text = tr("Не получилось", "Не вийшло", "Didn't work")
            sub.text = ""
            connectBox.add(Ui.text(this, trf("Не удалось включить режим Bluetooth-мыши ({0}).", "Не вдалося ввімкнути режим Bluetooth-миші ({0}).", "Couldn't start Bluetooth mouse mode ({0}).", err) +
                " " + tr("Попробуйте ещё раз или другой способ подключения.", "Спробуйте ще раз або інший спосіб підключення.", "Try again or use the other connection method."), 14f, C.DIM))
            connectBox.add(chips(
                chipButton(tr("Повторить", "Повторити", "Try again"), primary = true) { lastError = null; hid?.stop(); hid?.start(); render() },
                chipButton(tr("Другой способ", "Інший спосіб", "Other method")) { switchLink() }), 10f)
            connectBox.add(roleRow(), 14f)
            return
        }

        val name = Bt.myName(this)
        val joining = h.connectingTo
        val st = h.stage
        // 1.7: знак живой, пока идёт работа: ждём — точки бегут туда-обратно; компьютер подключается — текут к монитору
        mark.mode = if (st.linking || joining != null) LogoView.Mode.FLOW else LogoView.Mode.SEARCH
        // 1.6: предупреждения «сначала удалите старое сопряжение» больше нет: оно срабатывало и тогда, когда компьютер
        // уже сопрягся как «Too-Touch» (Windows: «Устройство готово»). Такой компьютер телефон принимает сам (HidLe.adoptLater).
        // знакомый компьютер подключается сам — шаги первого подключения тогда только путают
        val known = if (showSteps || joining != null) null else waitingFor(h)
        when {
            joining != null -> {
                title.text = trf("Подключается {0}…", "Підключається {0}…", "Connecting {0}…", Bt.deviceName(joining))
                sub.text = tr("Подтвердите сопряжение на телефоне и компьютере", "Підтвердьте створення пари на телефоні й комп'ютері", "Confirm pairing on the phone and the computer")
            }
            !h.registered -> {
                title.text = tr("Запускаю…", "Запускаю…", "Starting…")
                sub.text = ""
            }
            known != null -> {
                title.text = trf("Жду «{0}»…", "Чекаю «{0}»…", "Waiting for “{0}”…", known.name)
                sub.text = tr("Подключится сам", "Підключиться сам", "Connects by itself")
            }
            else -> {
                title.text = tr("Компьютер не подключён", "Комп'ютер не підключено", "No computer connected")
                sub.text = ""
            }
        }

        // одна строка — что происходит сейчас (по событиям Bluetooth, не по таймеру), под ней — подсказка, если затянулось
        connectBox.add(Ui.text(this, stageText(st, h.visible, name), 16f, C.TEXT).apply { gravity = Gravity.CENTER })
        val hint = stallHint(h.hint(known != null), name)
        if (hint != null) connectBox.add(Ui.text(this, hint, 13f, C.DIM).apply { gravity = Gravity.CENTER }, 6f)
        val wait = h.stallIn()
        if (wait > 0) main.postDelayed(stallCheck, wait + 50)

        if (known != null) {
            val row = ArrayList<View>()
            if (!h.le) row.add(chipButton(tr("Подключить", "Підключити", "Connect"), primary = true) {
                h.pick(known.addr); Ui.toast(this, tr("Подключаюсь…", "Підключаюся…", "Connecting…"))
            })
            row.add(chipButton(tr("Не подключается?", "Не підключається?", "Not connecting?")) { troubleSheet() })
            row.add(chipButton(tr("Другой компьютер", "Інший комп'ютер", "Another computer")) { showSteps = true; render() })
            connectBox.add(chips(*row.toTypedArray()), 14f)
            hostsSection(h)
            connectBox.add(roleRow(), 14f)
            return
        }

        // как подключить — по шагам; кнопки ОС меняют шаг 1 (и профиль жестов — это та же настройка)
        connectBox.add(Ui.text(this, tr("Как подключить", "Як підключити", "How to connect"), 14f, C.TEXT, Ui.bold), 16f)
        val shown = Computer.effective(prefs.compOs, null)
        val oses = listOf(Computer.WIN, Computer.MAC, Computer.TV) + (if (shown == Computer.LINUX) listOf(Computer.LINUX) else emptyList())
        connectBox.add(chips(*oses.map { o ->
            chipButton(osName(o), primary = o == shown) { prefs.compOs = o; applySettings(); render() }
        }.toTypedArray()), 6f)
        var n = 0
        // 1.8: шага «Нажмите «Сделать видимым»» больше нет — классический способ сам просит Android (VisibleAsk)
        needVisible = !h.le && h.registered
        connectBox.add(step(++n, osStep(shown)), 6f)
        connectBox.add(step(++n, trf("В списке выберите «{0}»", "У списку виберіть «{0}»", "Pick “{0}” in the list", name)), 6f)
        connectBox.add(step(++n, tr("Подтвердите запрос на компьютере и на телефоне (на телефоне он может быть в уведомлениях)",
            "Підтвердьте запит на комп'ютері й на телефоні (на телефоні він може бути у сповіщеннях)",
            "Confirm the request on the computer and on the phone (on the phone it may be in notifications)")), 6f)
        // Swift Pair: Windows сам предлагает подключить устройство, которое объявляет себя рядом (см. HidLe)
        if (h.le && shown == Computer.WIN) connectBox.add(Ui.text(this, trf(
            "Windows может сам показать уведомление о новом устройстве «{0}» — тогда просто нажмите в нём «Подключить».",
            "Windows може сам показати сповіщення про новий пристрій «{0}» — тоді просто натисніть у ньому «Підключити».",
            "Windows may show its own notification about a new device “{0}” — then just click “Connect” in it.", name), 13f, C.DIM), 8f)
        connectBox.add(Ui.text(this, tr("В следующий раз компьютер подключится сам — просто откройте приложение.",
            "Наступного разу комп'ютер підключиться сам — просто відкрийте застосунок.",
            "Next time the computer connects by itself — just open the app."), 13f, C.DIM), 6f)

        val row = ArrayList<View>()
        // кнопка — только если сами уже спрашивали, а телефон не виден (отказ или видимость кончилась)
        if (vis.showButton(needVisible, h.visible)) row.add(chipButton(tr("Сделать видимым (5 мин)", "Зробити видимим (5 хв)", "Make visible (5 min)"), primary = true) {
            askVisible(auto = false)
        })
        row.add(chipButton(tr("Не появляется?", "Не з'являється?", "Not showing up?")) { troubleSheet() })
        if (!h.le) {
            // компьютеры, с которыми телефон уже сопряжён (и их нет в списке ниже): наушники и колонки здесь не нужны
            val listed = hostRows(h).map { it.addr }.toSet()
            val bonded = try { Bt.adapter(this)?.bondedDevices?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
            val sorted = bonded.filter { it.address.uppercase() !in listed }.sortedBy { d ->
                val cls = try { d.bluetoothClass?.majorDeviceClass ?: 0 } catch (_: Exception) { 0 }
                when (cls) { android.bluetooth.BluetoothClass.Device.Major.COMPUTER -> 0; android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO -> 2; else -> 1 }
            }
            for (d in sorted) row.add(chipButton(Bt.deviceName(d)) { h.connect(d); Ui.toast(this, tr("Подключаюсь…", "Підключаюся…", "Connecting…")) })
        }
        connectBox.add(chips(*row.toTypedArray()), 10f)
        hostsSection(h)
        connectBox.add(roleRow(), 14f)
        if (needVisible) { main.removeCallbacks(visCheck); main.post(visCheck) }
    }

    /** Классический способ: шаги на экране, телефон не виден — сами просим Android (не чаще, чем решит [VisibleAsk]). */
    private fun maybeAskVisible() {
        val h = hid ?: return
        if (!resumedNow || isFinishing || h.le) return
        if (!needVisible || h.host != null || h.connectingTo != null || lastError != null || !Bt.isOn(this)) return
        if (vis.shouldAuto(true, h.visible, android.os.SystemClock.uptimeMillis())) askVisible(auto = true)
    }

    /** Окно Android «Сделать телефон видимым для других устройств Bluetooth?» на [VisibleAsk.DURATION_S] секунд. */
    @Suppress("DEPRECATION")
    private fun askVisible(auto: Boolean) {
        vis.asking(android.os.SystemClock.uptimeMillis(), auto)
        ua.touchbridge.core.Events.log("hid", "ask visible", "auto" to auto, "s" to VisibleAsk.DURATION_S, "n" to vis.autos)
        try {
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, VisibleAsk.DURATION_S), REQ_VISIBLE)
        } catch (e: Exception) {
            ua.touchbridge.core.Events.log("hid", "ask visible failed", "error" to e.javaClass.simpleName)
            vis.answered(false)
        }
        render()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VISIBLE) return
        // разрешили — в ответе число секунд видимости; отказали — RESULT_CANCELED
        val allowed = resultCode != RESULT_CANCELED
        vis.answered(allowed)
        ua.touchbridge.core.Events.log("hid", "visible answer", "allowed" to allowed, "s" to (if (allowed) resultCode else null))
        render()
    }

    /** Строка этапа: что происходит прямо сейчас — простыми словами. */
    private fun stageText(st: ConnectFlow.Stage, visible: Boolean, name: String): String = when (st) {
        ConnectFlow.Stage.IDLE, ConnectFlow.Stage.STARTING -> tr("Готовим телефон…", "Готуємо телефон…", "Getting the phone ready…")
        ConnectFlow.Stage.LINKED -> tr("Компьютер подключается…", "Комп'ютер підключається…", "The computer is connecting…")
        ConnectFlow.Stage.SECURING -> tr("Защищаем связь…", "Захищаємо зв'язок…", "Securing the connection…")
        ConnectFlow.Stage.SETTING_UP -> tr("Почти готово…", "Майже готово…", "Almost ready…")
        ConnectFlow.Stage.VISIBLE, ConnectFlow.Stage.READY ->
            if (visible) trf("Компьютер видит телефон как «{0}»", "Комп'ютер бачить телефон як «{0}»", "Computers see this phone as “{0}”", name)
            else trf("Имя этого телефона: {0}", "Ім'я цього телефона: {0}", "This phone's name: {0}", name)
    }

    /** Этап затянулся — одна подсказка, что сделать на компьютере. */
    private fun stallHint(hint: ConnectFlow.Hint, name: String): String? = when (hint) {
        ConnectFlow.Hint.NONE -> null
        ConnectFlow.Hint.WAKE -> tr("Разбудите компьютер и проверьте, что на нём включён Bluetooth",
            "Розбудіть комп'ютер і перевірте, що на ньому ввімкнено Bluetooth", "Wake the computer and check that its Bluetooth is on")
        ConnectFlow.Hint.PICK -> trf("В списке выберите «{0}»", "У списку виберіть «{0}»", "Pick “{0}” in the list", name)
        ConnectFlow.Hint.CONFIRM -> tr("Подтвердите запрос на компьютере и на телефоне (на телефоне он может быть в уведомлениях)",
            "Підтвердьте запит на комп'ютері й на телефоні (на телефоні він може бути у сповіщеннях)",
            "Confirm the request on the computer and on the phone (on the phone it may be in notifications)")
        ConnectFlow.Hint.RETRY -> tr("На компьютере выключите и снова включите Bluetooth", "На комп'ютері вимкніть і знову ввімкніть Bluetooth",
            "On the computer, turn Bluetooth off and on again")
    }

    // ------------------------------------------------------------------ «Ваши компьютеры» (1.7)

    /** Строки списка: знакомые и ещё сопряжённые; бесплатно второй и следующие — с отметкой Pro. */
    private fun hostRows(h: Hid): List<HostPolicy.Row> {
        val near = h.nearby()
        // перенесённый из 1.6 компьютер мог сохраниться без имени (Bluetooth был выключен) — имя из Bluetooth
        return HostPolicy.rows(HostsStore.get(this), Pro.unlocked, h.host?.address, near.keys, HostsStore.bonded(this), near)
            .map { r ->
                if (r.name != r.addr) r
                else r.copy(name = near[r.addr] ?: try { Bt.adapter(this)?.getRemoteDevice(r.addr)?.let { Bt.deviceName(it) } ?: r.addr } catch (_: Exception) { r.addr })
            }
    }

    /** Список под шагами подключения — если есть хоть один знакомый компьютер. */
    private fun hostsSection(h: Hid) {
        val rows = hostRows(h)
        if (rows.isEmpty()) return
        connectBox.add(Ui.text(this, HostsView.title(), 14f, C.TEXT, Ui.bold), 20f)
        connectBox.add(HostsView.card(this, rows, { pickHost(it) }, { removeHost(it) }, { ProSheet.show(this) }), 8f)
    }

    /** Окно со списком, когда компьютер подключён: переключиться, не закрывая тачпад. */
    private fun hostsSheet() {
        val h = hid ?: return
        var dialog: AlertDialog? = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16f), dpi(8f), dpi(16f), 0) }
        fun fill() {
            box.removeAllViews()
            box.addView(HostsView.card(this, hostRows(h), { dialog?.dismiss(); pickHost(it) }, { removeHost(it); fill() }, { dialog?.dismiss(); ProSheet.show(this) }))
        }
        fill()
        dialog = AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(HostsView.title())
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(tr("Готово", "Готово", "Done"), null)
            .show()
    }

    /** Выбрать компьютер: другим способом подключения — переключить способ; этим — сразу к нему. */
    private fun pickHost(r: HostPolicy.Row) {
        val h = hid ?: return
        if ((r.link == KnownHosts.CLASSIC) == h.le) {
            prefs.compLink = if (r.link == KnownHosts.CLASSIC) HidLink.CLASSIC else HidLink.LE
            pendingPick = r.addr
            Ui.toast(this, trf("Способ подключения: {0}", "Спосіб підключення: {0}", "Connection method: {0}", linkName(!h.le)))
            recreate()
            return
        }
        showSteps = false
        h.pick(r.addr)
        render()
    }

    /** Убрать из списка — сразу, без вопросов: сам он больше мышью не станет (сопряжение остаётся — вернуть просто). */
    private fun removeHost(r: HostPolicy.Row) {
        val k = HostsStore.get(this)
        if (k.remove(r.addr)) HostsStore.save()
        ua.touchbridge.core.Events.log("hid", "computer removed", "addr" to ua.touchbridge.core.EventLog.mac(r.addr), "left" to k.all().size)
        render()
    }

    /** Кого ждём: выбранный, иначе свой (бесплатно) или последний этого способа (Pro); только ещё сопряжённые. */
    private fun waitingFor(h: Hid): KnownHosts.Host? {
        val bonded = HostsStore.bonded(this)
        val link = if (h.le) KnownHosts.LE else KnownHosts.CLASSIC
        val k = HostsStore.get(this)
        val w = HostPolicy.waitFor(k, link, Pro.unlocked, h.target, bonded) ?: return null
        if (bonded != null && w.addr !in bonded) return null
        // выбранный, которого нет в списке (убранный, «рядом»), — имя из Bluetooth
        if (w.name == w.addr) return w.copy(name = h.nearby()[w.addr] ?: Bt.adapter(this)?.let { a -> try { Bt.deviceName(a.getRemoteDevice(w.addr)) } catch (_: Exception) { null } } ?: w.addr)
        return w
    }

    /** Настоящее имя телефона в Bluetooth (пока открыт этот экран, он называется «TouchBridge»). */
    private fun realName(): String = prefs.btNameBackup.ifEmpty { Bt.myName(this) }

    /**
     * Выход из роли «Компьютер» — на виду, пока компьютер не подключён (потом — в настройках компьютера).
     * Под ним (1.6) — «Отправить журнал»: не подключается — файл разработчику вместо объяснений.
     */
    private fun roleRow(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.row(this, "pad", tr("Сменить роль", "Змінити роль", "Change role"), null, Ui.icon(this, "chevron", 20f, C.DIM)) {
            // 1.7: выбор роли сам собирает стопку после выбора (MainActivity), поэтому экран не закрываем —
            // «Назад» из выбора вернёт сюда; уйдя с экрана, телефон отпустит компьютер, как обычно
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true))
        })
        box.addView(logRow())
        return box
    }

    /** «Другой компьютер» — показать шаги первого подключения, хотя знакомый компьютер есть. */
    private var showSteps = false

    /** Диагностика связи во второй строке (включается нажатием на имя компьютера), обновляется раз в секунду. */
    private var diag = false
    private val diagTick = Runnable { if (diag && !isFinishing && hid?.host != null) render() }

    /** Ряд кнопок с прокруткой вбок (каждый раз новый — старый ряд уходит вместе с connectBox.removeAllViews). */
    private fun chips(vararg v: View): View {
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (x in v) line.addView(x)
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(line) }
    }

    /** Шаг инструкции: номер в кружке и текст. */
    private fun step(n: Int, text: String): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // номер — в тонком кружке: синий в системе стиля только для главного действия
        r.addView(Ui.text(this, n.toString(), 13f, C.TEXT, Ui.bold).apply {
            gravity = Gravity.CENTER
            background = Ui.rounded(0, 12f, this@HidActivity, C.DIM, 1f)
        }, LinearLayout.LayoutParams(dpi(24f), dpi(24f)).apply { rightMargin = dpi(12f) })
        r.addView(Ui.text(this, text, 16f, C.TEXT), Ui.lp(0, -2, 1f))
        return r
    }

    /** Где на этом компьютере добавляют Bluetooth-устройство. */
    private fun osStep(os: String): String = when (os) {
        Computer.MAC -> tr("На Mac откройте Системные настройки → Bluetooth", "На Mac відкрийте Системні параметри → Bluetooth", "On the Mac open System Settings → Bluetooth")
        Computer.TV -> tr("На телевизоре: Настройки → Пульты и аксессуары → добавить аксессуар", "На телевізорі: Налаштування → Пульти й аксесуари → додати аксесуар", "On the TV: Settings → Remotes & Accessories → pair an accessory")
        Computer.LINUX -> tr("На компьютере откройте настройки Bluetooth", "На комп'ютері відкрийте налаштування Bluetooth", "On the computer open Bluetooth settings")
        else -> tr("На компьютере: Параметры → Устройства → «Добавление Bluetooth или другого устройства» → Bluetooth (Windows 11: Bluetooth и устройства → «Добавить устройство»)",
            "На комп'ютері: Параметри → Пристрої → «Додати Bluetooth або інший пристрій» → Bluetooth (Windows 11: Bluetooth і пристрої → «Додати пристрій»)",
            "On the computer: Settings → Devices → “Add Bluetooth or other device” → Bluetooth (Windows 11: Bluetooth & devices → “Add device”)")
    }

    /** «Не появляется?» — частые причины и другой способ подключения. */
    private fun troubleSheet() {
        val h = hid ?: return
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Не появляется?", "Не з'являється?", "Not showing up?"))
            .setMessage(trf(
                "• Включите Bluetooth на компьютере, телефон держите рядом.\n• В Windows 11 в окне добавления нажмите «Показать все устройства», если он есть.\n• Компьютер уже знает этот телефон (под старым именем или как телефон)? Удалите его из списка Bluetooth на компьютере и добавьте заново как «{0}».\n• Не помогло — попробуйте другой способ подключения. Сейчас: {1}.",
                "• Увімкніть Bluetooth на комп'ютері, телефон тримайте поруч.\n• У Windows 11 у вікні додавання натисніть «Показати всі пристрої», якщо є.\n• Комп'ютер уже знає цей телефон (під старим ім'ям або як телефон)? Видаліть його зі списку Bluetooth на комп'ютері й додайте заново як «{0}».\n• Не допомогло — спробуйте інший спосіб підключення. Зараз: {1}.",
                "• Turn on Bluetooth on the computer and keep the phone nearby.\n• In Windows 11, select “Show all devices” in the add window if it's there.\n• Does the computer already know this phone (under its old name or as a phone)? Remove it from the computer's Bluetooth list and add it again as “{0}”.\n• Still nothing — try the other connection method. Now: {1}.",
                Bt.myName(this), linkName(h.le)))
            .setNeutralButton(tr("Другой способ", "Інший спосіб", "Other method")) { _, _ -> switchLink() }
            .setPositiveButton(tr("Готово", "Готово", "Done"), null)
            .show()
    }

    /** Переключить Bluetooth LE ↔ классический и начать заново. */
    private fun switchLink() {
        val toLe = hid?.le != true
        prefs.compLink = if (toLe) HidLink.LE else HidLink.CLASSIC
        Ui.toast(this, trf("Способ подключения: {0}", "Спосіб підключення: {0}", "Connection method: {0}", linkName(toLe)))
        recreate()
    }

    private fun openBtSettings() {
        try { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
    }

    /** Кнопка: главная — синяя с тёмным текстом, остальные — поверхность; высота не меньше 48, без рамок. */
    private fun chipButton(label: String, primary: Boolean = false, f: () -> Unit) = Ui.text(this, label, 16f, if (primary) C.BG else C.TEXT, Ui.bold).apply {
        background = Ui.buttonBg(this@HidActivity, primary)
        gravity = Gravity.CENTER
        minHeight = dpi(48f)
        setPadding(dpi(16f), dpi(10f), dpi(16f), dpi(10f))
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
        // подсказка, а не напоминание: не чаще раза в 2 минуты
        if (now - proHintAt < 120_000) return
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
            // Esc, Enter, стрелки — бесплатно; быстрые клавиши — Pro: видны с меткой «Pro» над названием
            val locked = !FreePro.allowed(FreePro.keyFeature(k), pro)
            row!!.addView(Ui.text(this, keyName(k, os), 14f, if (locked) C.DIM else C.TEXT, Ui.bold).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                background = Ui.pressable(Ui.rounded(C.CARD2, 14f, this@HidActivity))
                setPadding(dpi(4f), dpi(12f), dpi(4f), dpi(12f))
                if (locked) {
                    setCompoundDrawablesWithIntrinsicBounds(null, ProBadgeDrawable(this@HidActivity, C.BG, corner = false), null, null)
                    compoundDrawablePadding = dpi(4f)
                }
                setOnClickListener {
                    if (locked) { dialog?.dismiss(); proSheet(); return@setOnClickListener }
                    track?.key(k)
                }
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dpi(3f), dpi(3f), dpi(3f), dpi(3f)) })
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
        if (!ProGate.check(this, FreePro.F.TYPE_TEXT)) return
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
        if (!ProGate.check(this, FreePro.F.DICTATION)) return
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
        if (parked === hid) releaseNow()
        main.removeCallbacks(stallCheck)
        super.onDestroy()
    }

    companion object {
        /** Связь с компьютером, оставленная на время своих настроек (и, 1.7, на [GRACE_MS] после ухода с экрана). */
        @Volatile private var parked: Hid? = null
        /** Компьютер, выбранный в списке перед сменой способа подключения: выбрать его, когда экран пересоздан. */
        @Volatile private var pendingPick: String? = null
        private val main0 = Handler(Looper.getMainLooper())
        /** Сколько держать подключённый компьютер после ухода с экрана (погасили экран, открыли другое приложение). */
        const val GRACE_MS = 30_000L
        private val graceEnd = Runnable {
            if (parked != null) ua.touchbridge.core.Events.log("hid", "released after grace", "grace_ms" to GRACE_MS)
            releaseNow()
        }

        /**
         * Ни одного окна приложения не видно (App) или роль сменили (выбор роли, настройки компьютера) — отпустить
         * Bluetooth-мышь. 1.7: если приложение ушло в фон с подключённым компьютером — не сразу, а через [GRACE_MS]:
         * человек погасил экран или заглянул в сообщение и вернулся — курсор работает сразу, без нового подключения.
         * Смена роли (окно приложения видно) — сразу.
         */
        fun release() {
            val p = parked ?: return
            if (!ua.touchbridge.App.anyVisible && p.host != null) {
                main0.removeCallbacks(graceEnd)
                main0.postDelayed(graceEnd, GRACE_MS)
                return
            }
            releaseNow()
        }

        /** Отпустить сразу. */
        fun releaseNow() { main0.removeCallbacks(graceEnd); parked?.stop(); parked = null }

        /** Экран компьютера закрыт, но связь с компьютером ещё держится (настройки или [GRACE_MS] после ухода). */
        val holding: Boolean get() = parked != null

        /** Ошибка «нет разрешения Устройства поблизости» (своя, не от канала). */
        private const val PERM = "perm"
        /** Запрос видимости телефона (классический способ). */
        private const val REQ_VISIBLE = 3
        /** Android 12+: просим и «поиск» (та же группа «Устройства поблизости», отдельного окна нет) — нужен для окна сопряжения. */
        private val SCAN = Build.VERSION.SDK_INT >= 31

        /** Название способа подключения для подсказок и настроек. */
        fun linkName(le: Boolean): String = if (le) tr("Bluetooth LE — компьютер сам находит телефон-мышь", "Bluetooth LE — комп'ютер сам знаходить телефон-мишу", "Bluetooth LE — the computer finds the phone as a mouse")
            else tr("Классический Bluetooth — для старых компьютеров и ТВ", "Класичний Bluetooth — для старих комп'ютерів і ТВ", "Classic Bluetooth — for older computers and TVs")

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
