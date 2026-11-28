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
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Pad
import ua.touchbridge.pad.PadController
import ua.touchbridge.pad.Sched
import ua.touchbridge.pad.TbSink
import ua.touchbridge.pad.Target
import ua.touchbridge.ui.Ui.add

/**
 * Роль «Тач-панель»: поиск экрана, ввод кода и сам пульт.
 *
 * Вертикально: сверху плитки, посередине одна поверхность (режимы ① свайпы, ② мышь, TikTok),
 * снизу плитки под большим пальцем.
 * Горизонтально: строка значков сверху и под ней две зоны рядом — мышь (курсор, двойной тап — нажать)
 * и свайпы (зона как сам экран: где коснулись, там и касание). Зоны работают одновременно,
 * каждая под своим большим пальцем.
 */
class PadActivity : Base() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var connectBox: FrameLayout
    private lateinit var padBox: LinearLayout
    private lateinit var statusName: TextView
    private lateinit var statusInfo: TextView
    private lateinit var statusDot: View
    private lateinit var bar: LinearLayout
    private lateinit var texts: LinearLayout
    private lateinit var barIcons: List<View>
    private lateinit var zones: LinearLayout
    private lateinit var tiles: TileBarView
    private lateinit var tilesBottom: TileBarView
    private lateinit var touchpad: TouchpadView
    private lateinit var engine: GestureEngine
    lateinit var controller: PadController
        private set
    /** Зона свайпов горизонтального пульта: своя поверхность, свой движок, своя отправка. */
    private lateinit var swipePad: TouchpadView
    private lateinit var swipeEngine: GestureEngine
    private lateinit var swipeController: PadController
    /** Пульт сейчас горизонтальный (две зоны). */
    private var land = false
    private var voice: VoicePanel? = null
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
                        var id: String? = null, var probe: Int = 0)
    private val found = LinkedHashMap<String, Found>()
    private var btScanner: ua.touchbridge.core.BtScanner? = null
    private var lanScanner: LanScanner? = null
    private var scanning = false
    private var foundList: LinearLayout? = null
    private var searchLogo: LogoView? = null

    private val padListener: (Pad.Ev) -> Unit = { onPadEvent(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.role = "pad"
        Pad.init(this)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        applyOrientation()
        root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        connectBox = FrameLayout(this)
        padBox = buildPad()
        arrange()
        root.addView(padBox, FrameLayout.LayoutParams(-1, -1))
        root.addView(connectBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    /** «Авто» — по датчику, даже если в телефоне выключен автоповорот: повернули пульт — получили две зоны. */
    private fun applyOrientation() {
        requestedOrientation = when (prefs.orientation) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!::padBox.isInitialized || nowLand == land) return
        arrange()
        applyPrefs()
        renderStatus()
        showZoneHints()
    }

    override fun onResume() {
        super.onResume()
        keepLink = false
        Pad.listen(padListener)
        applyOrientation()
        arrange()   // могли поменять зоны местами в настройках
        applyPrefs()
        // при первом запуске сразу спрашиваем разрешения Bluetooth — без них ни поиска, ни связи
        if (!askedPerms && !Bt.hasPermissions(this, forScan = true, forAdvertise = false)) {
            askedPerms = true
            requestPermissions(Bt.permissions(forScan = true, forAdvertise = false), REQ_SCAN)
        }
        if (!Pad.resumeLast()) showSearch() else onPadEvent(Pad.Ev.STATE)
        ua.touchbridge.update.Updater.prefetch(this)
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
        Pad.unlisten(padListener)
        stopScan()
        voice?.close()
        if (previewOn) setPreview(false)
        engine.onCancel()
        swipeEngine.onCancel()
    }

    override fun onStop() {
        super.onStop()
        // экран телефона погас или ушли в другое приложение — связь отпускаем, при возврате она вернётся сама
        if (!isChangingConfigurations && !keepLink) {
            Pad.disconnect()
            // скачанное обновление ставим, когда пультом не пользуются
            ua.touchbridge.update.Updater.installIfReady(this)
        }
    }

    // ------------------------------------------------------------------ тачпад

    private fun buildPad(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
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
        barIcons = listOf(
            barIcon("help") { info(tr("Жесты", "Жести", "Gestures"), modeHelp()) },
            barIcon("settings") { openOwn(SettingsActivity::class.java) },
            barIcon("exit") { Pad.disconnect(); showSearch() },
        )

        // вертикально: верхняя панель — редкие действия; нижняя, под большим пальцем, — режимы, навигация, громкость.
        // горизонтально: одна плотная строка в строке состояния
        fun tileBar() = TileBarView(this).apply {
            onTap = { a -> controller.run(a) }
            onLong = { openOwn(TileEditorActivity::class.java) }
            isActive = { a ->
                when (a) {
                    Act.MUTE -> Pad.status?.muted == true
                    Act.SCREEN -> Pad.status?.screenOn == false
                    Act.SPEED -> Pad.status?.hold == true
                    Act.MODE1 -> !land && prefs.padMode == "finger"
                    Act.MODE2 -> !land && prefs.padMode == "mouse"
                    Act.TIKTOK -> !land && prefs.padMode == "tiktok"
                    Act.PREVIEW -> previewOn
                    Act.NIGHT -> prefs.night
                    Act.ROTATE -> prefs.orientation != "auto"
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

        val sched = object : Sched {
            override fun post(delayMs: Long, r: () -> Unit): Any { val run = Runnable { r() }; main.postDelayed(run, delayMs); return run }
            override fun cancel(token: Any?) { (token as? Runnable)?.let { main.removeCallbacks(it) } }
        }
        // поверхность + движок жестов + отправка; у каждой зоны свой набор, поэтому они не мешают друг другу
        fun surface(pad: TouchpadView): Pair<PadController, GestureEngine> {
            val ctl = PadController(this, prefs, TbSink()) { a -> padAction(a) }
            ctl.mapDirect = { x, y -> pad.mapDirect(x, y) }
            ctl.padSize = {
                val d = resources.displayMetrics.density
                floatArrayOf(pad.width / d, pad.height / d)
            }
            val eng = GestureEngine(sched, ctl)
            pad.engine = eng
            pad.onBatch = { ctl.batch(it) }
            return ctl to eng
        }
        touchpad = TouchpadView(this)
        surface(touchpad).let { controller = it.first; engine = it.second }
        swipePad = TouchpadView(this)
        surface(swipePad).let { swipeController = it.first; swipeEngine = it.second }
        swipeEngine.mode = GestureEngine.MODE_TOUCH
        swipePad.look = TouchpadView.LOOK_TOUCH
        return box
    }

    /** Разложить пульт под текущий поворот: вертикально — одна поверхность, горизонтально — две зоны. */
    private fun arrange() {
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        engine.onCancel()
        swipeEngine.onCancel()
        for (v in listOf(statusDot, texts, tiles, tilesBottom, touchpad, swipePad, bar, zones) + barIcons) (v.parent as? ViewGroup)?.removeView(v)
        bar.addView(statusDot, LinearLayout.LayoutParams(dpi(9f), dpi(9f)).apply { rightMargin = dpi(8f) })
        if (land) {
            // значки — над обеими зонами
            bar.setPadding(dpi(12f), dpi(2f), dpi(4f), 0)
            statusName.maxWidth = dpi(104f)
            statusInfo.maxWidth = dpi(104f)
            bar.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(6f) })
            bar.addView(tiles, LinearLayout.LayoutParams(0, -2, 1f))
            for (v in barIcons) { v.setPadding(dpi(8f), dpi(9f), dpi(8f), dpi(9f)); bar.addView(v, LinearLayout.LayoutParams(dpi(38f), dpi(40f))) }
            val left = if (prefs.swapZones) swipePad else touchpad
            val right = if (prefs.swapZones) touchpad else swipePad
            zones.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
            zones.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
            padBox.addView(bar, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(zones, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            bar.setPadding(dpi(14f), dpi(6f), dpi(6f), dpi(2f))
            statusName.maxWidth = Int.MAX_VALUE
            statusInfo.maxWidth = Int.MAX_VALUE
            bar.addView(texts, Ui.lp(0, -2, 1f))
            for (v in barIcons) { v.setPadding(dpi(10f), dpi(8f), dpi(10f), dpi(8f)); bar.addView(v, LinearLayout.LayoutParams(dpi(44f), dpi(40f))) }
            padBox.addView(bar, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(tiles, LinearLayout.LayoutParams(-1, -2))
            padBox.addView(touchpad, LinearLayout.LayoutParams(-1, 0, 1f))
            padBox.addView(tilesBottom, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(8f) })
        }
        // мини-экран живёт на той поверхности, которая изображает экран
        val shown = Pad.preview.takeIf { previewOn }
        previewPad().preview = shown
        (if (previewPad() === touchpad) swipePad else touchpad).preview = null
    }

    /** На какой поверхности показывать мини-экран: в горизонтальном пульте — в зоне свайпов. */
    private fun previewPad(): TouchpadView = if (land) swipePad else touchpad

    private fun applyPrefs() {
        prefs.migrateTiles()
        val mode = prefs.padMode
        if (land) {
            tiles.compact = true
            // обе панели плиток — в одну строку; ① и ② не нужны: обе зоны уже на экране
            tiles.tiles = (prefs.tiles + prefs.bottomTiles).filter { it != Act.MODE1 && it != Act.MODE2 }.distinct()
            tiles.visibility = View.VISIBLE
            engine.mode = GestureEngine.MODE_MOUSE
            touchpad.look = TouchpadView.LOOK_MOUSE
            touchpad.hint = Help.zoneMouse
            touchpad.modeLabel = tr("МЫШЬ", "МИША", "MOUSE")
            swipePad.hint = Help.zoneTouch
            swipePad.modeLabel = tr("СВАЙПЫ", "СВАЙПИ", "SWIPES")
        } else {
            tiles.compact = false
            tiles.tiles = prefs.tiles
            tiles.rows = prefs.tileRows
            tiles.labels = prefs.tileLabels
            tilesBottom.tiles = prefs.bottomTiles
            tilesBottom.labels = prefs.tileLabels
            tiles.visibility = if (prefs.tiles.isEmpty()) View.GONE else View.VISIBLE
            tilesBottom.visibility = if (prefs.bottomTiles.isEmpty()) View.GONE else View.VISIBLE
            engine.mode = when (mode) {
                "finger" -> GestureEngine.MODE_TOUCH
                "tiktok" -> GestureEngine.MODE_FEED
                else -> GestureEngine.MODE_MOUSE
            }
            touchpad.look = when (mode) {
                "finger" -> TouchpadView.LOOK_TOUCH
                "tiktok" -> TouchpadView.LOOK_FEED
                else -> TouchpadView.LOOK_MOUSE
            }
            touchpad.hint = modeHelp()
            touchpad.modeLabel = when (mode) {
                "finger" -> "① " + tr("СВАЙПЫ", "СВАЙПИ", "SWIPES")
                "tiktok" -> "TIKTOK"
                else -> "② " + tr("МЫШЬ", "МИША", "MOUSE")
            }
        }
        for (e in listOf(engine, swipeEngine)) {
            e.tapToClick = prefs.tapToClick
            e.panHorizontal = prefs.panHorizontal
        }
        touchpad.showHints = prefs.hints
        swipePad.showHints = prefs.hints
        applyNight()
        if (prefs.keepPadAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun showZoneHints() {
        touchpad.showHintNow()
        if (land) swipePad.showHintNow()
    }

    private fun modeHelp(): String = if (land) Help.zoneMouse + "\n\n" + Help.zoneTouch else when (prefs.padMode) {
        "finger" -> Help.touchGestures
        "tiktok" -> Help.feedGestures
        else -> Help.gestures
    }

    private fun refreshTiles() { tiles.invalidate(); tilesBottom.invalidate() }

    /** Режимы одного пальца в вертикальном пульте: ① «Свайпы», ② «Мышь», TikTok. */
    private fun setMode(mode: String) {
        val changed = prefs.padMode != mode
        engine.onCancel()
        prefs.padMode = mode
        applyPrefs()
        refreshTiles()
        touchpad.showHintNow()
        if (changed) Ui.toast(this, when (mode) {
            "finger" -> tr("① Свайпы: панель — как сам экран. Где коснулись — там касание, держите — держится",
                "① Свайпи: панель — як сам екран. Де торкнулися — там дотик, тримаєте — тримається",
                "① Swipes: the pad is the screen. A touch lands where you touch; hold and it stays down")
            "tiktok" -> tr("TikTok: вверх/вниз — видео, влево/вправо — страницы, держать — ×2",
                "TikTok: вгору/вниз — відео, ліворуч/праворуч — сторінки, тримати — ×2",
                "TikTok: up/down — videos, left/right — pages, hold — 2×")
            else -> tr("② Мышь: курсор, двойной тап — нажать, два пальца — листать",
                "② Миша: курсор, подвійний тап — натиснути, два пальці — гортати",
                "② Mouse: cursor, double tap — click, two fingers — scroll")
        })
        // кнопка TikTok заодно открывает само приложение на экране
        if (mode == "tiktok") Pad.send(P.APP_OPEN_NAME, Out().str("TikTok").done())
    }

    /** Плитка «Поворот»: закрепить пульт в другом положении (вернуть «по датчику» — в настройках). */
    private fun rotate() {
        prefs.orientation = if (land) "portrait" else "landscape"
        applyOrientation()
        refreshTiles()
        Ui.toast(this, if (prefs.orientation == "landscape")
            tr("Горизонтально: слева мышь, справа свайпы", "Горизонтально: ліворуч миша, праворуч свайпи", "Sideways: mouse on the left, swipes on the right")
        else tr("Вертикально. Поворот по датчику — в настройках", "Вертикально. Поворот за датчиком — у налаштуваннях", "Upright. Sensor rotation is in Settings"))
    }

    private fun applyNight() {
        val n = prefs.night
        tiles.night = n
        tilesBottom.night = n
        touchpad.night = n
        swipePad.night = n
        val lp = window.attributes
        lp.screenBrightness = if (n) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        statusName.alpha = if (n) 0.35f else 1f
        statusInfo.alpha = if (n) 0.35f else 1f
    }

    @Suppress("DEPRECATION")
    private fun immersive(on: Boolean) {
        window.decorView.systemUiVisibility = if (on) (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) else 0
    }

    /** Действия самой панели (плитки и жесты). */
    private fun padAction(a: Act) {
        when (a) {
            Act.VOICE -> openVoice(prefs.voiceMode)
            Act.KEYBOARD -> openKeyboard()
            Act.APPS -> openApps()
            Act.MODE1 -> setMode("finger")
            Act.MODE2 -> setMode("mouse")
            // в горизонтальном пульте зона свайпов уже есть — кнопка просто открывает TikTok
            Act.TIKTOK -> if (land) Pad.send(P.APP_OPEN_NAME, Out().str("TikTok").done()) else setMode("tiktok")
            Act.ROTATE -> rotate()
            Act.PREVIEW -> setPreview(!previewOn)
            Act.NIGHT -> { prefs.night = !prefs.night; applyNight(); refreshTiles() }
            else -> {}
        }
    }

    private fun setPreview(on: Boolean) {
        val sdk = Pad.welcome?.sdk ?: 0
        if (on && sdk in 1..29) {
            Ui.toast(this, tr("Мини-экран: на экране нужен Android 11+", "Міні-екран: на екрані потрібен Android 11+", "Mini screen needs Android 11+ on the screen"))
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
            Pad.Ev.STATE -> renderState()
            Pad.Ev.STATUS -> { renderStatus(); refreshTiles() }
            Pad.Ev.RTT -> renderStatus()
            Pad.Ev.FIELD -> keyboard?.onField(Pad.field)
            Pad.Ev.APPS, Pad.Ev.ICON -> appsPanel?.refresh()
            Pad.Ev.PREVIEW -> if (previewOn) previewPad().preview = Pad.preview
            Pad.Ev.CURSOR -> previewPad().let { it.cursorNx = Pad.cursorNx; it.cursorNy = Pad.cursorNy; it.invalidate() }
            Pad.Ev.TOAST -> Pad.lastToast?.let { Ui.toast(this, it) }
        }
    }

    private fun renderStatus() {
        val via = if (Pad.kind == "lan") "Wi‑Fi" else "Bluetooth"
        val s = Pad.status
        val parts = ArrayList<String>()
        if (!land) parts.add(via)   // в горизонтальной строке места мало — только заряд и задержка
        if (Pad.rtt >= 0) parts.add("${Pad.rtt} " + tr("мс", "мс", "ms"))
        if (s != null) parts.add("🔋" + s.battery + "%" + (if (s.charging) "⚡" else ""))
        statusName.text = Pad.screenName
        statusInfo.text = parts.joinToString(" · ")
    }

    private fun renderState() {
        when (Pad.state) {
            Pad.St.CONNECTED -> {
                wasConnected = true
                stopScan()
                connectBox.visibility = View.GONE
                connectBox.removeAllViews()
                screenMode = ""
                if (padBox.visibility != View.VISIBLE) showZoneHints()
                padBox.visibility = View.VISIBLE
                touchpad.message = null
                swipePad.message = null
                statusDot.background = Ui.rounded(C.OK, 5f, this)
                immersive(true)
                renderStatus()
                refreshTiles()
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
        val msg = Pad.message ?: tr("Откройте TouchBridge на экране", "Відкрийте TouchBridge на екрані", "Open TouchBridge on the screen device")
        if (screenMode == "connecting") { connectingMsg?.text = msg; return }
        val col = Ui.column(this, 24f).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.add(LogoView(this).apply { mode = LogoView.Mode.SEARCH }).layoutParams = LinearLayout.LayoutParams(dpi(140f), dpi(140f)).apply { topMargin = dpi(60f); gravity = Gravity.CENTER_HORIZONTAL }
        col.add(Ui.title(this, tr("Подключаюсь", "Підключаюся", "Connecting")).apply { gravity = Gravity.CENTER }, 12f)
        col.add(Ui.caption(this, Pad.screenName).apply { gravity = Gravity.CENTER; textSize = 16f })
        connectingMsg = Ui.caption(this, msg).apply { gravity = Gravity.CENTER }
        col.add(connectingMsg!!, 8f)
        col.add(Ui.button(this, tr("Другие устройства", "Інші пристрої", "Other devices"), "search") { Pad.disconnect(); showSearch() }, 28f)
        setConnectView("connecting", Ui.scroll(this, col))
    }

    private fun showCode() {
        if (screenMode != "code") {
            codeDigits = ""
            val col = Ui.column(this, 24f).apply { gravity = Gravity.CENTER_HORIZONTAL }
            col.add(Ui.title(this, tr("Код с экрана", "Код з екрана", "Code from the screen")).apply { gravity = Gravity.CENTER }, 24f)
            col.add(Ui.caption(this, tr("На экране «${Pad.screenName}» показаны 3 цифры. Введите их здесь.",
                "На екрані «${Pad.screenName}» показано 3 цифри. Введіть їх тут.",
                "The screen “${Pad.screenName}” shows 3 digits. Enter them here.")).apply { gravity = Gravity.CENTER; textSize = 15f }, 8f)
            val cells = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            codeCells = (0 until 3).map {
                Ui.text(this, "", 40f, C.TEXT, Ui.bold).apply {
                    gravity = Gravity.CENTER
                    background = Ui.rounded(C.CARD, 16f, this@PadActivity, C.LINE, 1.5f)
                    cells.addView(this, LinearLayout.LayoutParams(dpi(64f), dpi(76f)).apply { leftMargin = dpi(6f); rightMargin = dpi(6f) })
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
                        setOnClickListener { key(k) }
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
        else if (codeDigits.length < 3) codeDigits += k
        codeMsg?.text = ""
        renderCode()
        if (codeDigits.length == 3) {
            controller.vibrate(15)
            Pad.submitCode(codeDigits)
        }
    }

    private fun showSearch(error: String? = null) {
        val col = Ui.column(this, 20f)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = LogoView(this).apply { mode = LogoView.Mode.SEARCH }
        searchLogo = logo
        head.addView(logo, LinearLayout.LayoutParams(dpi(76f), dpi(76f)))
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(14f), 0, 0, 0) }
        ht.addView(Ui.title(this, tr("Тач-панель", "Тач-панель", "Touchpad")))
        ht.addView(Ui.caption(this, tr("Найдите экран для управления", "Знайдіть екран для керування", "Find a screen to control")))
        head.addView(ht, Ui.lp(0, -2, 1f))
        col.add(head)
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
        col.add(sectionTitle(tr("Подсказка", "Підказка", "Tip")), 6f)
        col.add(Ui.text(this, tr(
            "На втором устройстве откройте TouchBridge → «Экран». Он покажет своё имя для поиска и сделает себя видимым. Найденный экран попросит 3-значный код.",
            "На другому пристрої відкрийте TouchBridge → «Екран». Він покаже своє ім'я для пошуку і зробить себе видимим. Знайдений екран попросить 3-значний код.",
            "On the other device open TouchBridge → “Screen”. It shows its name and becomes visible. The screen will ask for a 3-digit code.",
        ), 14f, C.DIM))
        col.add(Ui.row(this, "screen_role", tr("Сменить роль", "Змінити роль", "Change role"),
            tr("Сделать это устройство экраном", "Зробити цей пристрій екраном", "Make this device the screen")) {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true))
        }, 8f)
        col.add(Ui.row(this, "settings", tr("Настройки", "Налаштування", "Settings")) { openOwn(SettingsActivity::class.java) })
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
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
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
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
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
        found[k] = Found(k, "bt", Bt.deviceName(d), mac = d.address)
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
        val items = found.values.sortedWith(compareByDescending<Found> { it.probe == 2 }.thenBy { it.probe == 3 }.thenBy { it.name.lowercase() })
        if (items.isEmpty()) {
            list.addView(Ui.caption(this, if (scanning) tr("Ищу экраны поблизости…", "Шукаю екрани поблизу…", "Looking for screens nearby…")
            else tr("Ничего не найдено. Откройте «Экран» на втором устройстве и нажмите «Искать снова».",
                "Нічого не знайдено. Відкрийте «Екран» на другому пристрої та натисніть «Шукати знову».",
                "Nothing found. Open “Screen” on the other device and tap “Search again”.")).apply { setPadding(dpi(4f), dpi(10f), dpi(4f), dpi(10f)) })
            return
        }
        for (f in items) {
            val sub = when {
                f.kind == "lan" -> "Wi‑Fi · TouchBridge ✓"
                f.probe == 2 -> "Bluetooth · TouchBridge ✓"
                f.probe == 1 -> "Bluetooth · " + tr("проверяю…", "перевіряю…", "checking…")
                f.probe == 3 -> "Bluetooth · " + tr("экран TouchBridge не найден", "екран TouchBridge не знайдено", "no TouchBridge screen")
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
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(tr("Управлять экраном", "Керувати екраном", "Control screen"))
            .setItems(names.toTypedArray()) { _, i ->
                if (i < screens.size) Pad.connectSaved(screens[i]) else { Pad.disconnect(); showSearch() }
            }.show()
    }

    // ------------------------------------------------------------------ панели

    private fun openVoice(mode: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingVoiceMode = mode
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        val v = voice ?: VoicePanel(this, prefs, controller) { closePanel(it) }.also { voice = it }
        showPanel(v.view, Gravity.BOTTOM)
        v.open(mode)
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
            REQ_MIC -> if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) openVoice(pendingVoiceMode)
            else Ui.toast(this, tr("Без микрофона голосовой ввод не работает", "Без мікрофона голосове введення не працює", "Voice input needs the microphone"))
            REQ_SCAN -> {
                if (!Bt.isOn(this) && Bt.hasPermissions(this, forScan = false, forAdvertise = false)) enableBt()
                if (screenMode == "search") showSearch() else if (Pad.state == Pad.St.CONNECTING) { Pad.disconnect(); Pad.resumeLast() }
            }
        }
    }

    // ------------------------------------------------------------------ кнопки телефона-пульта

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (Pad.isConnected && prefs.volumeKeys && voice?.isOpen != true) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { controller.run(Act.VOL_UP); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { controller.run(Act.VOL_DOWN); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (Pad.isConnected && prefs.volumeKeys && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val top = root.getChildAt(root.childCount - 1)
        if (top !== connectBox && top !== padBox) {
            voice?.let { if (it.view === top) { it.close(); return } }
            keyboard?.let { if (it.view === top) { it.close(); return } }
            appsPanel?.let { if (it.view === top) { it.close(); return } }
        }
        if (Pad.isConnected && prefs.backKey && padBox.visibility == View.VISIBLE) {
            controller.run(Act.BACK)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    companion object {
        private const val REQ_SCAN = 11
        private const val REQ_MIC = 12
    }
}
