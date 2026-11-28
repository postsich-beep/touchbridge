package ua.touchbridge

import android.app.Application
import ua.touchbridge.core.L
import ua.touchbridge.core.Prefs
import ua.touchbridge.pad.Pad

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        L.apply(Prefs(this).uiLang)
        Pad.init(this)
    }
}
