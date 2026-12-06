package ua.touchbridge.pad

import ua.touchbridge.pad.TrackEngine.Companion.DIR_DOWN
import ua.touchbridge.pad.TrackEngine.Companion.DIR_LEFT
import ua.touchbridge.pad.TrackEngine.Companion.DIR_RIGHT
import ua.touchbridge.pad.TrackEngine.Companion.DIR_UP

/**
 * Режим «Компьютер»: профили ОС, действия жестов и сочетания клавиш, которыми они делаются (1.2).
 * Телефон для компьютера — обычные Bluetooth-мышь и клавиатура, поэтому «обзор окон» и «рабочий стол
 * вправо» — это те же сочетания, что нажал бы человек: на Mac Ctrl+↑, в Windows Win+Tab и т. д.
 * Без Android — проверяется тестами.
 */
object Computer {
    const val MAC = "mac"
    const val WIN = "win"
    const val LINUX = "linux"
    const val TV = "tv"
    val OSES = listOf(MAC, WIN, LINUX, TV)

    /** Действие жеста. Имена хранятся в настройках — не переименовывать. */
    enum class A {
        NONE, OVERVIEW, APP_WINDOWS, DESK_PREV, DESK_NEXT, SHOW_DESKTOP, APP_SWITCH, BACK, FORWARD, SEARCH,
        MIDDLE_CLICK, PLAY_PAUSE, NEXT_TRACK, PREV_TRACK, VOL_UP, VOL_DOWN, MUTE, HOME,
    }

    /** Сочетание: модификаторы + клавиша (коды USB HID), или клавиша мультимедиа, или кнопка мыши. */
    data class Chord(val mod: Int = 0, val key: Int = 0, val consumer: Int = 0, val mouse: Int = 0)

    // модификаторы (левые)
    const val CTRL = 0x01
    const val SHIFT = 0x02
    const val ALT = 0x04
    const val GUI = 0x08 // ⌘ на Mac, Win в Windows, Super в Linux

    // клавиши
    const val K_A = 0x04
    const val K_C = 0x06
    const val K_D = 0x07
    const val K_F = 0x09
    const val K_L = 0x0F
    const val K_Q = 0x14
    const val K_R = 0x15
    const val K_S = 0x16
    const val K_T = 0x17
    const val K_V = 0x19
    const val K_W = 0x1A
    const val K_X = 0x1B
    const val K_Y = 0x1C
    const val K_Z = 0x1D
    const val K_5 = 0x22
    const val K_ENTER = 0x28
    const val K_ESC = 0x29
    const val K_BACKSPACE = 0x2A
    const val K_TAB = 0x2B
    const val K_SPACE = 0x2C
    const val K_MINUS = 0x2D
    const val K_EQUAL = 0x2E
    const val K_LBRACKET = 0x2F
    const val K_RBRACKET = 0x30
    const val K_F5 = 0x3E
    const val K_F11 = 0x44
    const val K_PRINT = 0x46
    const val K_DELETE = 0x4C
    const val K_RIGHT = 0x4F
    const val K_LEFT = 0x50
    const val K_DOWN = 0x51
    const val K_UP = 0x52

    /** Какую ОС угадать по имени устройства Bluetooth (MacBook, iMac, BRAVIA…). null — не понять. */
    fun guess(name: String?): String? {
        val n = name?.lowercase() ?: return null
        return when {
            Regex("\\b(macbook|imac|mac ?mini|mac ?studio|mac ?pro)\\b|\\bmac\\b").containsMatchIn(n) -> MAC
            Regex("\\b(tv|bravia|shield|chromecast|fire ?tv|google tv|android tv|smart tv|mi box|onn)\\b").containsMatchIn(n) -> TV
            Regex("\\b(ubuntu|linux|fedora|debian|arch|mint|pop!?_?os|manjaro|steam ?deck|raspberry)\\b").containsMatchIn(n) -> LINUX
            Regex("\\b(windows|desktop-|laptop-|surface|thinkpad|pc)\\b|^desktop|^laptop").containsMatchIn(n) -> WIN
            else -> null
        }
    }

    /** ОС, которую используем: выбранная, иначе угаданная по имени, иначе Windows (самая частая). */
    /**
     * Класс устройства Bluetooth — настольный компьютер, ноутбук или сервер (Windows, Mac, Linux). Экраном
     * TouchBridge такое устройство быть не может: для него роль «Тачпад для компьютера». Планшеты Android тоже
     * бывают «компьютерами» по старшему классу, но другого вида (карманный, планшет) — их не трогаем.
     */
    fun isPcClass(deviceClass: Int): Boolean = deviceClass == 0x0104 || deviceClass == 0x0108 || deviceClass == 0x010C

