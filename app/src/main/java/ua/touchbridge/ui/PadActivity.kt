package ua.touchbridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Act
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Lan
import ua.touchbridge.core.LanScanner
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.hex
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Pad
import ua.touchbridge.pad.PadController
import ua.touchbridge.pad.PadLinkService
import ua.touchbridge.pad.Sched
import ua.touchbridge.pad.TbSink
import ua.touchbridge.pad.Target
import ua.touchbridge.pad.HeadsetKeys
import ua.touchbridge.pad.HeadsetWatch
import ua.touchbridge.pad.MicReader
import ua.touchbridge.pad.VoiceEngine
import ua.touchbridge.pad.VoiceStore
import ua.touchbridge.voice.VoiceCmd
import ua.touchbridge.ui.Ui.add

/**
 * Роль «Тач-панель»: поиск экрана, ввод кода и сам пульт.
 *
 * Три режима — одинаковые вертикально и горизонтально: ① Экран (панель — сам экран), ② Мышь (курсор),
 * ③ Лента (любой свайп — шаг ленты). Горизонтально есть ещё ◫ «две зоны»: мышь и экран рядом, каждая под
 * своим большим пальцем. Пульт поворачивается только кнопкой ⟳ (не от наклона телефона); у каждого
 * положения свой запомненный режим.
 * Вертикально: плитки сверху, поверхность, переключатель режимов, плитки под большим пальцем.
 * Горизонтально: строка значков сверху, под ней колонка режимов у левого края и поверхность (или две зоны).
 * Правый верхний угол (1.1.11): ☀ «тусклый экран» телефона-экрана и 👁 «скрыть всё» — видны всегда, и в скрытом
 * режиме тоже (там всё остальное исчезает, касания и громкость работают).
 * 1.8: в скрытом режиме поверхность — весь экран пульта (кнопок там всё равно не видно), ☀ и 👁 лежат поверх
 * неё, по углам — тусклые уголки, свайп с ☀ / 👁 тоже идёт панели. В ③ свайп засчитывается и с плиток, и
 * с переключателя (SwipeRelay).
 */
