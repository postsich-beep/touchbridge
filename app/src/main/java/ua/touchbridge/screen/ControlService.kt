package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import ua.touchbridge.R
import ua.touchbridge.core.Act
import ua.touchbridge.core.Field
import ua.touchbridge.core.In
import ua.touchbridge.core.L
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.Status
import ua.touchbridge.core.Welcome
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.ui.ScreenActivity
import ua.touchbridge.ui.WakeActivity
import ua.touchbridge.update.Updater
import kotlin.math.abs

/**
 * Служба спецвозможностей — «руки» TouchBridge на управляемом экране.
 * Пока роль устройства — «Экран», служба ждёт тач-панель по Bluetooth и Wi‑Fi и выполняет её команды:
 * курсор, нажатия, прокрутка, системные кнопки, громкость, текст, запуск приложений, мини-экран.
 */
class ControlService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    lateinit var overlay: Overlay
        private set
    private lateinit var injector: Injector
    private lateinit var text: TextOps
    private lateinit var apps: AppCatalog
    private lateinit var preview: Preview
    private var server: ScreenServer? = null
    private var cx = 0f
    private var cy = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var fieldWatch = false
    private var lastCursorSent = 0L
    private var previewOn = false
    private val size = IntArray(2)
    private var wifiBoost: ua.touchbridge.core.WifiBoost? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        L.apply(prefs.uiLang)
        overlay = Overlay(this)
        injector = Injector(this, main) { size }
        injector.onLatch = { x, y, down -> overlay.finger(x, y, down) }
        text = TextOps(this)
        apps = AppCatalog(this)
        preview = Preview(this, main) { jpeg, w, h ->
            server?.active?.link?.sendBulk(P.PREVIEW_FRAME, Out().u16(w).u16(h).bytes(jpeg).done())
        }
        preview.isScreenOn = { isScreenOn() }
        preview.canSend = { (server?.active?.link?.bulkBacklog() ?: 99) < 30 }
        updateSize()
        cx = size[0] / 2f
        cy = size[1] / 2f
        applyOverlayPrefs()
        ScreenHub.service = this
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction("android.bluetooth.adapter.action.STATE_CHANGED")
        }
        // только системные события; «Отключить» из уведомления идёт в закрытый DisconnectReceiver
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, f)
        injector.onLatchLost = { sendStatus() }
        applyRole()
        main.postDelayed(updateTick, 60_000)
    }

    // Все таймеры службы — под try/catch: упавшая служба спецвозможностей сама не поднимается,
    // пока её не включат заново в настройках.
    private val updateTick = object : Runnable {
        override fun run() {
            try { Updater.backgroundCheck(this@ControlService) { server?.active == null } } catch (_: Exception) {}
            main.postDelayed(this, 3600_000L)
        }
    }

    private val statusTick = object : Runnable {
        override fun run() {
            try { sendStatus() } catch (_: Exception) {}
            main.postDelayed(this, 30_000)
        }
    }

    /** Когда с пульта пришёл последний кадр (любой, и пинг тоже) — uptime. */
    @Volatile var lastRxAt = 0L

    /**
     * Сторож удержания: связь замолчала (пинг каждые 2 с), а палец всё ещё прижат — отпускаем его
     * через 3,5 с, не дожидаясь 9 с до разрыва (иначе TikTok успел бы открыть меню долгого нажатия).
     */
    private val holdGuard = object : Runnable {
        override fun run() {
            try {
                if (!injector.streaming) return
                if (SystemClock.uptimeMillis() - lastRxAt > HOLD_SILENCE_MS) {
                    injector.streamCancel()
                    overlay.finger(0f, 0f, false)
                    return
                }
                main.postDelayed(this, 500)
            } catch (_: Exception) {}
        }
    }

    private fun guardHold() { main.removeCallbacks(holdGuard); main.postDelayed(holdGuard, 500) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> sendStatus()
                else -> server?.kickBluetooth()
            }
        }
    }

    /** Сервер работает только пока роль устройства — «Экран». */
    fun applyRole() {
        // без согласия на раскрытие (правила Play) пульт не принимаем, даже если службу включили в обход приложения
        if (prefs.role == "screen" && !ua.touchbridge.ui.Consent.given(prefs)) {
            server?.stop()
            server = null
            ScreenHub.set(ScreenHub.Snap(ScreenHub.St.WAITING, note = tr("Откройте Too-Touch и разрешите управление", "Відкрийте Too-Touch і дозвольте керування", "Open Too-Touch and allow control")))
            return
        }
        if (prefs.role == "screen") {
            if (server == null) server = ScreenServer(this).also { it.start() }
        } else {
            server?.stop()
            server = null
            ScreenHub.set(ScreenHub.Snap(ScreenHub.St.WAITING, note = tr("Роль устройства — не «Экран»", "Роль пристрою — не «Екран»", "This device is not in Screen role")))
        }
    }

    fun restartServer() { server?.stop(); server = null; applyRole() }
    fun disconnect() = server?.disconnect()
    fun kickBluetooth() = server?.kickBluetooth()

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        when (key) {
            "role", "a11y_consent_ver" -> applyRole()
            "lan" -> restartServer()
            "cursor_size", "cursor_hide", "show_touches", "cursor_smooth" -> applyOverlayPrefs()
            "screen_awake" -> overlay.keepAwake(server?.active != null && prefs.keepScreenOn)
            "ui_lang" -> L.apply(prefs.uiLang)
        }
    }

    private fun applyOverlayPrefs() {
        overlay.sizeLevel = prefs.cursorSize
        overlay.hideAfterMs = prefs.cursorHideSec * 1000L
        overlay.showTouches = prefs.showTouches
        overlay.smoothMs = when (prefs.cursorSmooth) { 0 -> 0f; 2 -> 60f; else -> 32f }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) { try { feed.onEvent(e, size[1]) } catch (_: Exception) {}; return }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) feed.onWindow(e.packageName?.toString())
        if (!fieldWatch) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                main.removeCallbacks(fieldTick)
                main.postDelayed(fieldTick, 150)
            }
        }
    }

    private val fieldTick = Runnable { try { sendField() } catch (_: Exception) {} }
    private val undim = Runnable { try { if (server?.active == null) overlay.dim(false) } catch (_: Exception) {} }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val ow = size[0].toFloat().coerceAtLeast(1f)
        val oh = size[1].toFloat().coerceAtLeast(1f)
        if (!::injector.isInitialized) return   // служба ещё не подключена системой
        updateSize()
        // тема, шрифт, язык — размер тот же: ничего не трогаем (раньше терялись шаги в очереди)
        if (size[0].toFloat() == ow && size[1].toFloat() == oh) return
        // экран повернули — живое касание в старых координатах дало бы скачок
        injector.streamCancel()
        cx = cx / ow * size[0]
        cy = cy / oh * size[1]
        clampCursor()
        // «×2» держит палец у левого края — после поворота край другой
        if (injector.latched) { injector.latchOff(); injector.latchOn(size[0] * LATCH_X, size[1] * 0.40f) }
        steps.clear()
        server?.active?.let { sendWelcome(it) }
    }

    override fun onDestroy() {
        ScreenHub.service = null
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        try { prefs.sp.unregisterOnSharedPreferenceChangeListener(this) } catch (_: Exception) {}
        destroyed = true
        stepToken++
        main.removeCallbacksAndMessages(null)
        sigThread?.quitSafely()
        sigThread = null
        sigHandler = null
        server?.stop()
        server = null
        if (::preview.isInitialized) preview.stop()
        if (::overlay.isInitialized) overlay.release()
        ScreenHub.set(ScreenHub.Snap(ScreenHub.St.NO_SERVICE))
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun updateSize() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val p = Point()
        d.getRealSize(p)
        size[0] = p.x
        size[1] = p.y
    }

    private val density: Float get() = resources.displayMetrics.density

    private fun clampCursor() {
        cx = cx.coerceIn(0f, size[0] - 1f)
        cy = cy.coerceIn(0f, size[1] - 1f)
    }

    // ---------------------------------------------------------------- подключение

    fun onConnected(s: ScreenServer.Session) {
        main.removeCallbacks(undim)
        sendWelcome(s)
        sendStatus()
        overlay.keepAwake(prefs.keepScreenOn)
        if (s.link.kind == "lan") {
            if (wifiBoost == null) wifiBoost = ua.touchbridge.core.WifiBoost(this, foreground = false)
            wifiBoost?.on()
        }
        overlay.moveCursor(cx, cy)
        main.removeCallbacks(statusTick)
        main.postDelayed(statusTick, 30_000)
        notifyConnected(s.padName, s.link.kind)
    }

    /**
     * Связь кончилась (пропала, панель сменилась, служба остановлена): всё, что пульт держал, отпускаем.
     * Касание отменяется, а не «отпускается» — иначе удерживаемый палец сработал бы как нажатие.
     */
    fun onDisconnected() {
        fieldWatch = false
        previewOn = false
        preview.stop()
        injector.reset()
        steps.clear()
        main.removeCallbacks(stepNext)
        main.removeCallbacks(holdGuard)
        // отложенная проверка шага больше не нужна — без пульта запасной свайп был бы лишним
        stepToken++
        feed.end()
        feed.invalidateSnap()
        feedActiveUntil = 0L
        main.removeCallbacks(snapTick)
        main.removeCallbacks(snapOnce)
        seriesBefore = null; seriesAct = null
        stepBusy = false
        overlay.finger(0f, 0f, false)
        overlay.keepAwake(false)
        // «тусклый экран» держим ещё 30 с: связь могла мигнуть (на работе экран не должен вдруг вспыхнуть);
        // пульт так и не вернулся — яркость как была, чтобы телефоном можно было пользоваться
        main.removeCallbacks(undim)
        if (overlay.dimmed) main.postDelayed(undim, 30_000L)
        wifiBoost?.off()
        overlay.hideCursor()
        main.removeCallbacks(statusTick)
        cancelNotification()
    }

    private fun caps(): Int {
        var c = 0
        if (Build.VERSION.SDK_INT >= 24) c = c or P.CAP_GESTURES
        if (Build.VERSION.SDK_INT >= 26) c = c or P.CAP_STREAM
        if (Build.VERSION.SDK_INT >= 28) c = c or P.CAP_LOCK
        // снимки экрана («Мини-экран») — только в сборке с GitHub: в Play этой функции нет и в раскрытии её нет
        if (Build.VERSION.SDK_INT >= 30) c = c or P.CAP_IME_ENTER or (if (Act.previewAllowed) P.CAP_SCREENSHOT else 0)
        return c or P.CAP_POINT or P.CAP_FLICK
    }

    private fun sendWelcome(s: ScreenServer.Session) {
        s.link.send(P.WELCOME, Welcome(size[0], size[1], density, Build.VERSION.SDK_INT, caps(), ua.touchbridge.core.Bt.myName(this)).encode())
    }

    private fun isScreenOn(): Boolean = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    fun sendStatus() {
        val link = server?.active?.link ?: return
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        val muted = if (Build.VERSION.SDK_INT >= 23) am.isStreamMute(AudioManager.STREAM_MUSIC) else vol == 0
        link.send(P.STATUS, Status(pct.coerceIn(0, 100), plugged, isScreenOn(), muted || vol == 0, vol, injector.latched, overlay.dimmed).encode())
    }

    private fun sendField() {
        val link = server?.active?.link ?: return
        link.send(P.FIELD_STATE, text.state().encode())
    }

    private fun toast(s: ScreenServer.Session, msg: String) = s.link.send(P.TOAST, Out().str(msg).done())

    private fun sendCursor(force: Boolean = false) {
        if (!previewOn) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastCursorSent < 50) return
        lastCursorSent = now
        server?.active?.link?.send(P.CURSOR, Out().f32(cx / size[0]).f32(cy / size[1]).done())
    }

    private fun moveBy(dxDp: Float, dyDp: Float) {
        cx += dxDp * density
        cy += dyDp * density
        clampCursor()
        overlay.moveCursor(cx, cy)
        sendCursor()
    }

    // ---------------------------------------------------------------- команды

    fun handle(s: ScreenServer.Session, type: Int, data: ByteArray) {
        val r = In(data)
        // касание, прокрутка, ввод — картинка может смениться: снимок «до шага» ленты больше не годится;
        // прочитаем заново, когда касания стихнут
        if (type in SNAP_BREAKERS) screenTouched()
        try {
            when (type) {
                P.MOVE -> moveBy(r.f32(), r.f32())
                P.POINT -> {
                    // режим «Палец»: стрелка встаёт под палец, ничего не нажимая
                    cx = r.f32() * size[0]; cy = r.f32() * size[1]; clampCursor()
                    overlay.moveCursor(cx, cy)
                    sendCursor()
                }
                P.CLICK -> {
                    val n = r.u8()
                    if (!injector.canGesture) { toast(s, needAndroid(7)); return }
                    if (n >= 2) injector.doubleTap(cx, cy) else injector.tap(cx, cy)
                    overlay.moveCursor(cx, cy)
                    overlay.ripple()
                }
                P.LONG_PRESS -> {
                    if (!injector.canGesture) { toast(s, needAndroid(7)); return }
                    injector.longPress(cx, cy)
                    overlay.ripple(long = true)
                }
                P.DRAG -> {
                    val ph = r.u8(); val dx = r.f32(); val dy = r.f32()
                    when (ph) {
                        P.PH_DOWN -> { injector.streamDown(cx, cy); overlay.ripple(long = true); guardHold() }
                        P.PH_MOVE -> { moveBy(dx, dy); injector.streamTo(cx, cy, if (r.has()) r.u16() else 0) }
                        else -> injector.streamUp()
                    }
                }
                P.SCROLL -> {
                    val ph = r.u8(); val dx = r.f32(); val dy = r.f32()
                    when (ph) {
                        P.PH_DOWN -> {
                            // палец ставим так, чтобы в сторону движения хватило хода
                            val w = size[0]; val h = size[1]
                            // 1.1: в режиме «Экран» пульт присылает, где лежат пальцы, — листаем под ними
                            val at = if (r.has()) floatArrayOf(r.f32() * w, r.f32() * h) else null
                            if (at != null) { scrollX = at[0].coerceIn(w * 0.05f, w * 0.95f); scrollY = at[1].coerceIn(h * 0.1f, h * 0.9f) }
                            else if (prefs.scrollAnchor == "center") { scrollX = w / 2f; scrollY = h / 2f }
                            else if (abs(dx) > abs(dy)) {
                                scrollX = if (dx < 0) cx.coerceIn(w * 0.45f, w * 0.85f) else cx.coerceIn(w * 0.15f, w * 0.55f)
                                scrollY = cy.coerceIn(h * 0.15f, h * 0.85f)
                            } else {
                                scrollX = cx.coerceIn(w * 0.1f, w * 0.9f)
                                scrollY = if (dy < 0) cy.coerceIn(h * 0.45f, h * 0.85f) else cy.coerceIn(h * 0.15f, h * 0.55f)
                            }
                            injector.streamDown(scrollX, scrollY)
                            guardHold()
                            if (dx != 0f || dy != 0f) scrollBy(dx, dy)
                            overlay.finger(scrollX, scrollY, true)
                        }
                        P.PH_MOVE -> { scrollBy(dx, dy, if (r.has()) r.u16() else 0); overlay.finger(scrollX, scrollY, true) }
                        P.PH_CANCEL -> { injector.streamCancel(); overlay.finger(scrollX, scrollY, false) }
                        else -> { injector.streamUp(); overlay.finger(scrollX, scrollY, false) }
                    }
                }
                P.FLICK -> {
                    val alongX = r.u8() == 1
                    val d = r.f32()
                    val ms = r.u16()
                    val at = if (r.has()) floatArrayOf(r.f32() * size[0], r.f32() * size[1]) else null
                    flick(alongX, d, ms, at)
                }
                P.BADGE -> overlay.badge(r.str(16))
                P.PINCH -> injector.pinch(cx, cy, r.f32())
                P.TAP_AT -> {
                    cx = r.f32() * size[0]; cy = r.f32() * size[1]; clampCursor()
                    injector.tap(cx, cy); overlay.moveCursor(cx, cy); overlay.ripple()
                }
                P.TOUCH_ABS -> {
                    val ph = r.u8()
                    val x = (r.f32() * size[0]).coerceIn(0f, size[0] - 1f)
                    val y = (r.f32() * size[1]).coerceIn(0f, size[1] - 1f)
                    val ghost = r.has() && (r.u8() and 1) != 0
                    val dt = if (r.has()) r.u16() else 0
                    if (ghost) {
                        // виртуальный палец: курсор остаётся там, куда его навели, на экране виден «призрак пальца»
                        when (ph) {
                            P.PH_DOWN -> { injector.streamDown(x, y); overlay.finger(x, y, true); guardHold() }
                            P.PH_MOVE -> { injector.streamTo(x, y, dt); overlay.finger(x, y, true) }
                            P.PH_CANCEL -> { injector.streamCancel(); overlay.finger(x, y, false) }
                            else -> { injector.streamTo(x, y); injector.streamUp(); overlay.finger(x, y, false) }
                        }
                    } else {
                        cx = x; cy = y
                        when (ph) {
                            P.PH_DOWN -> { injector.streamDown(cx, cy); overlay.moveCursor(cx, cy); overlay.ripple(); guardHold() }
                            P.PH_MOVE -> { injector.streamTo(cx, cy, dt); overlay.moveCursor(cx, cy) }
                            P.PH_CANCEL -> injector.streamCancel()
                            else -> { injector.streamTo(cx, cy); injector.streamUp() }
                        }
                        sendCursor(ph != P.PH_MOVE)
                    }
                }
                P.ACTION -> perform(s, Act.of(r.str(64)) ?: Act.NONE)
                P.TEXT_INSERT -> { val t = r.str(); val enter = r.bool(); text.insert(t, enter)?.let { toast(s, it) }; scheduleField() }
                P.FIELD_SET -> { text.set(r.str(), r.i32(), r.i32())?.let { toast(s, it) } }
                P.FIELD_GET -> sendField()
                P.FIELD_WATCH -> { fieldWatch = r.bool(); if (fieldWatch) sendField() }
                P.TEXT_DELETE -> { text.delete(r.bool())?.let { toast(s, it) }; scheduleField() }
                P.TEXT_UNDO -> { text.undo()?.let { toast(s, it) }; scheduleField() }
                P.IME_ENTER -> { text.enter()?.let { toast(s, it) }; scheduleField(400) }
                P.APPS_GET -> sendApps(s)
                P.APP_LAUNCH -> {
                    setHold(false)
                    if (!apps.launch(r.str(256))) toast(s, tr("Не удалось открыть", "Не вдалося відкрити", "Could not open"))
                }
                P.APP_OPEN_NAME -> {
                    val name = r.str(256)
                    setHold(false)
                    val a = apps.find(name)
                    if (a != null && apps.launch(a.pkg)) toast(s, tr("Открываю: ", "Відкриваю: ", "Opening: ") + a.label)
                    else toast(s, trf("Не нашёл приложение «{0}»", "Не знайшов застосунок «{0}»", "App “{0}” not found", name))
                }
                P.PREVIEW_CTL -> {
                    val on = r.bool()
                    val fps = if (r.has()) r.f32() else prefs.previewFps
                    previewOn = on && preview.supported
                    if (previewOn) {
                        preview.intervalMs = (1000f / fps.coerceIn(0.2f, 4f)).toLong()
                        preview.maxWidth = if (s.link.kind == "lan") 540 else 360
                        preview.start()
                        sendCursor(true)
                    } else preview.stop()
                    if (on && !preview.supported) toast(s, needAndroid(11))
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun scrollBy(dxDp: Float, dyDp: Float, dtMs: Int = 0) {
        scrollX = (scrollX + dxDp * density).coerceIn(1f, size[0] - 2f)
        scrollY = (scrollY + dyDp * density).coerceIn(1f, size[1] - 2f)
        injector.streamTo(scrollX, scrollY, dtMs)
    }

    /**
     * Мазок двумя пальцами: один готовый свайп, длина — по силе мазка (15–45 % экрана), 120 мс.
     * d — путь пальцев в dp экрана со знаком: пальцы вверх (d < 0) — содержимое едет вверх, как от пальца.
     */
    private fun flick(alongX: Boolean, d: Float, ms: Int, at: FloatArray?) {
        if (!injector.canGesture || d == 0f) return
        val w = size[0].toFloat(); val h = size[1].toFloat()
        val span = if (alongX) w else h
        val len = (abs(d) * density * 4f).coerceIn(span * 0.15f, span * 0.45f)
        val sign = if (d < 0) -1f else 1f
        val dur = 120L
        // старт и конец — не ближе 8 % ширины / 12 % высоты к краю: там системные жесты MIUI («назад»,
        // «домой», шторка), мазок у самого края сработал бы как они
        if (alongX) {
            val y = (at?.get(1) ?: cy).coerceIn(h * 0.15f, h * 0.85f)
            val mid = (at?.get(0) ?: w / 2f).coerceIn(len / 2f + w * 0.08f, w - len / 2f - w * 0.08f)
            injector.swipe(mid - sign * len / 2f, y, mid + sign * len / 2f, y, dur)
            overlay.finger(mid + sign * len / 2f, y, false)
        } else {
            val x = (at?.get(0) ?: cx).coerceIn(w * 0.1f, w * 0.9f)
            val mid = (at?.get(1) ?: h / 2f).coerceIn(len / 2f + h * 0.12f, h - len / 2f - h * 0.12f)
            injector.swipe(x, mid - sign * len / 2f, x, mid + sign * len / 2f, dur)
            overlay.finger(x, mid + sign * len / 2f, false)
        }
    }

    // ---- шаги ленты: «следующее / предыдущее видео», «вбок» — по очереди, не обрывая друг друга
    //
    // 1.8 (жалоба «листает с задержкой»): раньше перед каждым свайпом служба на главном потоке читала весь экран
    // (обход дерева спецвозможностей TikTok — сотни узлов, каждый — запрос в чужое приложение), а следующий шаг
    // ждал, пока закончится проверка предыдущего (~0,65 с на шаг). Теперь: «что на экране до шага» берётся из
    // снимка, сделанного в фоне, пока лента стояла; свайп уходит сразу; следующий шаг — через STEP_GAP_MS после
    // отпускания; проверка «сдвинулась ли лента» — для последнего шага серии, чтение «после» — в фоне. Серию
    // в одну сторону проверяет её последний шаг по снимку до первого: не сдвинулось ничего — запасной путь.

    private class Step(val a: Act, val at: Long)
    private val steps = ArrayDeque<Step>()
    private var stepBusy = false
    private val stepNext = Runnable { stepBusy = false; try { runStep() } catch (_: Exception) {} }

    private fun opposite(a: Act, b: Act) =
        (a == Act.SWIPE_UP && b == Act.SWIPE_DOWN) || (a == Act.SWIPE_DOWN && b == Act.SWIPE_UP) ||
            (a == Act.SWIPE_LEFT && b == Act.SWIPE_RIGHT) || (a == Act.SWIPE_RIGHT && b == Act.SWIPE_LEFT)

    private var lastStepAct: Act? = null
    private var lastStepAt = 0L
    private var stepToken = 0
    /** Когда система доиграла последний свайп шага (uptime). */
    private var lastStepDoneAt = -100_000L
    /** Серия быстрых шагов в одну сторону: снимок до её первого шага и её направление. */
    private var seriesBefore: String? = null
    private var seriesAct: Act? = null
    /** Служба остановлена: ответы фонового чтения больше ничего не делают. */
    private var destroyed = false

    /**
     * Новый шаг: встречный гасит последний в очереди, больше трёх не копим. Тот же шаг второй раз быстрее
     * 0,12 с — повтор (человек так быстро два отдельных свайпа не сделает), отбрасываем: одно действие —
     * один результат.
     */
    private fun queueStep(a: Act) {
        val now = SystemClock.uptimeMillis()
        if (a == lastStepAct && now - lastStepAt < 120) return
        lastStepAct = a; lastStepAt = now
        val last = steps.lastOrNull()
        if (last != null && opposite(last.a, a)) steps.removeLast()
        else if (steps.size < 3) steps.addLast(Step(a, now))
        if (!stepBusy) runStep()
    }

    private val feed by lazy { FeedCheck(this) }
    private val stepStats = StepStats()

    /** Фоновый поток чтения экрана: обход дерева спецвозможностей не держит службу (касания, шаги, связь). */
    private var sigThread: android.os.HandlerThread? = null
    private var sigHandler: Handler? = null
    private val sig: Handler?
        get() {
            if (destroyed) return null
            sigHandler?.let { return it }
            val t = android.os.HandlerThread("feed-sig").apply { start() }
            sigThread = t
            return Handler(t.looper).also { sigHandler = it }
        }

    /** Снимок «что на экране» можно читать: служба жива, шаг не идёт и не ждёт. */
    private val snapOk: () -> Boolean = { !destroyed && !stepBusy && steps.isEmpty() }

    /** Лента в работе (шаг был недавно): пока так, снимок обновляется в фоне. */
    private var feedActiveUntil = 0L
    private val snapTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (destroyed || now > feedActiveUntil) return
            // сразу после шага экран ещё едет — снимок сделает сама проверка
            if (now - lastStepDoneAt > STEP_CHECK_MS + 200) feed.snapNow(sig, main, size[0], size[1], feed.generation, snapOk)
            main.postDelayed(this, SNAP_EVERY_MS)
        }
    }
    /** Касание с пульта (пауза, ×2…) сбросило снимок — прочитать заново, когда всё успокоится. */
    private val snapOnce = Runnable { feed.snapNow(sig, main, size[0], size[1], feed.generation, snapOk) }

    /** Пульт тронул экран не шагом ленты: снимок и серия шагов больше не годятся; снимок — заново, когда стихнет. */
    private fun screenTouched() {
        feed.invalidateSnap()
        seriesBefore = null; seriesAct = null
        if (SystemClock.uptimeMillis() > feedActiveUntil) return
        main.removeCallbacks(snapOnce)
        main.postDelayed(snapOnce, SNAP_SOON_MS)
    }

    private fun runStep() {
        val s = steps.removeFirstOrNull() ?: return
        val a = s.a
        val w = size[0].toFloat(); val h = size[1].toFloat()
        stepBusy = true
        // если система не ответит, через секунду очередь всё равно пойдёт дальше
        main.removeCallbacks(stepNext)
        main.postDelayed(stepNext, 1000)
        // ответ системы приходит и на отменённый шаг — считаем только ответ на свой, текущий
        val my = ++stepToken
        val now = SystemClock.uptimeMillis()
        val vertical = a == Act.SWIPE_UP || a == Act.SWIPE_DOWN
        // «что на экране до шага» — для проверки вверх/вниз (фото-карусель, реклама — см. FeedCheck):
        // свежий снимок из фона — свайп не ждёт; снимка нет и это не серия — прочитать сейчас, как до 1.8
        var pre = StepStats.PRE_NONE
        var readMs = 0L
        val before: String? = if (!vertical) null else feed.snapFor(now)?.also { pre = StepStats.PRE_SNAP }
            ?: if (now - lastStepDoneAt > SERIES_MS) {
                pre = StepStats.PRE_SYNC
                try { feed.signature(size[0], size[1]) } catch (_: Exception) { null }.also { readMs = SystemClock.uptimeMillis() - now }
            } else null
        feed.notePkg(before)
        // серия в одну сторону: её проверит последний шаг — по снимку до первого; сменили сторону — серия кончилась
        // (вверх и сразу вниз вернули бы ту же картинку — «не сдвинулось» было бы ложным)
        val checkBefore: String? = when {
            !vertical -> { seriesBefore = null; seriesAct = null; null }
            before != null -> { seriesBefore = before; seriesAct = a; before }
            seriesAct == a && now - lastStepDoneAt <= SERIES_MS -> seriesBefore
            else -> { seriesBefore = null; seriesAct = null; null }
        }
        // экран сейчас поедет: снимок до шага больше не годится
        feed.invalidateSnap()
        main.removeCallbacks(snapOnce)
        if (vertical) feed.begin()
        feedActiveUntil = now + FEED_ACTIVE_MS
        main.removeCallbacks(snapTick)
        main.postDelayed(snapTick, SNAP_EVERY_MS)
        val wait = now - s.at
        stepStats.step(wait, pre, readMs)?.let { ua.touchbridge.core.Events.log("feed", "screen steps", *it.toTypedArray()) }
        if (wait > SLOW_LOG_MS || readMs > SLOW_LOG_MS) ua.touchbridge.core.Events.log("feed", "screen slow step", "wait_ms" to wait, "read_ms" to readMs, "pre" to StepStats.preName(pre))
        val done: () -> Unit = {
            if (my == stepToken && !destroyed) {
                main.removeCallbacks(stepNext)
                lastStepDoneAt = SystemClock.uptimeMillis()
                // скроллы ленты считаем с этого момента: раньше — докрутка прошлого шага серии
                if (vertical) feed.arm(lastStepDoneAt + 30)
                // следующий шаг — почти сразу; проверка этого идёт сама по себе и очередь не держит
                main.postDelayed(stepNext, STEP_GAP_MS)
                if (vertical) main.postDelayed({ checkStep(a, checkBefore, my) }, STEP_CHECK_MS)
                else feed.snapLater(sig, main, size[0], size[1], STEP_CHECK_MS, snapOk)
            }
        }
        when (a) {
            Act.SWIPE_UP -> injector.swipe(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.30f, STEP_SWIPE_MS, done)
            Act.SWIPE_DOWN -> injector.swipe(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.72f, STEP_SWIPE_MS, done)
            Act.SWIPE_LEFT -> injector.swipe(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f, 200, done)
            else -> injector.swipe(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f, 200, done)
        }
    }

    /**
     * Через ~0,4 с после шага: лента сдвинулась? Проверяется последний шаг серии: пошёл новый — этот уже не важен.
     * Нет — попросить ленту саму, иначе свайп из другого места. Чтение экрана — в фоне.
     */
    private fun checkStep(a: Act, before: String?, my: Int) {
        if (destroyed) return
        if (my != stepToken || stepBusy) { stepStats.result(StepStats.RES_SKIP); return }
        if (feed.sawScroll || before == null) {
            stepStats.result(if (feed.sawScroll) StepStats.RES_SCROLL else StepStats.RES_UNCHECKED)
            feed.end()
            // лента встала — снимок для следующего шага
            feed.snapLater(sig, main, size[0], size[1], 150, snapOk)
            return
        }
        val bg = sig ?: return
        val w = size[0]; val h = size[1]
        val g = feed.generation
        val t = SystemClock.uptimeMillis()
        bg.post {
            val after = try { feed.signature(w, h) } catch (_: Exception) { null }
            main.post { try { afterCheck(a, before, after, my, g, t) } catch (_: Exception) { feed.end() } }
        }
    }

    private fun afterCheck(a: Act, before: String, after: String?, my: Int, readGen: Int, readAt: Long) {
        if (destroyed) return
        // пока читали экран, пошёл новый шаг — проверять нечего
        if (my != stepToken || stepBusy) { stepStats.result(StepStats.RES_SKIP); return }
        val moved = FeedText.moved(before, after, feed.sawScroll)
        feed.end()
        if (moved) {
            stepStats.result(StepStats.RES_TEXT)
            // «после» прочитано, когда лента уже стояла, — это и есть снимок для следующего шага
            feed.setSnap(after, readAt, readGen)
            return
        }
        // не сдвинулась (карусель, реклама): запасной путь; пока он идёт, новые шаги ждут в очереди
        seriesBefore = null; seriesAct = null
        stepBusy = true
        val up = a == Act.SWIPE_UP
        if (feed.scrollPager(up, size[1])) {
            stepStats.result(StepStats.RES_PAGER)
            ua.touchbridge.core.Events.log("feed", "screen retry", "how" to "pager")
            feed.invalidateSnap()
            main.removeCallbacks(stepNext)
            main.postDelayed(stepNext, STEP_GAP_MS + 200)
            feed.snapLater(sig, main, size[0], size[1], STEP_CHECK_MS + 250, snapOk)
            return
        }
        stepStats.result(StepStats.RES_SWIPE2)
        ua.touchbridge.core.Events.log("feed", "screen retry", "how" to "swipe")
        val w = size[0].toFloat(); val h = size[1].toFloat()
        val next = ++stepToken
        val done: () -> Unit = {
            if (next == stepToken && !destroyed) {
                main.removeCallbacks(stepNext)
                lastStepDoneAt = SystemClock.uptimeMillis()
                main.postDelayed(stepNext, STEP_GAP_MS)
                feed.snapLater(sig, main, size[0], size[1], STEP_CHECK_MS, snapOk)
            }
        }
        main.removeCallbacks(stepNext)
        main.postDelayed(stepNext, 1000)
        feed.invalidateSnap()
        // с середины экрана и медленнее: мимо карточки рекламы внизу, карусели хватает времени отдать мазок ленте
        if (up) injector.swipe(w * 0.5f, h * 0.48f, w * 0.5f, h * 0.10f, 300, done)
        else injector.swipe(w * 0.5f, h * 0.22f, w * 0.5f, h * 0.66f, 300, done)
    }

    private fun scheduleField(delay: Long = 200) {
        if (!fieldWatch) return
        main.removeCallbacks(fieldTick)
        main.postDelayed(fieldTick, delay)
    }

    private fun sendApps(s: ScreenServer.Session) {
        Thread {
            val list = apps.list()
            val o = Out().i32(list.size)
            list.forEach { o.str(it.pkg).str(it.label) }
            s.link.sendBulk(P.APPS, o.done())
            for (a in list) {
                if (!s.link.isOpen) break
                while (s.link.isOpen && s.link.bulkBacklog() > 40) Thread.sleep(50)
                val png = apps.iconPng(a.pkg) ?: continue
                s.link.sendBulk(P.APP_ICON, Out().str(a.pkg).bytes(png).done())
            }
        }.start()
    }

    private fun needAndroid(v: Int) = trf("На экране нужен Android {0} или новее", "На екрані потрібен Android {0} або новіший", "The screen device needs Android {0} or newer", v)

    /**
     * «×2»: виртуальный палец прижат у левого края экрана — TikTok, Reels и Shorts ускоряют видео, пока его
     * держат. После каждого жеста палец возвращается сам (см. Injector).
     */
    private fun setHold(on: Boolean) {
        if (on == injector.latched) return
        if (on) injector.latchOn(size[0] * LATCH_X, size[1] * 0.40f) else injector.latchOff()
        sendStatus()
    }

    private fun perform(s: ScreenServer.Session, a: Act) {
        val w = size[0].toFloat()
        val h = size[1].toFloat()
        // действие может сменить картинку — снимок «до шага» ленты больше не годится (шаги делают это сами)
        if (a !in SNAP_QUIET_ACTS) screenTouched()
        if (a.minSdk > Build.VERSION.SDK_INT) {
            toast(s, needAndroid(when (a.minSdk) { 24 -> 7; 26 -> 8; 28 -> 9; 30 -> 11; else -> a.minSdk }))
            return
        }
        // «×2» держит палец на экране: уходим из приложения — отпускаем, иначе он зажал бы что-нибудь на рабочем столе
        when (a) {
            Act.HOME, Act.RECENTS, Act.NOTIFICATIONS, Act.QUICK, Act.POWER_MENU, Act.SCREEN, Act.ASSISTANT -> setHold(false)
            Act.BACK -> injector.latchPause(700)
            else -> {}
        }
        when (a) {
            Act.SPEED -> setHold(!injector.latched)
            Act.DIM -> { overlay.dim(!overlay.dimmed); sendStatus() }
            Act.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Act.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Act.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            Act.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            Act.QUICK -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            Act.POWER_MENU -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            Act.SCREENSHOT -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            Act.SCREEN -> if (isScreenOn()) lockScreen(s) else wakeScreen()
            Act.FORWARD -> injector.swipe(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f, 220)
            Act.SWIPE_LEFT, Act.SWIPE_RIGHT, Act.SWIPE_UP, Act.SWIPE_DOWN -> queueStep(a)
            Act.TAP_CENTER -> { injector.tap(w / 2, h / 2); cx = w / 2; cy = h / 2; overlay.moveCursor(cx, cy); overlay.ripple() }
            Act.LIKE -> { injector.doubleTap(w / 2, h / 2); cx = w / 2; cy = h / 2; overlay.moveCursor(cx, cy); overlay.ripple() }
            Act.CLICK -> { injector.tap(cx, cy); overlay.moveCursor(cx, cy); overlay.ripple() }
            Act.LONG_PRESS -> { injector.longPress(cx, cy); overlay.moveCursor(cx, cy); overlay.ripple(true) }
            Act.CURSOR_CENTER -> { cx = w / 2; cy = h / 2; overlay.moveCursor(cx, cy); sendCursor(true) }
            Act.VOL_UP -> volume(AudioManager.ADJUST_RAISE)
            Act.VOL_DOWN -> volume(AudioManager.ADJUST_LOWER)
            Act.MUTE -> toggleMute()
            Act.PLAY -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            Act.NEXT_TRACK -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            Act.PREV_TRACK -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            Act.ASSISTANT -> assistant(s)
            else -> {}
        }
        if (a == Act.VOL_UP || a == Act.VOL_DOWN || a == Act.MUTE) main.postDelayed({ sendStatus() }, 150)
    }

    private fun volume(dir: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        // громче на максимуме и тише на нуле ничего не меняют — это не отказ системы
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val expect = !muted && ((dir == AudioManager.ADJUST_RAISE && before < max) || (dir == AudioManager.ADJUST_LOWER && before > 0))
        if (expect) checkVolume(am, if (dir == AudioManager.ADJUST_RAISE) "up" else "down", before, muted)
    }

    @Suppress("DEPRECATION")
    private fun toggleMute() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)
        if (Build.VERSION.SDK_INT >= 23) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
        else am.setStreamMute(AudioManager.STREAM_MUSIC, am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0)
        if (Build.VERSION.SDK_INT >= 23) checkVolume(am, "mute", before, muted)
    }

    /** Когда последний раз писали в журнал, что громкость не изменилась (не чаще раза в [VOL_LOG_MS]). */
    private var volIgnoredAt = 0L

    /**
     * Журнал (1.8): Android 17 молча игнорирует смену громкости из фона, если у приложения нет видимого окна или
     * фоновой службы (Background audio hardening; служба спецвозможностей в исключениях не названа). Через 150 мс
     * сверяем громкость: не изменилась — строка «volume ignored» с версией Android. По журналам с телефонов решим,
     * нужна ли «Экрану» своя фоновая служба (см. docs/android17-volume.md). Поведение не меняется.
     */
    private fun checkVolume(am: AudioManager, what: String, before: Int, mutedBefore: Boolean) {
        if (am.isVolumeFixed) return
        main.postDelayed({
            val after = try { am.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (_: Exception) { return@postDelayed }
            val mutedAfter = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)
            if (after != before || mutedAfter != mutedBefore) return@postDelayed
            val now = SystemClock.uptimeMillis()
            if (volIgnoredAt != 0L && now - volIgnoredAt < VOL_LOG_MS) return@postDelayed
            volIgnoredAt = now
            ua.touchbridge.core.Events.log("screen", "volume ignored", "what" to what, "sdk" to Build.VERSION.SDK_INT,
                "vol" to before, "max" to am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), "muted" to mutedBefore,
                "screen_on" to isScreenOn())
        }, 150)
    }

    private fun mediaKey(code: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun assistant(s: ScreenServer.Session) {
        for (action in listOf(Intent.ACTION_VOICE_COMMAND, Intent.ACTION_ASSIST, "android.speech.action.WEB_SEARCH")) {
            try {
                startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {}
        }
        toast(s, tr("Ассистент не найден", "Асистента не знайдено", "No assistant found"))
    }

    private fun lockScreen(s: ScreenServer.Session) {
        if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        else toast(s, needAndroid(9))
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "touchbridge:wake",
            )
            wl.acquire(3000)
        } catch (_: Exception) {}
        main.postDelayed({
            if (!isScreenOn()) try {
                startActivity(Intent(this, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Exception) {}
        }, 500)
        if (prefs.swipeUnlock) main.postDelayed({
            val w = size[0].toFloat(); val h = size[1].toFloat()
            injector.swipe(w / 2, h * 0.92f, w / 2, h * 0.35f, 250)
        }, 1100)
        main.postDelayed({ sendStatus() }, 1300)
    }

    // ---------------------------------------------------------------- уведомление

    private fun notifyConnected(name: String, kind: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Подключение", "Підключення", "Connection"), NotificationManager.IMPORTANCE_LOW))
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val open = PendingIntent.getActivity(this, 1, Intent(this, ScreenActivity::class.java), flags)
            val stop = PendingIntent.getBroadcast(this, 2, Intent(this, DisconnectReceiver::class.java), flags)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
            val via = if (kind == "lan") "Wi‑Fi" else "Bluetooth"
            val n = b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(tr("Пульт подключён", "Пульт підключено", "Remote connected"))
                .setContentText("$name · $via")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(@Suppress("DEPRECATION") Notification.Action.Builder(0, tr("Отключить", "Відключити", "Disconnect"), stop).build())
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (_: Exception) {}
    }

    private fun cancelNotification() {
        try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID) } catch (_: Exception) {}
    }

    /** «Отключить» в уведомлении: панель отключается (вызывает закрытый DisconnectReceiver). */
    fun disconnectPad() { server?.disconnect() }

    companion object {
        private const val CHANNEL = "link"
        private const val NOTIF_ID = 7
        /**
         * Пауза после отпускания до следующего шага ленты (1.8: было 280 мс плюс ожидание проверки — ~0,65 с на шаг).
         * Следующий свайп подхватывает ленту на излёте, как пальцем, и листает дальше.
         */
        private const val STEP_GAP_MS = 180L
        /** Свайп шага вверх/вниз (1.8: было 160 мс) — лента начинает перелистываться раньше. */
        private const val STEP_SWIPE_MS = 120L
        /** Шаг позже этого после предыдущего — не серия: «до шага» можно прочитать и сейчас. */
        private const val SERIES_MS = 1200L
        /** Снимок «что на экране» в фоне: как часто и сколько после последнего шага (лента в работе). */
        private const val SNAP_EVERY_MS = 1500L
        private const val FEED_ACTIVE_MS = 120_000L
        /** Касание с пульта сбросило снимок — прочитать заново через столько тишины. */
        private const val SNAP_SOON_MS = 450L
        /** Шаг ждал или читал экран дольше этого — отдельной строкой в журнал. */
        private const val SLOW_LOG_MS = 200L
        /** Команды пульта, после которых картинка может смениться: снимок «до шага» ленты сбрасывается. */
        private val SNAP_BREAKERS = setOf(P.CLICK, P.LONG_PRESS, P.DRAG, P.SCROLL, P.FLICK, P.PINCH, P.TAP_AT, P.TOUCH_ABS,
            P.TEXT_INSERT, P.FIELD_SET, P.TEXT_DELETE, P.TEXT_UNDO, P.IME_ENTER, P.APP_LAUNCH, P.APP_OPEN_NAME)
        /** Действия, которые картинку ленты не меняют (шаги сбрасывают снимок сами). */
        private val SNAP_QUIET_ACTS = setOf(Act.SWIPE_UP, Act.SWIPE_DOWN, Act.SWIPE_LEFT, Act.SWIPE_RIGHT,
            Act.VOL_UP, Act.VOL_DOWN, Act.MUTE, Act.DIM, Act.SPEED, Act.NONE)
        /** Через сколько после свайпа смотреть, сдвинулась ли лента (анимация перелистывания успевает кончиться). */
        private const val STEP_CHECK_MS = 420L
        /** Связь молчит столько (пинг раз в 2 с) — прижатый палец отпускаем. */
        private const val HOLD_SILENCE_MS = 3500L
        /** «Громкость не изменилась» — в журнал не чаще раза в столько (человек жмёт «Громче» много раз подряд). */
        private const val VOL_LOG_MS = 10_000L
        /** «×2»: палец у левого края — дальше полосы жеста «назад» MIUI. */
        const val LATCH_X = 0.10f

        fun isEnabled(ctx: Context): Boolean {
            val s = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ctx.packageName + "/" + ControlService::class.java.name
            val short = ctx.packageName + "/." + ControlService::class.java.name.removePrefix(ctx.packageName + ".")
            return s.split(':').any { it.equals(me, true) || it.equals(short, true) }
        }
    }
}