    fun effective(setting: String, hostName: String?): String =
        if (setting in OSES) setting else guess(hostName) ?: WIN

    fun chord(os: String, a: A): Chord? = when (a) {
        A.NONE -> null
        A.MIDDLE_CLICK -> Chord(mouse = 4)
        A.PLAY_PAUSE -> Chord(consumer = 0xCD)
        A.NEXT_TRACK -> Chord(consumer = 0xB5)
        A.PREV_TRACK -> Chord(consumer = 0xB6)
        A.VOL_UP -> Chord(consumer = 0xE9)
        A.VOL_DOWN -> Chord(consumer = 0xEA)
        A.MUTE -> Chord(consumer = 0xE2)
        A.HOME -> Chord(consumer = 0x223)
        else -> when (os) {
            MAC -> when (a) {
                A.OVERVIEW -> Chord(CTRL, K_UP)
                A.APP_WINDOWS -> Chord(CTRL, K_DOWN)
                A.DESK_PREV -> Chord(CTRL, K_LEFT)
                A.DESK_NEXT -> Chord(CTRL, K_RIGHT)
                A.SHOW_DESKTOP -> Chord(0, K_F11)
                A.APP_SWITCH -> Chord(GUI, K_TAB)
                A.BACK -> Chord(GUI, K_LBRACKET)
                A.FORWARD -> Chord(GUI, K_RBRACKET)
                A.SEARCH -> Chord(GUI, K_SPACE)
                else -> null
            }
            WIN -> when (a) {
                A.OVERVIEW, A.APP_WINDOWS -> Chord(GUI, K_TAB)
                A.DESK_PREV -> Chord(CTRL or GUI, K_LEFT)
                A.DESK_NEXT -> Chord(CTRL or GUI, K_RIGHT)
                A.SHOW_DESKTOP -> Chord(GUI, K_D)
                A.APP_SWITCH -> Chord(ALT, K_TAB)
                A.BACK -> Chord(ALT, K_LEFT)
                A.FORWARD -> Chord(ALT, K_RIGHT)
                A.SEARCH -> Chord(GUI, K_S)
                else -> null
            }
            LINUX -> when (a) {
                // одиночный Super — «Обзор» в GNOME и меню в KDE
                A.OVERVIEW, A.SEARCH -> Chord(GUI, 0)
                A.APP_WINDOWS -> Chord(GUI, K_A)
                A.DESK_PREV -> Chord(CTRL or ALT, K_LEFT)
                A.DESK_NEXT -> Chord(CTRL or ALT, K_RIGHT)
                A.SHOW_DESKTOP -> Chord(GUI, K_D)
                A.APP_SWITCH -> Chord(ALT, K_TAB)
                A.BACK -> Chord(ALT, K_LEFT)
                A.FORWARD -> Chord(ALT, K_RIGHT)
                else -> null
            }
            else -> when (a) { // ТВ: системные клавиши Android TV / Google TV
                A.BACK -> Chord(consumer = 0x224)
                A.FORWARD -> Chord(consumer = 0x225)
                A.SEARCH -> Chord(consumer = 0x221)
                A.OVERVIEW, A.APP_SWITCH -> Chord(consumer = 0x223)
                else -> null
            }
        }
    }

    /** Действия, которые есть смысл предлагать для этой ОС (в списке выбора). */
    fun choices(os: String): List<A> = A.values().filter { it == A.NONE || chord(os, it) != null }
        .filter { os == TV || it != A.HOME }

    /** Жесты по умолчанию — как на самой этой ОС. Ключ: "3u", "3d", "3l", "3r", "4u"… */
    fun defaults(os: String): Map<String, A> = when (os) {
        MAC -> mapOf(
            "3u" to A.OVERVIEW, "3d" to A.APP_WINDOWS, "3l" to A.DESK_NEXT, "3r" to A.DESK_PREV,
            "4u" to A.SHOW_DESKTOP, "4d" to A.SEARCH, "4l" to A.FORWARD, "4r" to A.BACK,
        )
        WIN -> mapOf(
            "3u" to A.OVERVIEW, "3d" to A.SHOW_DESKTOP, "3l" to A.APP_SWITCH, "3r" to A.APP_SWITCH,
            "4u" to A.OVERVIEW, "4d" to A.SHOW_DESKTOP, "4l" to A.DESK_NEXT, "4r" to A.DESK_PREV,
        )
        LINUX -> mapOf(
            "3u" to A.OVERVIEW, "3d" to A.APP_WINDOWS, "3l" to A.DESK_NEXT, "3r" to A.DESK_PREV,
            "4u" to A.SHOW_DESKTOP, "4d" to A.SEARCH, "4l" to A.FORWARD, "4r" to A.BACK,
        )
        else -> mapOf(
            "3u" to A.HOME, "3d" to A.PLAY_PAUSE, "3l" to A.BACK, "3r" to A.FORWARD,
            "4u" to A.VOL_UP, "4d" to A.VOL_DOWN, "4l" to A.PREV_TRACK, "4r" to A.NEXT_TRACK,
        )
    }

