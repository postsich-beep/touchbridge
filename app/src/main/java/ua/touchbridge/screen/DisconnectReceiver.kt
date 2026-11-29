package ua.touchbridge.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Кнопка «Отключить» в уведомлении экрана. Приёмник закрыт от других приложений (exported="false"),
 * поэтому отключить панель «снаружи» никто не может.
 */
class DisconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScreenHub.service?.disconnectPad()
    }
}
