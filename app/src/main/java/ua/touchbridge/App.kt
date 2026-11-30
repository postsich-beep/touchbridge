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

    override fun onCreate() {
        super.onCreate()
        L.apply(Prefs(this).uiLang)
        Pad.init(this)
        // процесс убили, пока экран пульта был погашен и громкость музыки стояла «посередине» — вернуть свою
        PadLinkService.restoreMusic(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++; main.removeCallbacks(leave) }
            override fun onActivityStopped(a: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) { main.removeCallbacks(leave); main.postDelayed(leave, LEAVE_MS) }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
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
        val prefs = Prefs(this)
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
    }
}
