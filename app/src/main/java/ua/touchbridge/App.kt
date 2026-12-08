package ua.touchbridge

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import ua.touchbridge.core.L
import ua.touchbridge.core.Prefs
import ua.touchbridge.pad.Pad
import ua.touchbridge.pad.PadLinkService

class App : Application() {
    private val main = Handler(Looper.getMainLooper())
    private val leave = Runnable { leaveCheck() }
    /** 1.7: обновление в роли «Компьютер» — после того как экран отпустит связь (удержание [GRACE_MS]). */
    private val installAfterHold = Runnable {
        if (started == 0 && !ua.touchbridge.ui.HidActivity.holding) ua.touchbridge.update.Updater.installIfReady(this)
    }

    override fun onCreate() {
        super.onCreate()
        // шрифт Manrope из assets — до первого экрана (Ui.regular/bold/light читают его лениво)
        ua.touchbridge.ui.Ui.init(this)
        // журнал событий (1.6) — первым делом: в него пишет всё остальное, в том числе сбой
        ua.touchbridge.core.Events.init(this)
        // сбой запоминаем: следующий запуск откроет выбор роли, а не снова упавший экран (иначе приложение
        // «не открывается вообще» — так было с экраном компьютера в 1.2)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { Prefs(this).saveCrashNow(ua.touchbridge.core.CrashText.of(e, BuildConfig.VERSION_NAME)) } catch (_: Throwable) {}
            try { ua.touchbridge.core.Events.now("crash", e.javaClass.name, "thread" to t.name, "text" to ua.touchbridge.core.CrashText.of(e, BuildConfig.VERSION_NAME)) } catch (_: Throwable) {}
            // упали на экране компьютера — телефон не должен остаться в Bluetooth под именем «Too-Touch»
            try { ua.touchbridge.core.BtName.leave(this, Prefs(this)) } catch (_: Throwable) {}
            if (prev != null) prev.uncaughtException(t, e) else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
        // ④ Голос: приложение упало, пока звук медиа был приглушён на время распознавания, — вернуть сразу
        try { ua.touchbridge.pad.VoiceEngine.unmute(getSystemService(AUDIO_SERVICE) as? android.media.AudioManager, Prefs(this)) } catch (_: Exception) {}
        // каталоги языков (кроме ru/uk/en, которые прямо в коде) — из assets/i18n
        L.init { lang -> try { assets.open("i18n/$lang.txt").bufferedReader(Charsets.UTF_8).use { it.readText() } } catch (_: Exception) { null } }
        ua.touchbridge.core.Act.previewAllowed = BuildConfig.STORE != "play"
        val prefs = Prefs(this)
        L.apply(prefs.uiLang)
        ua.touchbridge.core.Events.log("app", "start", "version" to BuildConfig.VERSION_NAME, "store" to BuildConfig.STORE,
            "role" to prefs.role, "lang" to L.lang, "android" to android.os.Build.VERSION.RELEASE,
            "device" to android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL, "bt_on" to ua.touchbridge.core.Bt.isOn(this))
        // обновились с GitHub-версии до 1.2: службу человек уже включал сам — экран согласия не навязываем
        val before12 = prefs.lastRunVersion in 1..LAST_11_CODE
        if (BuildConfig.STORE != "play" && before12 && prefs.a11yConsentVer == 0) ua.touchbridge.ui.Consent.give(prefs)
        // до 1.2 плитка «Лента» по умолчанию открывала TikTok — у тех, кто обновился, так и оставляем
        if (before12 && !prefs.has("feed_app")) prefs.feedApp = "TikTok"
        Pad.init(this)
        ua.touchbridge.store.Pro.init(this)
        // процесс убили, пока экран пульта был погашен и громкость музыки стояла «посередине» — вернуть свою
        PadLinkService.restoreMusic(this)
        // процесс убили, пока телефон назывался в Bluetooth «Too-Touch» (экран компьютера) — вернуть настоящее имя;
        // если сейчас откроется экран компьютера, он снова сменит имя
        if (prefs.btNameBackup.isNotEmpty()) ua.touchbridge.core.BtName.restore(this, prefs)
        // Bluetooth выключили, пока был открыт экран компьютера, — имя тогда не вернуть; вернём, как только включат
        val btOn = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                val st = i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)
                ua.touchbridge.core.Events.log("bt", "adapter", "state" to when (st) {
                    android.bluetooth.BluetoothAdapter.STATE_ON -> "on"
                    android.bluetooth.BluetoothAdapter.STATE_OFF -> "off"
                    android.bluetooth.BluetoothAdapter.STATE_TURNING_ON -> "turning_on"
                    android.bluetooth.BluetoothAdapter.STATE_TURNING_OFF -> "turning_off"
                    else -> st.toString()
                })
                if (st != android.bluetooth.BluetoothAdapter.STATE_ON) return
                val p = Prefs(c)
                if (p.btNameBackup.isNotEmpty()) main.postDelayed({ ua.touchbridge.core.BtName.restore(this@App, p) }, 500)
            }
        }
        val f = android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(btOn, f, android.content.Context.RECEIVER_EXPORTED) else registerReceiver(btOn, f)
        } catch (_: Exception) {}
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++; main.removeCallbacks(leave); main.removeCallbacks(installAfterHold) }
            override fun onActivityStopped(a: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) { main.removeCallbacks(leave); main.postDelayed(leave, LEAVE_MS) }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) { ua.touchbridge.core.Events.log("screen", "open", "name" to a.javaClass.simpleName) }
            override fun onActivityPaused(a: Activity) { ua.touchbridge.core.Events.log("screen", "leave", "name" to a.javaClass.simpleName) }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /**
     * Ни одного окна приложения на экране (1.1.10: считаем все окна, а не только пульт — раньше из настроек
     * можно было уйти «Домой», и связь висела без окна; а смахнутое из «недавних» окно не успевало её
     * отпустить). Экран телефона погасили — связь держит PadLinkService и кнопки громкости листают ленту;
     * ушли в другое приложение — связь отпускаем (вернётся сама) и ставим скачанное обновление.
     * Решаем через 0,6 с: на части телефонов окно останавливается раньше, чем система отметит, что экран погас.
     */
    private fun leaveCheck() {
        if (started > 0) return
        ua.touchbridge.core.Events.log("app", "background", "role" to Prefs(this).role, "pad" to Pad.state.name)
        ua.touchbridge.ui.HidActivity.release()
        val prefs = Prefs(this)
        // роль «Компьютер»: связь уже отпущена выше — можно ставить скачанное обновление
        // 1.7: пока экран компьютера держит связь для быстрого возврата, обновление не ставим (оно перезапустит процесс)
        if (prefs.role == "computer") {
            if (!ua.touchbridge.ui.HidActivity.holding) ua.touchbridge.update.Updater.installIfReady(this)
            else main.postDelayed(installAfterHold, ua.touchbridge.ui.HidActivity.GRACE_MS + 1_000)
            return
        }
        if (prefs.role != "pad" || Pad.state == Pad.St.IDLE) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val linked = Pad.state == Pad.St.CONNECTED || Pad.state == Pad.St.CONNECTING
        if (!pm.isInteractive && linked && prefs.screenOffFeed && PadLinkService.ready) {
            PadLinkService.screenOff()
        } else {
            Pad.disconnect()
            ua.touchbridge.update.Updater.installIfReady(this)
        }
    }

    companion object {
        /** Сколько окон приложения сейчас запущено (видно). */
        @Volatile var started = 0
            private set
        val anyVisible: Boolean get() = started > 0
        private const val LEAVE_MS = 600L
        /** versionCode последней версии 1.1 (1.1.13). */
        private const val LAST_11_CODE = 113
    }
}
