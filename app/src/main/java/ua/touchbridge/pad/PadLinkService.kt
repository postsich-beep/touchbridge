package ua.touchbridge.pad

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import ua.touchbridge.R
import ua.touchbridge.core.Events
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf

/**
 * Пульт при погашенном экране (1.1.9): погасили экран тач-панели кнопкой питания — связь с экраном не рвётся,
 * а кнопки громкости пульта листают ленту (вниз — следующее видео, вверх — предыдущее) в любом режиме.
 *
 * Почему служба работает всё время, пока пульт подключён и открыт: запустить её в момент, когда экран уже
 * гаснет, Android 12+ может не дать (приложение в этот миг считается фоновым) — в 1.1.8 так и выходило.
 * Пока экран горит, служба только показывает уведомление «пульт подключён» и ничего не держит.
 *
 * Экран погас — служба «взводится»: не даёт процессору уснуть (иначе связь замолчит и экран её закроет) и
 * ловит кнопки громкости двумя путями сразу, потому что прошивки ведут себя по-разному:
 *  1) медиасеанс с удалённой громкостью (как у трансляции на колонку) — система отдаёт ему «громче / тише»;
 *  2) если сеанс кнопок не получил, система меняет громкость музыки — пока пульт взведён, на нём неслышно
 *     «играет» тишина, громкость музыки стоит посередине; её изменение и есть нажатие, после него громкость
 *     сразу возвращается на место. Свою громкость музыки пульт возвращает, когда экран снова включат.
 * Разблокировали и ушли в другое приложение или 20 минут без нажатий — связь отпускается.
 */
class PadLinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var ctl: PadController? = null
    /** Медиасеанс: нажатие и отпускание приходят отдельно. */
    private val keys = KeyStepper()
    /** Громкость музыки: отпусканий нет — нажатия различаются по паузе. */
    private val volKeys = KeyStepper(300L)

    private var started = false
    private var quitting = false
    private var listening = false
    private var armed = false
    private var session: MediaSession? = null
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var silence: Thread? = null
    private var savedVol = -1
    private var midVol = -1
    private var stepsOff = 0
    private var armedAt = 0L
    /** Сколько нажатий при погашенном экране уже записано в журнал. */
    private var offLog = 0

    private val idle = Runnable { quit(disconnect = true) }
    private val leftPad = Runnable { if (!ua.touchbridge.App.anyVisible) quit(disconnect = true) }

    private val padListener: (Pad.Ev) -> Unit = { e ->
        if (e == Pad.Ev.STATE) {
            if (Pad.state == Pad.St.IDLE || Pad.state == Pad.St.FAILED) quit(disconnect = false) else notifyState()
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { main.removeCallbacks(leftPad); arm() }
                // разблокировали: если пульт не вернулся на экран — значит, ушли в другое приложение
                Intent.ACTION_USER_PRESENT -> { disarm(); main.removeCallbacks(leftPad); main.postDelayed(leftPad, 2500) }
            }
        }
    }

    private val volume = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!armed || isInitialStickyBroadcast || i.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
            if (SystemClock.uptimeMillis() - armedAt < 400) return   // громкость только что поставили на середину
            val v = i.getIntExtra(EXTRA_VALUE, -1)
            if (v < 0 || v == midVol) return   // наше же возвращение на середину
            val dir = volKeys.press(SystemClock.uptimeMillis(), if (v < midVol) -1 else 1)
            main.post { if (armed) setMusic(midVol) }
            if (dir >= 0) step(dir)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        ctl = PadController(this, prefs, TbSink()) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ok = foreground()
        started = true
        when {
            // «Отключить» в уведомлении — отключаем, даже если стать службой на переднем плане не вышло
            intent?.action == ACTION_STOP -> quit(disconnect = true)
            !ok -> quit(disconnect = false)
            !wanted -> quit(disconnect = false)
            else -> {
                quitting = false
                listen()
                // пока служба запускалась, связь могла уже кончиться
                if (Pad.state == Pad.St.IDLE || Pad.state == Pad.St.FAILED) quit(disconnect = false)
            }
        }
        return START_NOT_STICKY
    }

    /** Приложение смахнули из «недавних» — связь отпускаем. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        quit(disconnect = true)
        super.onTaskRemoved(rootIntent)
    }

    private fun listen() {
        if (listening) return
        listening = true
        try {
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(screen, f)
        } catch (_: Exception) {}
        Pad.listen(padListener)
    }

    // ---------------------------------------------------------------- экран погас

    /** Взвести: держать связь и ловить кнопки громкости. */
    fun arm() {
        // громкость листает ленту при погашенном экране — это «Лента», Pro (08.12)
        if (armed || quitting || !prefs.screenOffFeed || !ua.touchbridge.ui.ProGate.allowed(ua.touchbridge.ui.FreePro.F.PAD_FEED)) return
        if (Pad.state != Pad.St.CONNECTED && Pad.state != Pad.St.CONNECTING) return
        armed = true
        armedAt = SystemClock.uptimeMillis()
        stepsOff = 0
        keys.swap = prefs.volSwap
        volKeys.swap = prefs.volSwap
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchBridge:remote").apply {
                setReferenceCounted(false)
                acquire(IDLE_MS + 60_000L)
            }
        } catch (_: Exception) {}
        // путь 1: медиасеанс с удалённой громкостью
        try {
            val s = MediaSession(this, "TouchBridge")
            @Suppress("DEPRECATION")
            s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            // «играет» — иначе система не считает сеанс активным и не отдаёт ему кнопки громкости
            s.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build())
            s.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) {
                    main.post {
                        // идёт звонок — это громкость разговора, а не лента
                        val am = getSystemService(AUDIO_SERVICE) as AudioManager
                        if (am.mode != AudioManager.MODE_NORMAL) {
                            if (direction != 0) try { am.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI) } catch (_: Exception) {}
                            return@post
                        }
                        val d = keys.press(SystemClock.uptimeMillis(), direction)
                        if (offLog++ < 30) Events.log("pad", "off vol", "dir" to direction, "step" to d)
                        if (d >= 0) step(d)
                    }
                }
            })
            // «дальше» / «назад» гарнитуры при погашенном экране — тоже шаг
            s.setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(i: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val k = i.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                    if (k.action != android.view.KeyEvent.ACTION_DOWN || k.repeatCount != 0) return k.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_NEXT ||
                        k.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    if (offLog++ < 30) Events.log("pad", "off key", "code" to k.keyCode)
                    when (k.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> main.post { step(GestureEngine.A_UP) }
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> main.post { step(GestureEngine.A_DOWN) }
                        else -> return false
                    }
                    return true
                }
            }, main)
            s.isActive = true
            session = s
        } catch (_: Exception) {}
        // путь 2: неслышная «музыка» и громкость посередине. Если на пульте уже играет что-то своё (подкаст),
        // его громкость не трогаем — тогда работает только путь 1.
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            if (am.isMusicActive) throw IllegalStateException("music")
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            savedVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            // запомнить и на диске: если процесс убьют, App вернёт громкость при следующем запуске
            prefs.savedMusicVol = savedVol
            midVol = (max / 3).coerceAtLeast(1)
            setMusic(midVol)
            val f = IntentFilter(VOLUME_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(volume, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(volume, f)
            startSilence()
        } catch (_: Exception) {}
        main.removeCallbacks(idle)
        main.postDelayed(idle, IDLE_MS)
        notifyState()
    }

    /** Экран снова включили: обычная громкость, процессор не держим. Возвращает, сколько шагов было сделано. */
    fun disarm(): Int {
        if (!armed) return 0
        armed = false
        main.removeCallbacks(idle)
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        silence = null
        try { unregisterReceiver(volume) } catch (_: Exception) {}
        if (savedVol >= 0) setMusic(savedVol)
        savedVol = -1
        prefs.savedMusicVol = -1
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        wake = null
        notifyState()
        return stepsOff
    }

    private fun step(dir: Int) {
        if (!armed) return
        // связь сейчас переподключается — нажатие не дошло: двойной короткий «не вышло»
        if (!Pad.isConnected) {
            if (prefs.haptics) { ctl?.vibrate(15); main.postDelayed({ ctl?.vibrate(15) }, 120) }
            return
        }
        stepsOff++
        main.removeCallbacks(idle)
        main.postDelayed(idle, IDLE_MS)
        try { wake?.acquire(IDLE_MS + 60_000L) } catch (_: Exception) {}
        ctl?.step(dir)
        // экран не видно — короткая вибрация подтверждает, что шаг ушёл
        if (prefs.haptics) ctl?.vibrate(22)
    }

    private fun setMusic(v: Int) {
        try { (getSystemService(AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } catch (_: Exception) {}
    }

    /** Тишина в потоке музыки: так система считает, что музыка играет, и меняет её громкость кнопками. */
    private fun startSilence() {
        lateinit var th0: Thread
        val th = Thread {
            var t: AudioTrack? = null
            try {
                val rate = 44100
                val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
                @Suppress("DEPRECATION")
                t = AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2, AudioTrack.MODE_STREAM)
                val zeros = ShortArray(min / 2)
                t.play()
                while (silence === Thread.currentThread()) {
                    if (t.write(zeros, 0, zeros.size) < 0) break
                }
            } catch (_: Exception) {
            } finally {
                try { t?.stop() } catch (_: Exception) {}
                try { t?.release() } catch (_: Exception) {}
            }
            // дорожку сломала смена вывода звука (наушники) или перезапуск звука — через секунду заново
            if (silence === Thread.currentThread()) main.postDelayed({ if (armed && silence === th0) startSilence() }, 1000)
        }
        th.name = "tb-silence"
        th0 = th
        silence = th
        th.start()
    }

    // ---------------------------------------------------------------- уведомление и остановка

    private fun build(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Пульт подключён", "Пульт підключено", "Remote connected"), NotificationManager.IMPORTANCE_LOW))
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(this, 3, Intent(this, ua.touchbridge.ui.PadActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 4, Intent(this, PadLinkService::class.java).setAction(ACTION_STOP), flags)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        val next = if (prefs.volSwap) tr("вверх", "вгору", "up") else tr("вниз", "вниз", "down")
        val title = if (armed) tr("Экран пульта погашен: громкость листает ленту", "Екран пульта згашено: гучність гортає стрічку", "Remote screen off: the volume keys flip the feed")
        else trf("Пульт подключён · {0}", "Пульт підключено · {0}", "Remote connected · {0}", Pad.screenName)
        val text = if (armed) trf("Кнопка {0} — следующее видео", "Кнопка {0} — наступне відео", "Volume {0} — next video", next)
        else if (prefs.screenOffFeed && ua.touchbridge.ui.ProGate.allowed(ua.touchbridge.ui.FreePro.F.PAD_FEED)) tr("Погасите экран — кнопки громкости будут листать ленту", "Згасіть екран — кнопки гучності гортатимуть стрічку", "Turn the screen off — the volume keys will flip the feed")
        else ""
        return b.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(@Suppress("DEPRECATION") Notification.Action.Builder(0, tr("Отключить", "Відключити", "Disconnect"), stop).build())
            .build()
    }

    private fun foreground(): Boolean = try {
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(NOTIF_ID, n)
        true
    } catch (_: Exception) { false }

    private fun notifyState() {
        if (!started || quitting) return
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, build()) } catch (_: Exception) {}
    }

    private fun quit(disconnect: Boolean) {
        if (quitting) return
        quitting = true
        disarm()
        main.removeCallbacks(leftPad)
        if (listening) {
            listening = false
            Pad.unlisten(padListener)
            try { unregisterReceiver(screen) } catch (_: Exception) {}
        }
        if (disconnect && Pad.state != Pad.St.IDLE) Pad.disconnect()
        try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (!quitting) { quitting = true; disarm(); if (listening) { Pad.unlisten(padListener); try { unregisterReceiver(screen) } catch (_: Exception) {} } }
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "pad_link"
        private const val NOTIF_ID = 9
        private const val ACTION_STOP = "ua.touchbridge.PAD_LINK_STOP"
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        /** Без нажатий столько — пульт отпускает связь (процессор не держим зря). */
        private const val IDLE_MS = 20 * 60_000L

        @Volatile private var wanted = false
        /** Окно пульта сейчас на экране (между onResume и onPause). */
        @Volatile var padVisible = false
        private var instance: PadLinkService? = null

        /** Служба готова держать связь при погашенном экране. */
        val ready: Boolean get() = instance?.let { it.started && !it.quitting } == true

        /** Пульт подключён и на экране: запустить службу заранее, пока это точно разрешено. */
        fun ensure(ctx: Context) {
            wanted = true
            if (ready) return
            try {
                val i = Intent(ctx, PadLinkService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {}
        }

        /** Вернуть громкость музыки, если прошлый процесс убили «взведённым». */
        fun restoreMusic(ctx: Context) {
            val p = Prefs(ctx)
            val v = p.savedMusicVol
            if (v < 0 || instance?.armed == true) return
            try { (ctx.getSystemService(AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } catch (_: Exception) {}
            p.savedMusicVol = -1
        }

        /** Пульт снова на экране: громкость обычная. Возвращает, сколько шагов сделали кнопками, пока экран был погашен. */
        fun shown(): Int {
            padVisible = true
            return instance?.takeIf { it.started }?.disarm() ?: 0
        }

        /** Экран пульта погас (PadActivity.onStop при погашенном экране): взвести, если служба ещё не взвелась сама. */
        fun screenOff() { instance?.takeIf { it.started }?.arm() }

        /**
         * Связь больше не нужна. stopService не зовём — если служба ещё не успела стать «на переднем плане»,
         * Android счёл бы это ошибкой; она остановится сама в onStartCommand.
         */
        fun stop() {
            wanted = false
            instance?.let { if (it.started) it.quit(disconnect = false) }
        }
    }
}
