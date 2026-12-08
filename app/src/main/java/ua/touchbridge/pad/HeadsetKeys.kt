package ua.touchbridge.pad

import android.view.KeyEvent

/**
 * Кнопки гарнитуры на пульте (1.9, просьба 08.12): громче/тише — листание ленты в любом режиме, кнопка — пауза.
 * С Android 10 кнопки USB-C гарнитуры приходят от внешнего устройства ввода (isExternal); проводная гарнитура
 * в разъёме 3,5 мм и старые Android — по имени устройства ввода («Headset Jack», «h2w», «USB Audio»…).
 * Кнопки самого телефона («gpio-keys», «qpnp_pon», «mtk-kpd») сюда не попадают.
 */
object HeadsetKeys {
    /** Громче/тише — шаг, «дальше»/«назад» (двойное/тройное нажатие у части гарнитур) — шаг, кнопка — пауза. */
    val CODES = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    private val words = listOf("headset", "jack", "h2w", "usb", "earphone", "headphone", "earbud")

    fun looksLikeHeadset(name: String?): Boolean {
        val n = name?.lowercase() ?: return false
        return words.any { it in n }
    }
}