class PadActivity : Base() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: CatchFrame
    private lateinit var connectBox: FrameLayout
    private lateinit var padBox: FeedCatchLayout
    private lateinit var statusName: TextView
    private lateinit var statusInfo: TextView
    private lateinit var statusDot: View
    private lateinit var bar: LinearLayout
    private lateinit var texts: LinearLayout
    private lateinit var barIcons: List<View>
    private lateinit var zones: LinearLayout
    private lateinit var tiles: TileBarView
    private lateinit var tilesBottom: TileBarView
    private lateinit var modeSwitch: ModeSwitchView
    /** Угол: ☀ тусклый экран телефона-экрана и 👁 скрыть / показать. */
    private lateinit var corner: LinearLayout
    /** Вертикально: слева от угла — строка состояния и под ней «?», настройки, выход. */
    private lateinit var barLeft: LinearLayout
    private lateinit var barRow1: LinearLayout
    private lateinit var barRow2: LinearLayout
    private lateinit var dimBtn: CornerButton
    private lateinit var eyeBtn: CornerButton
    private lateinit var touchpad: TouchpadView
    private lateinit var engine: GestureEngine
    lateinit var controller: PadController
        private set
    /** Вторая зона (◫ «две зоны», режим «Экран»): своя поверхность, свой движок, своя отправка. */
    private lateinit var swipePad: TouchpadView
    private lateinit var swipeEngine: GestureEngine
    private lateinit var swipeController: PadController
    /** Пульт сейчас горизонтальный. */
    private var land = false
    /** Режим текущего положения: "touch", "mouse", "feed", "voice" или "zones"; без Pro работает только «mouse». */
    private val mode: String get() = FreePro.padMode(if (land) prefs.modeLandscape else prefs.modePortrait, ProGate.pro)
    /** ③ Лента или ④ Голос: касания листают ленту (в «Голосе» — как в «Ленте»). */
    private val feedLike: Boolean get() = mode == "feed" || mode == "voice"
    private var voice: VoicePanel? = null
    /** Гарнитура на пульте: вставлена ли, и запасной путь её кнопок (по смене громкости). */
    private val headset by lazy {
        HeadsetWatch(this, { plugged ->
            applyAwake()
            if (plugged && headsetFeed()) flashInfo(tr("Гарнитура: громче / тише — листать ленту, кнопка — пауза",
                "Гарнітура: гучніше / тихіше — гортати стрічку, кнопка — пауза", "Headset: volume up / down flips the feed, the button pauses"))
        }) { dir -> stepDir(dir, null, "headset_vol") }
    }
    // ④ Голос (1.9): команды, микрофон вкладки, полоса под панелью (вкл/выкл, состояние, ✎ свои команды)
    private lateinit var voiceStore: VoiceStore
    private var voiceEngine: VoiceEngine? = null
    private var voiceCmds: VoiceCmdsPanel? = null
    private lateinit var voiceBand: LinearLayout
    private lateinit var voiceToggle: android.widget.ImageView
    private lateinit var voiceStatus: TextView
    private var resumedNow = false
    private var keyboard: KeyboardPanel? = null
    private var appsPanel: AppsPanel? = null
    private var previewOn = false
    private var wasConnected = false
    private var screenMode = ""          // какой экран подключения сейчас показан
    private var codeDigits = ""
    private var codeMsg: TextView? = null
    private var codeCells: List<TextView> = emptyList()

    // поиск
    /** probe: 0 — не проверяли, 1 — проверяю, 2 — это экран TouchBridge, 3 — нет. */
    private class Found(val key: String, val kind: String, var name: String, val mac: String = "", val host: String = "", val port: Int = 0,
                        var id: String? = null, var probe: Int = 0, val pc: Boolean = false)
    private val found = LinkedHashMap<String, Found>()
    private var btScanner: ua.touchbridge.core.BtScanner? = null
    private var lanScanner: LanScanner? = null
    private var scanning = false
    private var foundList: LinearLayout? = null
    private var searchLogo: LogoView? = null

    private val padListener: (Pad.Ev) -> Unit = { onPadEvent(it) }
    /** Pro купили (или закончился пробный) — режимы и метки «Pro» пересчитать. */
    private val proListener: () -> Unit = { main.post { if (::padBox.isInitialized) { arrange(); applyPrefs(); refreshTiles() } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.role = "pad"
        Pad.init(this)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        prefs.migrateOrientation(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        applyOrientation()
        // ④: приложение упало, пока звук медиа был приглушён на время распознавания, — вернуть
        VoiceEngine.unmute(getSystemService(AUDIO_SERVICE) as? android.media.AudioManager, prefs)
        voiceStore = VoiceStore(this, prefs)
        root = CatchFrame(this).apply { setBackgroundColor(C.BG) }
        // скрытый режим: свайп, начатый на ☀ / 👁 (они поверх поверхности), — тоже свайп по панели
        root.relay.target = { x, y ->
            if (prefs.padHidden && corner.parent === root && root.relay.inside(corner, x, y))
                listOf(touchpad, swipePad).firstOrNull { root.relay.inside(it, x, y) } ?: touchpad
            else null
        }
        connectBox = FrameLayout(this)
        padBox = buildPad()
        // сначала в окно, потом раскладка: в скрытом режиме ☀ и 👁 ложатся в root сразу над пультом
        root.addView(padBox, FrameLayout.LayoutParams(-1, -1))
        root.addView(connectBox, FrameLayout.LayoutParams(-1, -1))
        arrange()
        setContentView(root)
    }

    /** По кнопке ⟳ — закреплено; «auto» — по датчику, даже если в телефоне выключен автоповорот. */
    private fun applyOrientation() {
        requestedOrientation = when (prefs.orientation) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "landscape_rev" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    /** Наклон телефона сейчас (0–359, -1 — неизвестно): нужен только чтобы ⟳ положил пульт нужной стороной. */
    private var tilt = -1
    private val tiltListener by lazy {
        object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) { if (o != ORIENTATION_UNKNOWN) tilt = o }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!::padBox.isInitialized || nowLand == land) return
        // у каждого положения свой режим; номер режима — крупно на поверхности, подсказки не всплывают
        arrange()
        applyPrefs()
        renderStatus()
    }

    override fun onResume() {
        super.onResume()
        keepLink = false
        // экран пульта снова включили — громкость опять обычная, связь продолжает сам пульт
        val off = PadLinkService.shown()
        if (off > 0) flashInfo(trf("пролистано, пока экран был погашен: {0}", "прогорнуто, поки екран був згашений: {0}", "flipped while the screen was off: {0}", off))
        try { if (tiltListener.canDetectOrientation()) tiltListener.enable() } catch (_: Exception) {}
        Pad.listen(padListener)
        ua.touchbridge.store.Pro.listen(proListener)
        // пробный закончился — сказать один раз при входе в роль (в скрытом режиме — не сейчас, в другой раз)
        if (!prefs.padHidden) ProGate.noticeTrialEnd(this)
        applyOrientation()
        arrange()   // могли поменять зоны местами в настройках
        applyPrefs()
        // при первом запуске сразу спрашиваем разрешения Bluetooth — без них ни поиска, ни связи
        if (!askedPerms && !Bt.hasPermissions(this, forScan = true, forAdvertise = false)) {
            askedPerms = true
            requestPermissions(Bt.permissions(forScan = true, forAdvertise = false), REQ_SCAN)
        }
        if (!Pad.resumeLast()) {
            // подключаться не к чему — скрытому экрану нечего прятать, нужен поиск
            if (prefs.padHidden) { prefs.padHidden = false; applyHidden() }
            showSearch()
        } else onPadEvent(Pad.Ev.STATE)
        ua.touchbridge.update.Updater.prefetch(this)
        resumedNow = true
        updateVoice()
        headset.start()
        applyAwake()
    }

    private var askedPerms = false

    /** Свои экраны (настройки, плитки) открываем, не разрывая связь. */
    private var keepLink = false
    private fun openOwn(cls: Class<*>) {
        keepLink = true
        startActivity(Intent(this, cls))
    }

    override fun onPause() {
        super.onPause()
        PadLinkService.padVisible = false
        try { tiltListener.disable() } catch (_: Exception) {}
        Pad.unlisten(padListener)
        ua.touchbridge.store.Pro.unlisten(proListener)
        stopScan()
        resumedNow = false
        voice?.close()
        // окно «Голосовые команды» остаётся (могли уйти в окно разрешения на микрофон) — только его микрофон стоп
        voiceCmds?.pause()
        updateVoice()
        if (previewOn) setPreview(false)
        touchpad.cancel()
        swipePad.cancel()
        headset.stop()
    }

    // Уход из приложения (другое приложение, погашенный экран, смахнули из «недавних») решает App.leaveCheck:
    // он видит все окна приложения сразу, в том числе настройки.


    // ------------------------------------------------------------------ тачпад

    private fun buildPad(): FeedCatchLayout {
        val box = FeedCatchLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        // ③ Лента: свайп с плиток, переключателя и строки сверху тоже листает (в «двух зонах» и скрытом — не нужно)
        box.relay.target = { x, y ->
            if (feedLike && !prefs.padHidden && Pad.isConnected && !box.relay.inside(touchpad, x, y)) touchpad else null
        }
        // строка состояния
        bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = View(this).apply { background = Ui.rounded(C.OK, 5f, this@PadActivity) }
        texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusName = Ui.text(this, "", 14f, C.TEXT, Ui.bold).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        statusInfo = Ui.text(this, "", 11.5f, C.DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        texts.addView(statusName); texts.addView(statusInfo)
        texts.setOnClickListener { chooseDevice() }
        fun barIcon(name: String, onClick: () -> Unit) = Ui.icon(this, name, 22f, C.DIM).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = Ui.pressable(Ui.rounded(0, 12f, this@PadActivity))
            setOnClickListener { onClick() }
        }
        dimBtn = CornerButton(this).apply {
            icon = "sun"
            contentDescription = tr("Тусклый экран", "Тьмяний екран", "Dim screen")
            onPress = { toggleDim() }
        }
        eyeBtn = CornerButton(this).apply {
            icon = "eye_off"
            contentDescription = tr("Скрыть", "Сховати", "Hide")
            // «показать» — только чистым нажатием, не вторым пальцем во время жеста на панели
            guard = {
                val quiet = android.os.SystemClock.uptimeMillis() - maxOf(touchpad.touchEndAt, swipePad.touchEndAt) > 300
                !prefs.padHidden || (!touchpad.touching && !swipePad.touching && quiet)
            }
            // после отпускания, а не внутри него: 👁 при этом переезжает (скрытый пульт — на весь экран)
            onPress = { main.post { setHidden(!prefs.padHidden) } }
        }
        // крупные (88 dp): их должно быть легко попасть и видно на погашенной картинке
        corner = LinearLayout(this)
        barLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        barRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        barRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        barIcons = listOf(
            barIcon("help") { info(tr("Жесты", "Жести", "Gestures"), modeHelp()) }.apply { contentDescription = tr("Жесты", "Жести", "Gestures") },
            barIcon("settings") { openOwn(SettingsActivity::class.java) }.apply { contentDescription = tr("Настройки", "Налаштування", "Settings") },
            barIcon("exit") { confirmExit() }.apply { contentDescription = tr("Отключить", "Відключити", "Disconnect") },
        )

        // вертикально: верхняя панель — редкие действия; нижняя, под большим пальцем, — лента, навигация, громкость.
        // горизонтально: одна плотная строка в строке состояния
        fun tileBar() = TileBarView(this).apply {
            // без Pro работают только «Назад» и мышь (FreePro.FREE_ACTS); остальное открывает окно Pro
            onTap = { a -> if (ProGate.checkAct(this@PadActivity, a)) controller.run(a) }
            // свои плитки — Pro: редактор без Pro открывается для просмотра и «Как было по умолчанию», правки в нём закрыты
            onLong = { openOwn(TileEditorActivity::class.java) }
            // голос и ввод текста — Pro: плитки видны с меткой «Pro», нажатие открывает окно Pro (padAction)
            isLocked = { a -> !ProGate.allowedAct(a) }
            isActive = { a ->
                when (a) {
                    Act.MUTE -> Pad.status?.muted == true
                    Act.SCREEN -> Pad.status?.screenOn == false
                    Act.SPEED -> Pad.status?.hold == true
                    Act.TIKTOK -> mode == "feed"
                    Act.PREVIEW -> previewOn
                    Act.NIGHT -> prefs.night
                    Act.ROTATE -> false
                    Act.DIM -> Pad.status?.dim == true
                    else -> false
                }
            }
            isEnabled = { a -> a.where != ua.touchbridge.core.Where.SCREEN || a.minSdk <= (Pad.welcome?.sdk ?: 99) }
            iconFor = { a -> if (a == Act.MUTE) (if (Pad.status?.muted == true) "mute" else "sound") else a.icon }
        }
        tiles = tileBar()
        tilesBottom = tileBar()
        tilesBottom.rows = 2
        tilesBottom.setPadding(0, 0, 0, dpi(6f))
        zones = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeSwitch = ModeSwitchView(this).apply {
            onPick = {
                when (it) {
                    ModeSwitchView.ROTATE -> rotate()
                    ModeSwitchView.HIDE -> main.post { setHidden(!prefs.padHidden) }
                    else -> setMode(it)
                }
            }
            isLocked = { id -> id != ROTATE_ID && !ProGate.allowed(FreePro.modeFeature(id)) }
            // «показать» — только чистым нажатием, не вторым пальцем во время жеста на панели
            canReveal = {
                val quiet = android.os.SystemClock.uptimeMillis() - maxOf(touchpad.touchEndAt, swipePad.touchEndAt) > 300
                !touchpad.touching && !swipePad.touching && quiet
            }
        }

        val sched = object : Sched {
            override fun post(delayMs: Long, r: () -> Unit): Any { val run = Runnable { r() }; main.postDelayed(run, delayMs); return run }
            override fun cancel(token: Any?) { (token as? Runnable)?.let { main.removeCallbacks(it) } }
        }
        // поверхность + движок жестов + отправка; у каждой зоны свой набор, поэтому они не мешают друг другу
        fun surface(pad: TouchpadView): Pair<PadController, GestureEngine> {
            val ctl = PadController(this, prefs, TbSink()) { a -> padAction(a) }
            ctl.onLoneTaps = {
                if (!prefs.seen("lone_tap")) {
                    prefs.markSeen("lone_tap")
                    flashInfo(tr("Нажатие в ② — двойным касанием. Одиночным — включите в настройках «Одиночный тап — нажатие»",
                        "Натискання в ② — подвійним дотиком. Одиночним — увімкніть у налаштуваннях «Одиночний тап — натискання»",
                        "In ② click with a double tap. For single taps turn on “Tap to click” in Settings"))
                }
            }
            ctl.mapDirect = { x, y -> pad.mapDirect(x, y) }
            ctl.padSize = {
                val d = resources.displayMetrics.density
                floatArrayOf(pad.width / d, pad.height / d)
            }
            ctl.onStep = { dir -> pad.flashStep(dir) }
            ctl.onLocked = { twoFingersLocked() }
            val eng = GestureEngine(sched, ctl)
            pad.engine = eng
            pad.onBatch = { on, t -> ctl.batch(on, t) }
            return ctl to eng
        }
        touchpad = TouchpadView(this)
        surface(touchpad).let { controller = it.first; engine = it.second }
        swipePad = TouchpadView(this).apply { zoneId = 1 }
        surface(swipePad).let { swipeController = it.first; swipeEngine = it.second }
        // на экране одно «живое» касание на обе зоны: новое касание в одной зоне отпускает жест другой,
        // иначе её движения или отпускание оборвали бы чужой жест
        touchpad.onFirstDown = { if (swipePad.isAttachedToWindow && !swipeEngine.isIdle) swipePad.cancel() }
        swipePad.onFirstDown = { if (!engine.isIdle) touchpad.cancel() }
        buildVoiceBand()
        return box
    }

    /** ④: полоса под панелью — микрофон вкл/выкл (крупно, под большим пальцем), состояние, ✎ свои команды. */
    private fun buildVoiceBand() {
        voiceBand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(14f), dpi(4f), dpi(6f), dpi(4f))
        }
        voiceToggle = Ui.icon(this, "mic", 26f, C.BG).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { toggleVoice() }
        }
        voiceBand.addView(voiceToggle, LinearLayout.LayoutParams(dpi(56f), dpi(56f)))
        voiceStatus = Ui.text(this, "", 13f, C.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        voiceBand.addView(voiceStatus, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dpi(12f) })
        voiceBand.addView(Ui.icon(this, "edit", 22f, C.TEXT).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = Ui.pressable(Ui.rounded(C.CARD2, 14f, this@PadActivity))
            contentDescription = tr("Голосовые команды", "Голосові команди", "Voice commands")
            setOnClickListener { openVoiceCmds() }
        }, LinearLayout.LayoutParams(dpi(52f), dpi(48f)))
        renderVoiceBand(null)
    }

    /** В каком виде пульт разложен сейчас: скрытым (на весь экран) или обычным; null — ещё не раскладывали. */
    private var laidHidden: Boolean? = null

    /** Разложить пульт под положение и режим: одна поверхность или (◫) две зоны рядом; скрытый — на весь экран. */
    private fun arrange() {
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        touchpad.cancel()
        swipePad.cancel()
        val two = land && mode == "zones"
        val hidden = prefs.padHidden
        laidHidden = hidden
        for (v in listOf(statusDot, texts, tiles, tilesBottom, touchpad, swipePad, bar, zones, modeSwitch, corner, barLeft, barRow1, barRow2, voiceBand) + barIcons) (v.parent as? ViewGroup)?.removeView(v)
        val withVoice = mode == "voice"
        // ☀ и 👁: вертикально — рядом в правом верхнем углу, горизонтально — столбиком у правого края (👁 в самом углу)
        corner.removeAllViews()
        val cs = dpi(CORNER_DP)
        if (land) {
            corner.orientation = LinearLayout.VERTICAL
            corner.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            corner.addView(eyeBtn, LinearLayout.LayoutParams(cs, cs))
            corner.addView(dimBtn, LinearLayout.LayoutParams(cs, cs))
        } else {
            corner.orientation = LinearLayout.HORIZONTAL
            corner.gravity = Gravity.CENTER_VERTICAL
            corner.addView(dimBtn, LinearLayout.LayoutParams(cs, cs))
            corner.addView(eyeBtn, LinearLayout.LayoutParams(cs, cs))
        }
        modeSwitch.items = ModeSwitchView.defaultItems(withZones = land)
        modeSwitch.vertical = land
        modeSwitch.current = mode
        if (hidden) {
            // скрытый экран: кнопок не видно — значит, весь экран пульта и есть панель; ☀ и 👁 — поверх неё в углу
            if (two) {
                val left = if (prefs.swapZones) swipePad else touchpad
                val right = if (prefs.swapZones) touchpad else swipePad
                zones.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
                zones.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
                padBox.addView(zones, LinearLayout.LayoutParams(-1, 0, 1f))
            } else padBox.addView(touchpad, LinearLayout.LayoutParams(-1, 0, 1f))
            // там же, где 👁 в обычном вертикальном пульте: 4 dp от верха и от правого края
            root.addView(corner, root.indexOfChild(padBox) + 1, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dpi(4f); rightMargin = dpi(4f)
            })
        } else if (land) {
            // значки — над поверхностью; режимы — колонкой у левого края, под большим пальцем
            bar.addView(statusDot, LinearLayout.LayoutParams(dpi(9f), dpi(9f)).apply { rightMargin = dpi(8f) })
            bar.setPadding(dpi(12f), dpi(2f), dpi(4f), 0)
            statusName.maxWidth = dpi(104f)
            statusInfo.maxWidth = dpi(104f)
            bar.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(6f) })
            bar.addView(tiles, LinearLayout.LayoutParams(0, -2, 1f))
            for (v in barIcons) { v.setPadding(dpi(12f), dpi(10f), dpi(12f), dpi(10f)); bar.addView(v, LinearLayout.LayoutParams(dpi(48f), dpi(44f))) }
            zones.addView(modeSwitch, LinearLayout.LayoutParams(-2, -1))
            if (two) {
                val left = if (prefs.swapZones) swipePad else touchpad
                val right = if (prefs.swapZones) touchpad else swipePad
                zones.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
                zones.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
            } else zones.addView(touchpad, LinearLayout.LayoutParams(0, -1, 1f))
            zones.addView(corner, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = dpi(2f) })
            padBox.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(6f) })
            padBox.addView(zones, LinearLayout.LayoutParams(-1, 0, 1f))
            if (withVoice) padBox.addView(voiceBand, LinearLayout.LayoutParams(-1, -2))
        } else {
            // слева: имя экрана и состояние, под ними «?», настройки, выход; справа — крупные ☀ и 👁
            bar.setPadding(dpi(14f), dpi(4f), dpi(4f), dpi(2f))
            statusName.maxWidth = Int.MAX_VALUE
            statusInfo.maxWidth = Int.MAX_VALUE
            barRow1.addView(statusDot, LinearLayout.LayoutParams(dpi(9f), dpi(9f)).apply { rightMargin = dpi(8f) })
            barRow1.addView(texts, Ui.lp(0, -2, 1f))
            for (v in barIcons) { v.setPadding(dpi(13f), dpi(13f), dpi(13f), dpi(13f)); barRow2.addView(v, LinearLayout.LayoutParams(dpi(48f), dpi(48f))) }
            barLeft.addView(barRow1, LinearLayout.LayoutParams(-1, -2))
            barLeft.addView(barRow2, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = -dpi(13f) })
            bar.addView(barLeft, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(corner, LinearLayout.LayoutParams(-2, -2))
            padBox.addView(bar, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(tiles, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(touchpad, LinearLayout.LayoutParams(-1, 0, 1f))
            if (withVoice) padBox.addView(voiceBand, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(modeSwitch, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(tilesBottom, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(8f) })
        }
        // мини-экран живёт на той поверхности, которая изображает экран
        val shown = Pad.preview.takeIf { previewOn }
        previewPad().preview = shown
        (if (previewPad() === touchpad) swipePad else touchpad).preview = null
    }

    /** На какой поверхности показывать мини-экран: в «двух зонах» — в зоне «Экран». */
    private fun previewPad(): TouchpadView = if (land && mode == "zones") swipePad else touchpad

    private fun engineMode(m: String) = when (m) {
        "touch" -> GestureEngine.MODE_TOUCH
        "feed", "voice" -> GestureEngine.MODE_FEED
        else -> GestureEngine.MODE_MOUSE
    }

    private fun look(m: String) = when (m) {
        "touch" -> TouchpadView.LOOK_TOUCH
        "feed" -> TouchpadView.LOOK_FEED
        "voice" -> TouchpadView.LOOK_VOICE
        else -> TouchpadView.LOOK_MOUSE
    }

    // цифры шрифтом приложения: знаков ①②③ нет в Roboto, а в японском/китайском шрифте они другой ширины
    private fun markOf(m: String) = when (m) { "touch" -> "1"; "feed" -> "3"; "voice" -> "4"; "zones" -> ""; else -> "2" }

    private fun nameOf(m: String) = when (m) {
        "touch" -> tr("Экран", "Екран", "Screen")
        "feed" -> tr("Лента", "Стрічка", "Feed")
        "voice" -> tr("Голос", "Голос", "Voice")
        "zones" -> tr("Две зоны", "Дві зони", "Two zones")
        else -> tr("Мышь", "Миша", "Mouse")
    }

    private fun helpOf(m: String) = when (m) {
        "touch" -> Help.touchGestures
        "feed" -> Help.feedGestures
        "voice" -> Help.voice
        else -> Help.gestures
    }

    /** Поверхность в режиме m: движок, рисунок, номер, подсказка. */
    private fun dress(pad: TouchpadView, eng: GestureEngine, ctl: PadController, m: String) {
        eng.mode = engineMode(m)
        ctl.fingerAnchor = m == "touch"
        pad.look = look(m)
        pad.modeNumber = markOf(m)
        pad.modeLabel = nameOf(m)
        pad.hint = helpOf(m)
    }

    private fun applyPrefs() {
        prefs.migrateTiles()
        val m = mode
        if (land) {
            tiles.compact = true
            // обе панели плиток — в одну строку над поверхностью
            tiles.tiles = (prefs.tiles + prefs.bottomTiles).distinct()
            tiles.visibility = View.VISIBLE
        } else {
            tiles.compact = false
            tiles.tiles = prefs.tiles
            tiles.rows = prefs.tileRows
            tiles.labels = prefs.tileLabels
            tilesBottom.tiles = prefs.bottomTiles
            tilesBottom.labels = prefs.tileLabels
            tiles.visibility = if (prefs.tiles.isEmpty()) View.GONE else View.VISIBLE
            tilesBottom.visibility = if (prefs.bottomTiles.isEmpty()) View.GONE else View.VISIBLE
        }
        if (m == "zones") {
            dress(touchpad, engine, controller, "mouse")
            dress(swipePad, swipeEngine, swipeController, "touch")
        } else dress(touchpad, engine, controller, m)
        modeSwitch.current = m
        val multi = ProGate.allowed(FreePro.F.PAD_TWO_FINGERS)
        for (e in listOf(engine, swipeEngine)) {
            e.tapToClick = prefs.tapToClick
            e.threeFingers = prefs.threeFingers
            e.multi = multi
        }
        ProGate.mark(dimBtn, !ProGate.allowedAct(Act.DIM), C.BG)
        ua.touchbridge.pad.GestureLog.enabled = prefs.recordGestures
        touchpad.showHints = prefs.hints
        swipePad.showHints = prefs.hints
        applyHidden()
        updateVoice()
    }

    // ------------------------------------------------------------------ скрытый экран

    /** 👁: скрыть или показать всё на экране пульта. Касания, громкость и связь работают как обычно. */
    private fun setHidden(on: Boolean) {
        if (on) {
            voice?.close(); keyboard?.close(); appsPanel?.close(); voiceCmds?.let { if (it.isOpen) it.close() }
            if (previewOn) setPreview(false)
        }
        if (on && !prefs.seen("hide")) {
            prefs.markSeen("hide")
            Ui.toast(this, tr("Всё скрыто, пульт работает. Чтобы показать, нажмите значок глаза в правом верхнем углу", "Усе приховано, пульт працює. Щоб показати, натисніть значок ока в правому верхньому куті", "Everything is hidden, the remote still works. To show it, tap the eye icon in the top right corner"))
        }
        prefs.padHidden = on
        hiddenSt = if (on) Pad.state else null
        applyHidden()
        if (prefs.haptics) controller.vibrate(if (on) 40 else 18)
        // пока был скрыт, связь могла пропасть — теперь можно показать экраны подключения
        if (!on && Pad.state != Pad.St.CONNECTED) renderState()
        if (!on && Pad.isConnected) checkScreenVersion()
    }

    /**
     * Скрытый экран (1.8): строки состояния, плиток и переключателя нет совсем — поверхность занимает весь экран
     * пульта, по углам у неё тусклые уголки. Остаются только ☀ и 👁 в правом верхнем углу поверх поверхности —
     * белым в кольце, чтобы их было видно. Экран не гаснет, яркость низкая, в «недавних» — пустая карточка,
     * снимок экрана запрещён. (До 1.8 место за невидимыми плитками оставалось и не нажималось: свайп оттуда
     * пропадал.)
     */
    private fun applyHidden() {
        val h = prefs.padHidden
        // раскладка под скрытый / обычный вид (поверхность на весь экран или с плитками)
        if (laidHidden != h) arrange()
        bar.visibility = View.VISIBLE
        for (v in listOf(statusDot, texts) + barIcons) v.visibility = View.VISIBLE
        // до 1.8 скрытый режим делал плитки невидимыми — вернуть
        for (t in listOf(tiles, tilesBottom)) if (t.visibility == View.INVISIBLE) t.visibility = View.VISIBLE
        modeSwitch.stealth = h
        touchpad.stealth = h
        swipePad.stealth = h
        eyeBtn.stealth = h
        dimBtn.stealth = h
        eyeBtn.icon = if (h) "eye" else "eye_off"
        eyeBtn.alert = if (!h || Pad.state == Pad.St.CONNECTED) 0 else if (Pad.state == Pad.St.CONNECTING) 1 else 2
        renderDim()
        if (h) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        applyAwake()
        applyNight()
    }

    /** Связь в скрытом режиме — только вибро и точка у «глаза», без ярких экранов подключения. */
    private var hiddenSt: Pad.St? = null

    private fun hiddenLink() {
        val st = Pad.state
        if (st == Pad.St.NEED_CODE || st == Pad.St.CHECKING_CODE) {
            // новый код можно ввести только глядя — показываем всё
            prefs.padHidden = false
            applyHidden()
            showCode()
            return
        }
        stopScan()
        connectBox.visibility = View.GONE
        connectBox.removeAllViews()
        screenMode = ""
        padBox.visibility = View.VISIBLE
        touchpad.message = null
        swipePad.message = null
        immersive(true)
        applyHidden()
        val prev = hiddenSt
        hiddenSt = st
        when (st) {
            // вернулась — один короткий
            Pad.St.CONNECTED -> if (prev != null && prev != Pad.St.CONNECTED) buzz(1, 30)
            // пропала — два длинных (при запуске, пока подключаемся впервые, — молча)
            Pad.St.CONNECTING -> if (prev == Pad.St.CONNECTED) buzz(2, 160)
            // не подключено совсем — три длинных
            else -> if (prev != Pad.St.FAILED && prev != Pad.St.IDLE) buzz(3, 160)
        }
    }

    private fun buzz(n: Int, ms: Long) {
        if (!prefs.haptics) return
        for (i in 0 until n) main.postDelayed({ controller.vibrate(ms) }, i * (ms + 140))
    }

    /** ☀: экран телефона-экрана — максимально тусклый или как был. Состояние приходит с экрана (STATUS). */
    private fun toggleDim() {
        if (!Pad.isConnected) { buzz(2, 25); return }
        if (!ProGate.checkAct(this, Act.DIM)) return
        if (!prefs.seen("dim")) {
            prefs.markSeen("dim")
            flashInfo(tr("☀ — яркость другого телефона (экрана), не этого", "☀ — яскравість іншого телефона (екрана), не цього", "☀ dims the other phone (the controlled one), not this one"))
        }
        controller.run(Act.DIM)
        // сразу показать новое состояние, экран подтвердит своим STATUS
        dimBtn.on = !dimBtn.on
        dimBtn.icon = if (dimBtn.on) "moon" else "sun"
        if (prefs.haptics) controller.vibrate(if (dimBtn.on) 30 else 18)
    }

    private fun renderDim() {
        val on = Pad.status?.dim == true
        dimBtn.on = on
        dimBtn.icon = if (on) "moon" else "sun"
    }

    /** Тост — только когда экран пульта не скрыт. */
    private fun say(text: String) { if (!prefs.padHidden) Ui.toast(this, text) }

    /** Короткая весть в строке состояния (5 с) вместо всплывающего тоста. */
    private var infoUntil = 0L
    private var infoText = ""
    private fun flashInfo(text: String) {
        infoText = text
        infoUntil = android.os.SystemClock.uptimeMillis() + 5000
        renderStatus()
        main.postDelayed({ renderStatus() }, 5100)
    }

    /** Для какой сборки экрана уже сказали про старую версию (в этот раз). */
    private var checkedScreenCode = -1

    /**
     * 1.8.1: на телефоне-экране старая Too-Touch — «Лента» там листает с паузой (экран читал себя перед каждым
     * свайпом), а обновляется он реже пульта. Сказать: в строке состояния — каждый раз, окном — один раз на сборку
     * (в скрытом режиме окна нет — скажем, когда пульт снова будет на виду).
     */
    private fun checkScreenVersion() {
        val code = Pad.screenCode
        if (code <= 0 || code >= Pad.FAST_FEED_SCREEN || checkedScreenCode == code) return
        if (prefs.padHidden) return
        checkedScreenCode = code
        val text = tr(
            "На телефоне с видео старая версия Too-Touch — «Лента» там листает с паузой. Откройте Too-Touch на том телефоне и обновите.",
            "На телефоні з відео стара версія Too-Touch — «Стрічка» там гортає з паузою. Відкрийте Too-Touch на тому телефоні й оновіть.",
            "The phone with the videos has an old version of Too-Touch, so Feed flips there with a pause. Open Too-Touch on that phone and update it.",
        )
        flashInfo(text)
        val key = "old_screen_$code"
        if (prefs.seen(key)) return
        prefs.markSeen(key)
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(tr("Закрыть", "Закрити", "Close"), null).show()
    }

    /** «Выход» рвёт связь — с подтверждением, чтобы случайный тап не выбрасывал на экран поиска. */
    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setMessage(trf("Отключить пульт от «{0}»?", "Відключити пульт від «{0}»?", "Disconnect the remote from “{0}”?", Pad.screenName))
            .setPositiveButton(tr("Отключить", "Відключити", "Disconnect")) { _, _ -> Pad.disconnect(); showSearch() }
            .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null)
            .show()
    }

    private fun showZoneHints() {
        touchpad.showHintNow()
        if (land && mode == "zones") swipePad.showHintNow()
    }

    private fun modeHelp(): String = when (val m = mode) {
        "zones" -> Help.zoneMouse + "\n\n" + Help.zoneTouch
        else -> helpOf(m)
    }

    private fun refreshTiles() { tiles.invalidate(); tilesBottom.invalidate() }

    /**
     * Сменить режим текущего положения пульта. Чтобы узнать режим не глядя: 1, 2 или 3 коротких
     * вибро-импульса (◫ — один длинный), а на дальнем экране на секунду появляется его значок.
     */
    private fun setMode(m: String) {
        // ① ③ ④ ◫ — Pro: без него окно Pro, режим не меняется
        if (!ProGate.check(this, FreePro.modeFeature(m))) return
        val changed = mode != m
        touchpad.cancel()
        swipePad.cancel()
        if (land) prefs.modeLandscape = m else prefs.modePortrait = m
        arrange()
        applyPrefs()
        refreshTiles()
        applyAwake()
        if (!changed) return
        // имя режима и так крупно на панели; подсказка сама — только первые два раза, дальше по «?»
        if (prefs.hints && prefs.hintShown(m) < 2) { prefs.hintSeen(m); showZoneHints() }
        pulses(m)
        if (Pad.isConnected) Pad.send(P.BADGE, Out().str(markOf(m)).done())
    }

    private fun pulses(m: String) {
        if (!prefs.haptics) return
        val n = when (m) { "touch" -> 1; "mouse" -> 2; "feed" -> 3; "voice" -> 4; else -> 0 }
        if (n == 0) { controller.vibrate(120); return }
        for (i in 0 until n) main.postDelayed({ controller.vibrate(28) }, i * 140L)
    }

    /** Два пальца без Pro: второй палец жест закончил. Подсказать в строке состояния — не чаще раза в минуту. */
    private var lockedHintAt = 0L
    private fun twoFingersLocked() {
        if (prefs.haptics) controller.vibrate(12)
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lockedHintAt < 60_000) return
        lockedHintAt = now
        flashInfo(tr("Два пальца — в Pro", "Два пальці — у Pro", "Two fingers are in Pro"))
    }

    /** Плитка «Лента»: режим ③ и (если выбрано) приложение ленты на экране. */
    private fun openFeed() {
        if (!ProGate.check(this, FreePro.F.PAD_FEED)) return
        setMode("feed")
        val app = prefs.feedApp
        if (app.isNotEmpty()) Pad.send(P.APP_OPEN_NAME, Out().str(app).done())
    }

    /**
     * Кнопка ⟳ (и плитка «Поворот»): повернуть пульт. Только так — наклон телефона пульт больше не крутит.
     * В горизонталь — той стороной, куда наклонён телефон; режим — тот, что запомнен для этого положения.
     */
    private fun rotate() {
        val wasAuto = prefs.orientation == "auto"
        val next = ua.touchbridge.core.Orient.next(land, tilt, prefs.landSide)
        if (ua.touchbridge.core.Orient.isLand(next)) prefs.landSide = next
        prefs.orientation = next
        touchpad.cancel()
        swipePad.cancel()
        applyOrientation()
        refreshTiles()
        if (prefs.haptics) controller.vibrate(18)
        if (wasAuto) say(tr("Пульт теперь поворачивается только кнопкой «Поворот»", "Пульт тепер повертається лише кнопкою «Поворот»", "The remote now rotates only with the Rotate button"))
    }

    private fun applyNight() {
        val n = prefs.night
        tiles.night = n
        tilesBottom.night = n
        touchpad.night = n
        swipePad.night = n
        modeSwitch.night = n
        val lp = window.attributes
        lp.screenBrightness = when {
            // в скрытом режиме ☀ и 👁 должно быть видно — чуть ярче минимума, чёрное всё равно чёрное
            prefs.padHidden -> 0.05f
            n -> 0.01f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = lp
        val a = if (n) 0.35f else 1f
        statusName.alpha = a
        statusInfo.alpha = a
        statusDot.alpha = a
        for (v in barIcons) v.alpha = a
        dimBtn.night = n
        eyeBtn.night = n
    }

    @Suppress("DEPRECATION")
    private fun immersive(on: Boolean) {
        window.decorView.systemUiVisibility = if (on) (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) else 0
    }

    /** Действия самой панели (плитки и жесты). */
    private fun padAction(a: Act) {
        if (prefs.padHidden && (a == Act.VOICE || a == Act.KEYBOARD || a == Act.APPS)) { buzz(2, 25); return }
        // голос и ввод текста — Pro (плитка, жест или голосовая команда — всё сюда)
        if (!ProGate.checkAct(this, a)) return
        when (a) {
            Act.VOICE -> openVoice(prefs.voiceMode)
            Act.KEYBOARD -> openKeyboard()
            Act.APPS -> openApps()
            Act.MODE1 -> setMode("touch")
            Act.MODE2 -> setMode("mouse")
            Act.TIKTOK -> openFeed()
            Act.ROTATE -> rotate()
            Act.PREVIEW -> setPreview(!previewOn)
            Act.NIGHT -> { prefs.night = !prefs.night; applyNight(); refreshTiles() }
            else -> {}
        }
    }

    private fun setPreview(on: Boolean) {
        val sdk = Pad.welcome?.sdk ?: 0
        if (on && sdk in 1..29) {
            say(tr("Мини-экран: на экране нужен Android 11+", "Міні-екран: на екрані потрібен Android 11+", "Mini screen needs Android 11+ on the screen"))
            return
        }
        previewOn = on
        Pad.send(P.PREVIEW_CTL, Out().bool(on).f32(prefs.previewFps).done())
        if (!on) {
            Pad.clearPreview()
            for (p in listOf(touchpad, swipePad)) { p.preview = null; p.cursorNx = -1f }
        }
        refreshTiles()
    }

    private fun onPadEvent(e: Pad.Ev) {
        when (e) {
            Pad.Ev.STATE -> { renderState(); updateVoice(); applyAwake() }
            Pad.Ev.STATUS -> { renderStatus(); refreshTiles(); renderDim() }
            Pad.Ev.RTT -> renderStatus()
            Pad.Ev.FIELD -> keyboard?.onField(Pad.field)
            Pad.Ev.APPS, Pad.Ev.ICON -> appsPanel?.refresh()
            Pad.Ev.PREVIEW -> if (previewOn) previewPad().preview = Pad.preview
            Pad.Ev.CURSOR -> previewPad().let { it.cursorNx = Pad.cursorNx; it.cursorNy = Pad.cursorNy; it.invalidate() }
            Pad.Ev.TOAST -> Pad.lastToast?.let { say(it) }
        }
    }

    private fun renderStatus() {
        val via = if (Pad.kind == "lan") "Wi‑Fi" else "Bluetooth"
        val s = Pad.status
        val parts = ArrayList<String>()
        if (!land) parts.add(via)   // в горизонтальной строке места мало — только заряд и задержка
        if (Pad.rtt >= 0) parts.add("${Pad.rtt} " + tr("мс", "мс", "ms"))
        if (s != null) parts.add(trf("заряд {0}%", "заряд {0}%", "battery {0}%", s.battery) + (if (s.charging && !land) " · " + tr("заряжается", "заряджається", "charging") else ""))
        statusName.text = Pad.screenName
        statusInfo.text = if (android.os.SystemClock.uptimeMillis() < infoUntil) Ui.iconize(this, infoText, C.DIM, statusInfo.textSize) else parts.joinToString(" · ")
    }

    private fun renderState() {
        if (prefs.padHidden) { hiddenLink(); if (Pad.state != Pad.St.CONNECTED || !Pad.isConnected) return }
        when (Pad.state) {
            Pad.St.CONNECTED -> {
                wasConnected = true
                // служба заранее, пока пульт на экране: погасят экран — она удержит связь и поймает громкость
                if (PadLinkService.padVisible) {
                    PadLinkService.ensure(this)
                    // уведомление «Пульт подключён» с кнопкой «Отключить» — на Android 13+ нужно разрешение (спросим один раз)
                    if (Build.VERSION.SDK_INT >= 33 && !prefs.askedNotifPad && !prefs.padHidden &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        prefs.askedNotifPad = true
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                    }
                }
                stopScan()
                connectBox.visibility = View.GONE
                connectBox.removeAllViews()
                screenMode = ""
                padBox.visibility = View.VISIBLE
                touchpad.message = null
                swipePad.message = null
                statusDot.background = Ui.rounded(C.OK, 5f, this)
                immersive(true)
                renderStatus()
                refreshTiles()
                checkScreenVersion()
                if (previewOn) Pad.send(P.PREVIEW_CTL, Out().bool(true).f32(prefs.previewFps).done())
            }
            Pad.St.CONNECTING -> {
                if (wasConnected && padBox.visibility == View.VISIBLE) {
                    statusDot.background = Ui.rounded(C.WARN, 5f, this)
                    val m = Pad.message ?: tr("Подключаюсь…", "Підключаюся…", "Connecting…")
                    touchpad.message = m
                    swipePad.message = m
                } else showConnecting()
            }
            Pad.St.NEED_CODE, Pad.St.CHECKING_CODE -> showCode()
            Pad.St.FAILED -> showSearch(Pad.message)
            Pad.St.IDLE -> if (screenMode != "search") showSearch()
        }
    }

    // ------------------------------------------------------------------ экраны подключения

    private fun setConnectView(mode: String, v: View) {
        screenMode = mode
        immersive(false)
        padBox.visibility = View.GONE
        connectBox.visibility = View.VISIBLE
        connectBox.removeAllViews()
        connectBox.addView(v, FrameLayout.LayoutParams(-1, -1))
    }

    private var connectingMsg: TextView? = null

    private fun showConnecting() {
        val msg = Pad.message ?: tr("Откройте Too-Touch на экране", "Відкрийте Too-Touch на екрані", "Open Too-Touch on the screen device")
        if (screenMode == "connecting") { connectingMsg?.text = msg; return }
        val col = Ui.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.add(LogoView(this).apply { mode = LogoView.Mode.SEARCH }).layoutParams = LinearLayout.LayoutParams(dpi(140f), dpi(140f)).apply { topMargin = dpi(60f); gravity = Gravity.CENTER_HORIZONTAL }
        col.add(Ui.title(this, tr("Подключаюсь", "Підключаюся", "Connecting")).apply { gravity = Gravity.CENTER }, 12f)
        col.add(Ui.caption(this, Pad.screenName).apply { gravity = Gravity.CENTER; textSize = 16f })
        connectingMsg = Ui.caption(this, msg).apply { gravity = Gravity.CENTER }
        col.add(connectingMsg!!, 8f)
        col.add(Ui.button(this, tr("Другие устройства", "Інші пристрої", "Other devices"), "search") { Pad.disconnect(); showSearch() }, 28f)
        col.add(Ui.button(this, tr("Компьютер, Mac или ТВ", "Комп'ютер, Mac або ТВ", "Computer, Mac or TV"), "laptop") { openComputer() }, 10f)
        setConnectView("connecting", Ui.scroll(this, col))
    }

    /**
     * Компьютер, Mac или ТВ: для них отдельная роль — телефон становится Bluetooth-мышью и клавиатурой. Отсюда
     * (из «Тач-панели») к компьютеру не подключиться: здесь ищут другой телефон с TouchBridge в роли «Экран».
     */
    private fun openComputer() {
        stopScan()
        Pad.disconnect()
        // роль телефона пока не меняем: её запомнит экран компьютера, когда компьютер подключится
        startActivity(Intent(this, HidActivity::class.java))
        finish()
    }

    private fun showCode() {
        if (screenMode != "code") {
            codeDigits = ""
            val col = Ui.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
            col.add(Ui.title(this, tr("Код с экрана", "Код з екрана", "Code from the screen")).apply { gravity = Gravity.CENTER }, 24f)
            col.add(Ui.caption(this, trf("На экране «{0}» показан код. Введите его здесь.", "На екрані «{0}» показано код. Введіть його тут.", "The screen “{0}” shows a code. Enter it here.", Pad.screenName)).apply { gravity = Gravity.CENTER; textSize = 15f }, 8f)
            val cells = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            // 6 клеток тройками «___ ___» помещаются и на узкий экран 320 dp
            val n = Pad.codeLen
            val wide = n <= 4
            codeCells = (0 until n).map { i ->
                Ui.text(this, "", if (wide) 40f else 30f, C.TEXT, Ui.bold).apply {
                    gravity = Gravity.CENTER
                    background = Ui.rounded(C.CARD, 14f, this@PadActivity, C.LINE, 1.5f)
                    cells.addView(this, LinearLayout.LayoutParams(dpi(if (wide) 64f else 44f), dpi(if (wide) 76f else 56f)).apply {
                        leftMargin = dpi(if (wide) 6f else 3f) + (if (n == 6 && i == 3) dpi(12f) else 0)
                        rightMargin = dpi(if (wide) 6f else 3f)
                    })
                }
            }
            col.add(cells, 24f)
            codeMsg = Ui.text(this, "", 14f, C.WARN).apply { gravity = Gravity.CENTER }
            col.add(codeMsg!!, 12f)
            col.add(keypad(), 16f)
            col.add(Ui.button(this, tr("Отмена", "Скасувати", "Cancel")) { Pad.disconnect(); showSearch() }, 20f)
            setConnectView("code", Ui.scroll(this, col))
        }
        val checking = Pad.state == Pad.St.CHECKING_CODE
        codeMsg?.text = if (checking) tr("Проверяю…", "Перевіряю…", "Checking…") else (Pad.message ?: "")
        codeMsg?.setTextColor(if (checking) C.DIM else C.WARN)
        if (!checking && Pad.message != null) codeDigits = ""
        renderCode()
    }

    private fun renderCode() {
        codeCells.forEachIndexed { i, tv ->
            tv.text = codeDigits.getOrNull(i)?.toString() ?: ""
            tv.background = Ui.rounded(C.CARD, 16f, this, if (i == codeDigits.length) C.ACCENT else C.LINE, 1.5f)
        }
    }

    private fun keypad(): View {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
        for (r in 0 until 4) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for (c in 0 until 3) {
                val k = keys[r * 3 + c]
                val b = Ui.text(this, k, 26f, C.TEXT, Ui.light).apply {
                    gravity = Gravity.CENTER
                    if (k.isNotEmpty()) {
                        background = Ui.pressable(Ui.rounded(C.CARD, 40f, this@PadActivity))
                        isClickable = true
                        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); key(k) }
                    }
                }
                row.addView(b, LinearLayout.LayoutParams(dpi(76f), dpi(64f)).apply { setMargins(dpi(8f), dpi(5f), dpi(8f), dpi(5f)) })
            }
            grid.addView(row)
        }
        return grid
    }

    private fun key(k: String) {
        if (Pad.state == Pad.St.CHECKING_CODE) return
        if (k == "⌫") codeDigits = codeDigits.dropLast(1)
        else if (codeDigits.length < codeCells.size) codeDigits += k
        codeMsg?.text = ""
        renderCode()
        if (codeDigits.length == codeCells.size) {
            controller.vibrate(15)
            Pad.submitCode(codeDigits)
        }
    }

    private fun showSearch(error: String? = null) {
        val col = Ui.column(this)
        // в самом верху — кто этот телефон и «Сменить роль» (08.12)
        col.add(RoleBar(this, "pad").apply { status(tr("Ищу экраны поблизости…", "Шукаю екрани поблизу…", "Looking for screens nearby…")) }.view)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = LogoView(this).apply { mode = LogoView.Mode.SEARCH }
        searchLogo = logo
        head.addView(logo, LinearLayout.LayoutParams(dpi(64f), dpi(64f)))
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(14f), 0, 0, 0) }
        ht.addView(Ui.text(this, tr("Найдите экран для управления", "Знайдіть екран для керування", "Find a screen to control"), 16f, C.TEXT, Ui.bold))
        head.addView(ht, Ui.lp(0, -2, 1f))
        col.add(head, 14f)
        col.add(updateBanner(), 12f)
        if (error != null) col.add(Ui.text(this, error, 14f, C.WARN).apply {
            background = Ui.rounded(C.CARD, 14f, this@PadActivity, C.WARN, 1f)
            setPadding(dpi(14f), dpi(12f), dpi(14f), dpi(12f))
        }, 12f)

        val saved = prefs.screens.sortedByDescending { it.lastUsed }
        if (saved.isNotEmpty()) {
            col.add(sectionTitle(tr("Мои экраны", "Мої екрани", "My screens")), 6f)
            val card = Ui.card(this)
            for (sc in saved) {
                val via = listOfNotNull(if (sc.bt.isNotEmpty()) "Bluetooth" else null, if (sc.host.isNotEmpty()) "Wi‑Fi" else null).joinToString(" · ")
                val row = Ui.row(this, "screen_role", sc.name, via, Ui.icon(this, "chevron", 20f, C.DIM)) {
                    stopScan(); Pad.connectSaved(sc)
                }
                row.setOnLongClickListener { forgetScreen(sc.id, sc.name); true }
                card.addView(row)
            }
            col.add(card)
            col.add(Ui.caption(this, tr("Долгое нажатие — забыть экран", "Довге натискання — забути екран", "Long press to forget")).apply { setPadding(dpi(4f), dpi(6f), 0, 0) })
        }

        col.add(sectionTitle(tr("Рядом", "Поруч", "Nearby")), 6f)
        val warn = searchWarnings()
        if (warn != null) col.add(warn)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        foundList = list
        val card = Ui.card(this)
        card.addView(list)
        col.add(card)
        col.add(Ui.button(this, tr("Искать снова", "Шукати знову", "Search again"), "refresh") { startScan() }, 12f)
        col.add(Ui.button(this, tr("Подключиться по IP", "Підключитися за IP", "Connect by IP"), "wifi") { askIp() }, 10f)
        col.add(sectionTitle(tr("Не телефон?", "Не телефон?", "Not a phone?")), 6f)
        col.add(Ui.card(this).apply {
            addView(Ui.row(this@PadActivity, "laptop", tr("Компьютер, Mac или ТВ", "Комп'ютер, Mac або ТВ", "Computer, Mac or TV"),
                tr("Телефон станет для него Bluetooth-мышью и клавиатурой", "Телефон стане для нього Bluetooth-мишею і клавіатурою", "The phone becomes its Bluetooth mouse and keyboard"),
                Ui.icon(this@PadActivity, "chevron", 20f, C.DIM)) { openComputer() })
        })
        col.add(sectionTitle(tr("Подсказка", "Підказка", "Tip")), 6f)
        col.add(Ui.text(this, tr(
            "На втором устройстве откройте Too-Touch → «Экран». Он покажет своё имя для поиска и сделает себя видимым. Найденный экран попросит одноразовый код.",
            "На другому пристрої відкрийте Too-Touch → «Екран». Він покаже своє ім'я для пошуку і зробить себе видимим. Знайдений екран попросить одноразовий код.",
            "On the other device open Too-Touch → “Screen”. It shows its name and becomes visible. The screen will ask for a one-time code.",
        ), 14f, C.DIM))
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings")) { openOwn(SettingsActivity::class.java) }, 8f)
        col.add(footer())
        setConnectView("search", Ui.scroll(this, col))
        renderFound()
        startScan()
    }

    private fun searchWarnings(): View? {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (!Bt.hasPermissions(this, forScan = true, forAdvertise = false)) {
            box.add(Ui.button(this, tr("Разрешить поиск устройств", "Дозволити пошук пристроїв", "Allow finding devices"), "bluetooth", primary = true) {
                requestPermissions(Bt.permissions(forScan = true, forAdvertise = false), REQ_SCAN)
            }, 0f)
        } else if (!Bt.isOn(this)) {
            box.add(Ui.button(this, tr("Включить Bluetooth", "Увімкнути Bluetooth", "Turn on Bluetooth"), "bluetooth", primary = true) { enableBt() })
        } else if (Bt.needsLocationOn(this)) {
            box.add(Ui.button(this, tr("Включите геолокацию для поиска (требование Android)", "Увімкніть геолокацію для пошуку (вимога Android)", "Turn on location for search (Android requirement)"), "search") {
                try { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } catch (_: Exception) {}
            })
        } else return null
        box.setPadding(0, 0, 0, dpi(10f))
        return box
    }

    @SuppressLint("MissingPermission")
    private fun enableBt() {
        try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun forgetScreen(id: String, name: String) {
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(name)
            .setMessage(tr("Забыть этот экран? Для нового подключения понадобится код.", "Забути цей екран? Для нового підключення знадобиться код.", "Forget this screen? A code will be needed to connect again."))
            .setPositiveButton(tr("Забыть", "Забути", "Forget")) { _, _ -> prefs.forgetScreen(id); showSearch() }
            .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
    }

    private fun askIp() {
        val input = EditText(this).apply {
            hint = "192.168.0.15:40123"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(C.TEXT)
            setHintTextColor(C.FAINT)
        }
        val box = FrameLayout(this).apply { setPadding(dpi(20f), dpi(8f), dpi(20f), 0); addView(input) }
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Адрес экрана", "Адреса екрана", "Screen address"))
            .setMessage(tr("Адрес и порт видны на экране в разделе «Экран» (строка Wi‑Fi).", "Адреса й порт видно на екрані в розділі «Екран» (рядок Wi‑Fi).", "The address and port are shown on the Screen page (Wi‑Fi line)."))
            .setView(box)
            .setPositiveButton(tr("Подключить", "Підключити", "Connect")) { _, _ ->
                val parts = input.text.toString().trim().split(':')
                val port = parts.getOrNull(1)?.toIntOrNull()
                if (parts[0].isNotEmpty() && port != null) { stopScan(); Pad.connect(Target("lan", host = parts[0], port = port, name = parts[0])) }
            }
            .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
    }

    // ------------------------------------------------------------------ поиск

    @SuppressLint("MissingPermission")
    private fun startScan() {
        stopScan()
        scanning = true
        searchLogo?.mode = LogoView.Mode.SEARCH
        // сопряжённые раньше телефоны — сразу в список
        if (Bt.hasPermissions(this, forScan = false, forAdvertise = false)) {
            for (d in Bt.bonded(this)) addBt(d)
        }
        if (Bt.isOn(this) && Bt.hasPermissions(this, forScan = true, forAdvertise = false)) {
            btScanner = ua.touchbridge.core.BtScanner(this, { d -> addBt(d) }) { onScanDone() }.also {
                if (!it.start()) onScanDone()
            }
        }
        lanScanner = LanScanner(this) { f ->
            val k = "lan:" + f.id
            found[k] = Found(k, "lan", f.name, host = f.host, port = f.port, id = f.id, probe = 2)
            renderFound()
        }.also { it.start() }
        renderFound()
    }

    private fun addBt(d: BluetoothDevice) {
        val k = "bt:" + d.address
        if (found.containsKey(k)) return
        // компьютер экраном TouchBridge не бывает — не проверяем его (probe 3), а ведём в «Тачпад для компьютера»
        val pc = Bt.isPc(d)
        found[k] = Found(k, "bt", Bt.deviceName(d), mac = d.address, probe = if (pc) 3 else 0, pc = pc)
        renderFound()
    }

    private fun onScanDone() {
        scanning = false
        searchLogo?.mode = LogoView.Mode.IDLE
        renderFound()
        probeNext()
    }

    /** Проверить найденные по Bluetooth устройства: на каком из них TouchBridge ждёт как «Экран». */
    private fun probeNext() {
        if (screenMode != "search" || scanning) return
        val f = found.values.firstOrNull { it.kind == "bt" && it.probe == 0 } ?: return
        f.probe = 1
        renderFound()
        val ctx = applicationContext
        val myId = prefs.installId
        Thread {
            var ok = false
            var name: String? = null
            var id: String? = null
            val timer = java.util.Timer(true)
            try {
                var sock: android.bluetooth.BluetoothSocket? = null
                timer.schedule(object : java.util.TimerTask() { override fun run() { try { sock?.close() } catch (_: Exception) {} } }, 7000)
                val conn = Bt.connect(ctx, f.mac) { sock = it }
                val ecdh = ua.touchbridge.core.Ecdh()
                val hello = ua.touchbridge.core.Hello(P.ROLE_PAD, myId, Bt.myName(ctx), ua.touchbridge.BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT, ecdh.publicKey)
                val g = ua.touchbridge.core.Handshake.run(conn, hello, ecdh)
                name = g.peer.name
                id = g.peer.id.hex()
                ok = true
                conn.close()
            } catch (_: Exception) {
            } finally { timer.cancel() }
            main.post {
                f.probe = if (ok) 2 else 3
                if (id != null) f.id = id
                if (name != null) f.name = name!!
                renderFound()
                probeNext()
            }
        }.start()
    }

    private fun stopScan() {
        btScanner?.stop(); btScanner = null
        lanScanner?.stop(); lanScanner = null
        scanning = false
    }

    private fun renderFound() {
        val list = foundList ?: return
        list.removeAllViews()
        val items = found.values.sortedWith(compareByDescending<Found> { it.probe == 2 }.thenBy { it.probe == 3 && !it.pc }.thenBy { it.name.lowercase() })
        if (items.isEmpty()) {
            list.addView(Ui.caption(this, if (scanning) tr("Ищу экраны поблизости…", "Шукаю екрани поблизу…", "Looking for screens nearby…")
            else tr("Ничего не найдено. На втором устройстве в Too-Touch нажмите «Сделать видимым», потом здесь — «Искать снова».",
                "Нічого не знайдено. На другому пристрої в Too-Touch натисніть «Зробити видимим», потім тут — «Шукати знову».",
                "Nothing found. On the other device tap “Make visible” in Too-Touch, then tap “Search again” here.")).apply { setPadding(dpi(4f), dpi(10f), dpi(4f), dpi(10f)) })
            return
        }
        for (f in items) {
            if (f.pc) {
                list.addView(Ui.row(this, "laptop", f.name, tr("Компьютер · откроется «Тачпад для компьютера»", "Комп'ютер · відкриється «Тачпад для комп'ютера»", "Computer · opens “Computer trackpad”"),
                    Ui.icon(this, "chevron", 20f, C.DIM)) { openComputer() })
                continue
            }
            val sub = when {
                f.kind == "lan" -> "Wi‑Fi · Too-Touch ✓"
                f.probe == 2 -> "Bluetooth · Too-Touch ✓"
                f.probe == 1 -> "Bluetooth · " + tr("проверяю…", "перевіряю…", "checking…")
                f.probe == 3 -> "Bluetooth · " + tr("экран Too-Touch не найден", "екран Too-Touch не знайдено", "no Too-Touch screen")
                else -> "Bluetooth"
            }
            val row = Ui.row(this, if (f.kind == "lan") "wifi" else "bluetooth", f.name, sub, Ui.icon(this, "chevron", 20f, C.DIM)) {
                stopScan()
                val t = if (f.kind == "lan") Target("lan", host = f.host, port = f.port, name = f.name, expectId = f.id)
                else Target("bt", mac = f.mac, name = f.name)
                Pad.connect(t)
            }
            if (f.probe == 3) row.alpha = 0.5f
            list.addView(row)
        }
    }

    private fun chooseDevice() {
        val screens = prefs.screens.sortedByDescending { it.lastUsed }
        val names = screens.map { it.name }.toMutableList()
        names.add(tr("Найти другой…", "Знайти інший…", "Find another…"))
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Управлять экраном", "Керувати екраном", "Control screen"))
            .setItems(names.toTypedArray()) { _, i ->
                if (i < screens.size) Pad.connectSaved(screens[i]) else { Pad.disconnect(); showSearch() }
            }.show()
    }

    // ------------------------------------------------------------------ ④ Голос (1.9)

    private fun micGranted() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private var micThen: (() -> Unit)? = null
    private var micAsked = false

    /** Разрешение на микрофон, потом then (сразу, если уже есть). */
    private fun ensureMic(then: () -> Unit) {
        if (micGranted()) { then(); return }
        micThen = then
        pendingVoiceMode = VOICE_TAB
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    /**
     * Слушать ли сейчас: вкладка ④ открыта, микрофон на ней включён, пульт на экране (в том числе скрытый 👁) и
     * подключён, окно «Голосовые команды» закрыто (оно само пишет голос).
     */
    private fun updateVoice() {
        if (!::voiceBand.isInitialized) return
        // и не вместе с панелью «Голос» (диктовка): микрофон один
        val want = resumedNow && mode == "voice" && prefs.voiceOn && Pad.isConnected && voiceCmds?.isOpen != true &&
            voice?.isOpen != true && ProGate.allowed(FreePro.F.PAD_VOICE)
        if (want && !micGranted()) {
            // спросить один раз за открытие пульта; отказали — выключатель покажет «нет доступа»
            if (!micAsked) { micAsked = true; ensureMic { } }
            renderVoiceBand(tr("Нет доступа к микрофону", "Немає доступу до мікрофона", "No microphone permission"))
            return
        }
        val e = voiceEngine
        if (want) {
            val eng = e ?: VoiceEngine(this, prefs, voiceStore, voiceCb).also { voiceEngine = it }
            if (!eng.running) eng.start()
        } else if (e != null && e.running) e.stop()
        if (!want) renderVoiceBand(null)
    }

    private fun toggleVoice() {
        // нет разрешения — кнопка микрофона спрашивает его (а не выключает)
        if (!micGranted()) { ensureMic { prefs.voiceOn = true; updateVoice() }; return }
        prefs.voiceOn = !prefs.voiceOn
        if (prefs.haptics) controller.vibrate(if (prefs.voiceOn) 20 else 12)
        updateVoice()
    }

    /** Полоса и рисунок на панели: включён ли микрофон, что с ним (note — ошибка или состояние). */
    private fun renderVoiceBand(note: String?) {
        val on = prefs.voiceOn && voiceEngine?.running == true
        voiceToggle.background = Ui.pressable(Ui.rounded(if (on) C.ACCENT else C.CARD2, 28f, this))
        (voiceToggle.drawable as? IconDrawable)?.color = if (on) C.BG else C.DIM
        voiceToggle.invalidate()
        voiceToggle.contentDescription = if (on) tr("Слушаю", "Слухаю", "Listening") else tr("Микрофон выключен", "Мікрофон вимкнено", "Microphone off")
        val text = note ?: when {
            !prefs.voiceOn -> tr("Микрофон выключен", "Мікрофон вимкнено", "Microphone off")
            on -> voiceHint()
            else -> ""
        }
        voiceStatus.text = text
        touchpad.voiceOn = on
        touchpad.voiceNote = note ?: if (!prefs.voiceOn) tr("Микрофон выключен", "Мікрофон вимкнено", "Microphone off") else if (on) tr("Слушаю", "Слухаю", "Listening") else ""
    }

    /** «Слушаю: «вниз», «вверх»…» — первые слова команд (записанные — если записан свой голос). */
    private fun voiceHint(): String {
        val e = voiceEngine
        val list = voiceStore.cmds.filter { e?.ownWords != true || voiceStore.samples(it.id).isNotEmpty() }.map { "«${it.word}»" }
        // слушаем гарнитуру — сказать (иначе непонятно, каким микрофоном говорить)
        val via = if (e?.micKind == MicReader.MIC_HEADSET) " (" + tr("гарнитура", "гарнітура", "headset") + ")" else ""
        return tr("Слушаю", "Слухаю", "Listening") + via + ": " + list.take(4).joinToString(", ") + if (list.size > 4) "…" else ""
    }

    private val voiceCb = object : VoiceEngine.Callback {
        override fun onVoiceState(state: Int, note: String) {
            renderVoiceBand(if (state == VoiceEngine.STATE_ERROR || state == VoiceEngine.STATE_WARN) note else null)
        }

        override fun onVoiceLevel(level: Float) { touchpad.voiceLevel = level }

        override fun onVoiceCommand(cmd: VoiceCmd) {
            // палец на панели — касание важнее; команда пропадает
            if (touchpad.touching || android.os.SystemClock.uptimeMillis() - touchpad.touchEndAt < 300) return
            val a = Act.values().firstOrNull { it.id == cmd.act } ?: return
            if (prefs.haptics) { controller.vibrate(15); voiceEngine?.deaf(150) }
            when (a) {
                Act.SWIPE_UP -> controller.step(GestureEngine.A_UP)
                Act.SWIPE_DOWN -> controller.step(GestureEngine.A_DOWN)
                Act.SWIPE_LEFT -> controller.step(GestureEngine.A_LEFT)
                Act.SWIPE_RIGHT -> controller.step(GestureEngine.A_RIGHT)
                else -> controller.run(a)
            }
            touchpad.voiceHeard("«${cmd.word}» → ${a.title}", true)
        }

        override fun onVoiceMiss(text: String?) {
            touchpad.voiceHeard(if (text.isNullOrBlank()) "?" else "«${text.take(24)}»", false)
        }
    }

    /** ✎ «Голосовые команды»: пока окно открыто, вкладка не слушает (микрофон пишет образцы). */
    private fun openVoiceCmds() {
        val p = voiceCmds ?: VoiceCmdsPanel(this, prefs, voiceStore, { then -> ensureMic(then) }, { ms -> if (prefs.haptics) controller.vibrate(ms) },
            { v -> closePanel(v); updateVoice() }, { }).also { voiceCmds = it }
        voiceEngine?.stop()
        showPanel(p.view, Gravity.FILL)
        p.open()
        updateVoice()
    }

    // ------------------------------------------------------------------ панели

    private fun openVoice(mode: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingVoiceMode = mode
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        val v = voice ?: VoicePanel(this, prefs, controller) { closePanel(it); updateVoice() }.also { voice = it }
        // ④ слушает — отдать микрофон диктовке, вернуть после
        voiceEngine?.stop()
        showPanel(v.view, Gravity.BOTTOM)
        v.open(mode)
        updateVoice()
    }

    private var pendingVoiceMode = "text"

    private fun openKeyboard() {
        val k = keyboard ?: KeyboardPanel(this) { closePanel(it) }.also { keyboard = it }
        immersive(false) // в полноэкранном режиме Android не сжимает окно под клавиатуру
        showPanel(k.view, Gravity.TOP)
        k.open()
    }

    private fun openApps() {
        val a = appsPanel ?: AppsPanel(this) { closePanel(it) }.also { appsPanel = it }
        showPanel(a.view, Gravity.FILL)
        a.open()
    }

    private fun showPanel(v: View, gravity: Int) {
        (v.parent as? ViewGroup)?.removeView(v)
        // в горизонтальном пульте панель не растягиваем на всю ширину
        val lp = if (gravity == Gravity.FILL) FrameLayout.LayoutParams(-1, -1)
        else FrameLayout.LayoutParams(if (land) dpi(460f) else -1, -2, gravity or Gravity.CENTER_HORIZONTAL)
        root.addView(v, lp)
    }

    private fun closePanel(v: View) {
        root.removeView(v)
        if (Pad.isConnected && padBox.visibility == View.VISIBLE) immersive(true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_MIC -> if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                if (pendingVoiceMode == VOICE_TAB) { micThen?.invoke(); micThen = null; updateVoice() } else openVoice(pendingVoiceMode)
            } else {
                micThen = null
                Ui.toast(this, tr("Без микрофона голосовой ввод не работает", "Без мікрофона голосове введення не працює", "Voice input needs the microphone"))
                if (pendingVoiceMode == VOICE_TAB) renderVoiceBand(tr("Нет доступа к микрофону", "Немає доступу до мікрофона", "No microphone permission"))
            }
            REQ_SCAN -> {
                if (!Bt.isOn(this) && Bt.hasPermissions(this, forScan = false, forAdvertise = false)) enableBt()
                if (screenMode == "search") showSearch() else if (Pad.state == Pad.St.CONNECTING) { Pad.disconnect(); Pad.resumeLast() }
            }
        }
    }

    // ------------------------------------------------------------------ кнопки телефона-пульта

    /**
     * Кнопка гарнитуры (1.9, просьба 08.12): громче/тише на проводе или на USB-C гарнитуре — листание ленты в
     * любом режиме пульта, кнопка гарнитуры — пауза (тап в центр). Кнопки самого телефона — как раньше.
     */
    private fun fromHeadset(e: KeyEvent): Boolean {
        val d = e.device ?: return false
        if (d.isVirtual) return false
        if (Build.VERSION.SDK_INT >= 29 && d.isExternal) return true
        return HeadsetKeys.looksLikeHeadset(d.name)
    }

    private fun headsetKey(keyCode: Int, e: KeyEvent): Boolean =
        prefs.headsetKeys && Pad.isConnected && voice?.isOpen != true && keyCode in HeadsetKeys.CODES && fromHeadset(e) &&
            ProGate.allowed(FreePro.F.PAD_FEED)

    /** Кнопки гарнитуры листают в ③ Ленте и ④ Голосе: экран пульта не гаснет, запасной путь по громкости включён. */
    private fun headsetFeed(): Boolean =
        feedLike && Pad.isConnected && prefs.headsetKeys && voice?.isOpen != true && ProGate.allowed(FreePro.F.PAD_FEED)

    /**
     * Экран пульта не гаснет: скрытый режим, «не гасить экран» или гарнитура в ③/④ — при погашенном экране кнопки
     * USB-гарнитуры уходят системе, а не пульту (08.12 22:18: «практически не реагирует»). Громкость кнопок,
     * которые всё же достались системе, — музыкальная: по её смене листает запасной путь (HeadsetWatch).
     */
    private fun applyAwake() {
        val hs = headsetFeed()
        headset.enabled = hs
        headset.swap = prefs.volSwap
        val on = prefs.padHidden || prefs.keepPadAwake || (hs && headset.plugged)
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = if (hs && headset.plugged) android.media.AudioManager.STREAM_MUSIC else android.media.AudioManager.USE_DEFAULT_STREAM_TYPE
    }

    /** Чем листает кнопка: "headset", "phone" (громкость пульта в ③/④) или null — не шаг. */
    private fun stepRoute(code: Int, e: KeyEvent): String? = when {
        headsetKey(code, e) -> "headset"
        (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP) && Pad.isConnected && feedLike &&
            prefs.feedVolumeKeys && voice?.isOpen != true -> "phone"
        else -> null
    }

    /** Для каждой кнопки — время «нажал» (downTime), по которому шаг уже сделан. */
    private val keyDowns = HashMap<Int, Long>()

    /**
     * Кнопки гарнитуры и громкости ловятся раньше всего окна (до панелей и полей): одно нажатие — один шаг, сразу,
     * по «нажал». Если «нажал» не пришёл (бывает у USB-гарнитур), шаг — по «отпустил».
     */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) headset.keySeen()
        val route = stepRoute(code, e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && (code in HeadsetKeys.CODES)) logKeyIn(e, route)
        if (route == null) return super.dispatchKeyEvent(e)
        when (e.action) {
            KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) { keyDowns[code] = e.downTime; stepKey(code, e, route) }
            KeyEvent.ACTION_UP -> if (keyDowns.remove(code) != e.downTime) stepKey(code, e, "$route-up")
        }
        return true
    }

    private fun stepKey(code: Int, e: KeyEvent, how: String) {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP -> {
                val next = (code == KeyEvent.KEYCODE_VOLUME_DOWN) != prefs.volSwap
                stepDir(if (next) GestureEngine.A_UP else GestureEngine.A_DOWN, e, how)
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> stepDir(GestureEngine.A_UP, e, how)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> stepDir(GestureEngine.A_DOWN, e, how)
            else -> {
                controller.run(Act.TAP_CENTER)
                controller.vibrate(15)
                voiceEngine?.deaf(KEY_DEAF_MS)
            }
        }
    }

    /**
     * Шаг ленты кнопкой (гарнитуры или пульта): сначала — на экран, потом вибро (08.12: «гарнитура запаздывает»).
     * Голос ④ на миг глохнет: щелчок кнопки у микрофона гарнитуры — не слово.
     */
    private fun stepDir(dir: Int, e: KeyEvent?, how: String) {
        controller.step(dir)
        controller.feedback(GestureEngine.FB_STEP)
        voiceEngine?.deaf(KEY_DEAF_MS)
        if (e == null) ua.touchbridge.core.Events.log("pad", "key step", "how" to how, "rtt" to Pad.rtt)
    }

    /**
     * В журнал — каждая кнопка гарнитуры/громкости, дошедшая до пульта (первые 80, дальше каждая 20-я и медленные):
     * от какого устройства, чем листала (route; пусто — не листала), сколько шла до пульта и задержка связи.
     */
    private fun logKeyIn(e: KeyEvent, route: String?) {
        val lag = SystemClock.uptimeMillis() - e.eventTime
        keyLogN++
        if (keyLogN > 80 && lag <= KEY_SLOW_MS && keyLogN % 20 != 0) return
        val d = e.device
        ua.touchbridge.core.Events.log("pad", "key", "code" to KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_"),
            "route" to (route ?: ""), "lag_ms" to lag, "rtt" to Pad.rtt, "dev" to (d?.name ?: "?").take(32),
            "ext" to (Build.VERSION.SDK_INT >= 29 && d?.isExternal == true), "mode" to mode, "conn" to Pad.isConnected)
    }
    private var keyLogN = 0

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // кнопки гарнитуры и громкость пульта в ③/④ листают — это раньше, в dispatchKeyEvent
        // громкость пульта управляет экраном — Pro; без Pro кнопки громкости — обычные
        if (Pad.isConnected && prefs.volumeKeys && voice?.isOpen != true && ProGate.allowedAct(Act.VOL_UP)) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { controller.run(Act.VOL_UP); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { controller.run(Act.VOL_DOWN); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // кнопки гарнитуры и шаги ③/④ — в dispatchKeyEvent
        if (Pad.isConnected && prefs.volumeKeys && ProGate.allowedAct(Act.VOL_UP) &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val top = root.getChildAt(root.childCount - 1)
        if (top !== connectBox && top !== padBox) {
            voice?.let { if (it.view === top) { it.close(); return } }
            keyboard?.let { if (it.view === top) { it.close(); return } }
            appsPanel?.let { if (it.view === top) { it.close(); return } }
            voiceCmds?.let { if (it.view === top) { it.close(); return } }
        }
        // на вводе кода и при подключении «Назад» возвращает к поиску, а не закрывает пульт
        if (screenMode == "code" || screenMode == "connecting") { Pad.disconnect(); showSearch(); return }
        if (Pad.isConnected && prefs.backKey && padBox.visibility == View.VISIBLE) {
            controller.run(Act.BACK)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    companion object {
        private const val ROTATE_ID = ModeSwitchView.ROTATE
        private const val REQ_SCAN = 11
        private const val REQ_MIC = 12
        /** Разрешение на микрофон спрошено для вкладки ④ (а не для панели «Голос»). */
        private const val VOICE_TAB = "tab"
        private const val REQ_NOTIF = 13
        /** Размер кнопок ☀ и 👁 в углу. */
        private const val CORNER_DP = 88f
        /** Голос ④ не слышит после нажатия кнопки (щелчок у микрофона гарнитуры). */
        private const val KEY_DEAF_MS = 600
        /** Нажатие дошло до пульта позже — в журнал каждое (после первых 80 — иначе каждое 20-е). */
        private const val KEY_SLOW_MS = 120L
    }
}