    fun key(fingers: Int, dir: Int): String = "$fingers" + when (dir) {
        DIR_UP -> "u"; DIR_DOWN -> "d"; DIR_LEFT -> "l"; else -> "r"
    }

    /** Свои назначения поверх стандартных: "3u=OVERVIEW;4l=BACK". Неизвестное — пропускаем. */
    fun parse(s: String?): Map<String, A> {
        if (s.isNullOrEmpty()) return emptyMap()
        val m = HashMap<String, A>()
        for (part in s.split(';')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            val a = try { A.valueOf(part.substring(i + 1)) } catch (_: Exception) { continue }
            m[part.substring(0, i)] = a
        }
        return m
    }

    fun format(m: Map<String, A>): String = m.entries.sortedBy { it.key }.joinToString(";") { it.key + "=" + it.value.name }

    /**
     * Что делать на мазок: свои назначения, иначе стандартные. С перетаскиванием тремя пальцами мазки
     * тремя невозможны, и четыре пальца берут их действия (как в macOS).
     */
    fun action(os: String, custom: Map<String, A>, fingers: Int, dir: Int, threeDrag: Boolean): A {
        val f = if (threeDrag && fingers == 4) 3 else fingers
        val k = key(f, dir)
        return custom[k] ?: defaults(os)[k] ?: A.NONE
    }

    /** Масштаб: на Mac ⌘+ / ⌘−, в Windows и Linux — Ctrl с колесом (работает и в браузере, и в офисе). */
    fun zoomChord(os: String, step: Int): Chord? = when (os) {
        MAC -> Chord(GUI, if (step > 0) K_EQUAL else K_MINUS)
        WIN, LINUX -> Chord(CTRL) // с колесом мыши, см. HidTrack
        else -> null
    }

    /** Быстрые клавиши панели «⋯». */
    enum class Key { ESC, ENTER, TAB, BACKSPACE, DELETE, UP, DOWN, LEFT, RIGHT, COPY, PASTE, CUT, UNDO, REDO, SELECT_ALL, FIND, NEW_TAB, CLOSE_TAB, REOPEN_TAB, REFRESH, SCREENSHOT, LOCK, APP_SWITCH }

    fun keyChord(os: String, k: Key): Chord? {
        val cmd = if (os == MAC) GUI else CTRL
        return when (k) {
            Key.ESC -> Chord(0, K_ESC)
            Key.ENTER -> Chord(0, K_ENTER)
            Key.TAB -> Chord(0, K_TAB)
            Key.BACKSPACE -> Chord(0, K_BACKSPACE)
            Key.DELETE -> Chord(0, K_DELETE)
            Key.UP -> Chord(0, K_UP)
            Key.DOWN -> Chord(0, K_DOWN)
            Key.LEFT -> Chord(0, K_LEFT)
            Key.RIGHT -> Chord(0, K_RIGHT)
            else -> if (os == TV) null else when (k) {
                Key.COPY -> Chord(cmd, K_C)
                Key.PASTE -> Chord(cmd, K_V)
                Key.CUT -> Chord(cmd, K_X)
                Key.UNDO -> Chord(cmd, K_Z)
                Key.REDO -> if (os == WIN) Chord(CTRL, K_Y) else Chord(cmd or SHIFT, K_Z)
                Key.SELECT_ALL -> Chord(cmd, K_A)
                Key.FIND -> Chord(cmd, K_F)
                Key.NEW_TAB -> Chord(cmd, K_T)
                Key.CLOSE_TAB -> Chord(cmd, K_W)
                Key.REOPEN_TAB -> Chord(cmd or SHIFT, K_T)
                Key.REFRESH -> if (os == MAC) Chord(GUI, K_R) else Chord(0, K_F5)
                Key.SCREENSHOT -> when (os) { MAC -> Chord(GUI or SHIFT, K_5); WIN -> Chord(GUI or SHIFT, K_S); else -> Chord(0, K_PRINT) }
                Key.LOCK -> when (os) { MAC -> Chord(CTRL or GUI, K_Q); else -> Chord(GUI, K_L) }
                Key.APP_SWITCH -> if (os == MAC) Chord(GUI, K_TAB) else Chord(ALT, K_TAB)
                else -> null
            }
        }
    }

    /** Какие клавиши показывать в панели «⋯» для этой ОС (на ТВ — только стрелки, OK и Esc). */
    fun keys(os: String): List<Key> = Key.values().filter { keyChord(os, it) != null }
}
