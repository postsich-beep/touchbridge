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
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr

/**
 * ③ «Лента» при погашенном экране пульта (1.1.8): связь с экраном не рвётся, кнопки громкости пульта
 * продолжают листать — вниз следующее видео, вверх предыдущее.
 *
 * Как это работает: при погашенном экране Android отдаёт кнопки громкости активному «медиасеансу» с
 * удалённой громкостью (как у трансляции на колонку). Наш сеанс ничего не играет — он только ловит
 * «громче / тише» и превращает их в шаги ленты. Пока служба работает, процессор не засыпает (иначе
 * связь замолчит и экран её закроет), поэтому без нажатий 20 минут она отключается сама.
 *
 * Включается из PadActivity, когда экран гаснет в ③; выключается, как только пульт снова на экране.
 * Экран включили, разблокировали и ушли в другое приложение — связь отпускается, как раньше.
 */
class PadOffService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var wake: PowerManager.WakeLock? = null
    private val keys = KeyStepper()
    private val sink = TbSink()
    private lateinit var prefs: Prefs
    private var ctl: PadController? = null

    private val idle = Runnable { quit(disconnect = true) }
    private val leftPad = Runnable { quit(disconnect = true) }

    private val padListener: (Pad.Ev) -> Unit = { e ->
        if (e == Pad.Ev.STATE && (Pad.state == Pad.St.IDLE || Pad.state == Pad.St.FAILED)) quit(disconnect = false)
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                // разблокировали: если пульт не вернулся на экран — значит, ушли в другое приложение
                Intent.ACTION_USER_PRESENT -> { main.removeCallbacks(leftPad); main.postDelayed(leftPad, 2500) }
                Intent.ACTION_SCREEN_OFF -> main.removeCallbacks(leftPad)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** startForeground уже вызван: только после этого службу можно останавливать (иначе Android роняет приложение). */
    private var started = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        ctl = PadController(this, prefs, sink) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ok = foreground()
        started = true
        when {
            !ok -> quit(disconnect = true)
            intent?.action == ACTION_STOP -> quit(disconnect = true)
            // пока служба запускалась, пульт уже вернулся на экран
            !wanted -> quit(disconnect = false)
            session == null -> begin()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        quitting = false
        running = true
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchBridge:feed").apply {
                setReferenceCounted(false)
                acquire(IDLE_MS + 60_000L)
            }
        } catch (_: Exception) {}
        try {
            val s = MediaSession(this, "TouchBridge")
            @Suppress("DEPRECATION")
            s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            // «играет» — иначе система не считает сеанс активным и не отдаёт ему кнопки громкости
            s.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build())
            s.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) { main.post { onKey(direction) } }
            })
            s.isActive = true
            session = s
        } catch (_: Exception) {}
        try {
            val f = IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(screen, f)
        } catch (_: Exception) {}
        Pad.listen(padListener)
        main.postDelayed(idle, IDLE_MS)
    }

    private fun onKey(direction: Int) {
        val dir = keys.press(SystemClock.uptimeMillis(), direction)
        if (dir < 0 || !Pad.isConnected) return
        main.removeCallbacks(idle)
        main.postDelayed(idle, IDLE_MS)
        try { wake?.acquire(IDLE_MS + 60_000L) } catch (_: Exception) {}
        ctl?.step(dir)
        // экран не видно — короткая вибрация подтверждает, что шаг ушёл
        if (prefs.haptics) ctl?.vibrate(22)
    }

    private fun foreground(): Boolean = try {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Пульт при погашенном экране", "Пульт при згаслому екрані", "Remote with the screen off"), NotificationManager.IMPORTANCE_LOW))
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(this, 3, Intent(this, ua.touchbridge.ui.PadActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 4, Intent(this, PadOffService::class.java).setAction(ACTION_STOP), flags)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(tr("③ Лента: листают кнопки громкости", "③ Стрічка: гортають кнопки гучності", "③ Feed: the volume keys flip"))
            .setContentText(tr("Вниз — следующее видео, вверх — предыдущее · ${Pad.screenName}",
                "Вниз — наступне відео, вгору — попереднє · ${Pad.screenName}",
                "Down — next video, up — previous · ${Pad.screenName}"))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(@Suppress("DEPRECATION") Notification.Action.Builder(0, tr("Отключить", "Відключити", "Disconnect"), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(NOTIF_ID, n)
        true
    } catch (_: Exception) { false }

    private var quitting = false

    private fun quit(disconnect: Boolean) {
        if (quitting) return
        quitting = true
        release()
        if (disconnect && Pad.state != Pad.St.IDLE) Pad.disconnect()
        stopSelf()
    }

    private fun release() {
        running = false
        main.removeCallbacks(idle)
        main.removeCallbacks(leftPad)
        Pad.unlisten(padListener)
        try { unregisterReceiver(screen) } catch (_: Exception) {}
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        wake = null
        try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        if (!quitting) release()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "feed_off"
        private const val NOTIF_ID = 9
        private const val ACTION_STOP = "ua.touchbridge.FEED_OFF_STOP"
        /** Без нажатий столько — служба отпускает связь (процессор не держим зря). */
        private const val IDLE_MS = 20 * 60_000L

        @Volatile var running = false
            private set
        @Volatile private var wanted = false
        private var instance: PadOffService? = null

        /** Запустить (экран пульта гаснет в ③). false — не вышло, связь отпускаем как раньше. */
        fun start(ctx: Context): Boolean = try {
            wanted = true
            val i = Intent(ctx, PadOffService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            true
        } catch (_: Exception) { wanted = false; false }

        /**
         * Пульт снова на экране: служба не нужна, связь продолжается. stopService не зовём — если служба
         * ещё не успела стать «на переднем плане», Android счёл бы это ошибкой; она остановится сама.
         */
        fun stop(@Suppress("UNUSED_PARAMETER") ctx: Context) {
            wanted = false
            instance?.let { if (it.started) it.quit(disconnect = false) }
        }
    }
}
