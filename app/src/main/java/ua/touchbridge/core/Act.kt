package ua.touchbridge.core

/** Где выполняется действие: на управляемом экране или на самой тач-панели. */
enum class Where { SCREEN, PAD, NONE }

/**
 * Все действия: плитки верхней панели, назначения жестов и голосовые команды используют один список.
 * id — стабильная строка: хранится в настройках и передаётся по протоколу, поэтому не переименовывать.
 * minSdk — минимальный Android на стороне экрана (для экранных действий).
 */
enum class Act(val id: String, val icon: String, val where: Where, val toggle: Boolean = false, val minSdk: Int = 0) {
    VOICE("voice", "mic", Where.PAD),
    MODE1("mode1", "one", Where.PAD, toggle = true),
    MODE2("mode2", "two", Where.PAD, toggle = true),
    TIKTOK("tiktok", "feed", Where.PAD, toggle = true),
    SPEED("speed", "speed", Where.SCREEN, toggle = true, minSdk = 26),
    BACK("back", "back", Where.SCREEN),
    FORWARD("forward", "forward", Where.SCREEN, minSdk = 24),
    HOME("home", "home", Where.SCREEN),
    RECENTS("recents", "recents", Where.SCREEN),
    SCREEN("screen", "power", Where.SCREEN, toggle = true),
    MUTE("mute", "sound", Where.SCREEN, toggle = true),
    VOL_DOWN("vol_down", "vol_down", Where.SCREEN),
    VOL_UP("vol_up", "vol_up", Where.SCREEN),
    KEYBOARD("keyboard", "keyboard", Where.PAD),
    APPS("apps", "apps", Where.PAD),
    NOTIFICATIONS("notifications", "bell", Where.SCREEN),
    QUICK("quick", "quick", Where.SCREEN),
    PLAY("play", "play", Where.SCREEN),
    NEXT_TRACK("next_track", "next", Where.SCREEN),
    PREV_TRACK("prev_track", "prev", Where.SCREEN),
    SWIPE_UP("swipe_up", "swipe_up", Where.SCREEN, minSdk = 24),
    SWIPE_DOWN("swipe_down", "swipe_down", Where.SCREEN, minSdk = 24),
    TAP_CENTER("tap_center", "tap", Where.SCREEN, minSdk = 24),
    LIKE("like", "heart", Where.SCREEN, minSdk = 24),
    CLICK("click", "tap", Where.SCREEN, minSdk = 24),
    LONG_PRESS("long_press", "hold", Where.SCREEN, minSdk = 24),
    CURSOR_CENTER("cursor_center", "crosshair", Where.SCREEN),
    SCREENSHOT("screenshot", "screenshot", Where.SCREEN, minSdk = 28),
    ASSISTANT("assistant", "sparkle", Where.SCREEN),
    POWER_MENU("power_menu", "power_menu", Where.SCREEN),
    SWIPE_LEFT("swipe_left", "swipe_left", Where.SCREEN, minSdk = 24),
    SWIPE_RIGHT("swipe_right", "swipe_right", Where.SCREEN, minSdk = 24),
    PREVIEW("preview", "preview", Where.PAD, toggle = true, minSdk = 30),
    NIGHT("night", "moon", Where.PAD, toggle = true),
    ROTATE("rotate", "rotate", Where.PAD, toggle = true),
    DIM("dim", "sun", Where.SCREEN, toggle = true),
    NONE("none", "none", Where.NONE);

    val title: String
        get() = when (this) {
            VOICE -> tr("Голос", "Голос", "Voice")
            MODE1 -> tr("Экран", "Екран", "Screen")
            MODE2 -> tr("Мышь", "Миша", "Mouse")
            TIKTOK -> tr("Лента", "Стрічка", "Feed")
            SPEED -> "×2"
            BACK -> tr("Назад", "Назад", "Back")
            FORWARD -> tr("Вперёд", "Вперед", "Forward")
            HOME -> tr("Домой", "Додому", "Home")
            RECENTS -> tr("Недавние", "Недавні", "Recents")
            SCREEN -> tr("Погасить", "Згасити", "Screen off")
            MUTE -> tr("Звук", "Звук", "Sound")
            VOL_DOWN -> tr("Тише", "Тихіше", "Vol −")
            VOL_UP -> tr("Громче", "Гучніше", "Vol +")
            KEYBOARD -> tr("Текст", "Текст", "Keyboard")
            APPS -> tr("Прилож.", "Застос.", "Apps")
            NOTIFICATIONS -> tr("Шторка", "Шторка", "Notifs")
            QUICK -> tr("Быстр. настр.", "Швидкі налашт.", "Quick set.")
            PLAY -> tr("Пауза", "Пауза", "Play/Pause")
            NEXT_TRACK -> tr("След. трек", "Наст. трек", "Next track")
            PREV_TRACK -> tr("Пред. трек", "Попер. трек", "Prev track")
            SWIPE_UP -> tr("Следующее", "Наступне", "Next item")
            SWIPE_DOWN -> tr("Предыдущее", "Попереднє", "Prev item")
            TAP_CENTER -> tr("Тап в центр", "Тап у центр", "Tap center")
            LIKE -> tr("Лайк", "Лайк", "Like")
            CLICK -> tr("Нажатие", "Натискання", "Click")
            LONG_PRESS -> tr("Долгое нажатие", "Довге натискання", "Long press")
            CURSOR_CENTER -> tr("Курсор в центр", "Курсор у центр", "Center cursor")
            SCREENSHOT -> tr("Скриншот", "Знімок", "Screenshot")
            ASSISTANT -> tr("Ассистент", "Асистент", "Assistant")
            POWER_MENU -> tr("Меню питания", "Меню живлення", "Power menu")
            SWIPE_LEFT -> tr("Свайп влево", "Свайп ліворуч", "Swipe left")
            SWIPE_RIGHT -> tr("Свайп вправо", "Свайп праворуч", "Swipe right")
            PREVIEW -> tr("Мини-экран", "Міні-екран", "Mini screen")
            NIGHT -> tr("Ночь", "Ніч", "Night")
            ROTATE -> tr("Поворот", "Поворот", "Rotate")
            DIM -> tr("Тусклый экран", "Тьмяний екран", "Dim screen")
            NONE -> tr("Нет действия", "Без дії", "No action")
        }

    /** Пояснение в редакторе плиток и в выборе действия для жеста. */
    val hint: String
        get() = when (this) {
            VOICE -> tr("Скажите — текст появится в поле на экране", "Скажіть — текст з'явиться в полі на екрані", "Speak — text goes into the field on the screen")
            MODE1 -> tr("Режим ① «Экран»: панель — сам экран. Где коснулись — там касание, держите — держится",
                "Режим ① «Екран»: панель — сам екран. Де торкнулися — там дотик, тримаєте — тримається",
                "Mode ① Screen: the pad is the screen. A touch lands where you touch; hold and it stays down")
            MODE2 -> tr("Режим ②: трекпад с курсором, два пальца листают в любую сторону",
                "Режим ②: трекпад із курсором, два пальці гортають у будь-який бік",
                "Mode ②: trackpad with a cursor, two fingers scroll any way")
            TIKTOK -> tr("Режим ③ «Лента» и открыть приложение ленты (выбирается в настройках): любой свайп вверх — следующее видео",
                "Режим ③ «Стрічка» і відкрити застосунок стрічки (обирається в налаштуваннях): будь-який свайп угору — наступне відео",
                "Mode ③ Feed and open the feed app (set in Settings): any swipe up — next video")
            SPEED -> tr("Держит палец у края экрана — ленты коротких видео идут на скорости ×2. После каждого свайпа палец возвращается сам (Android 8+ на экране)",
                "Тримає палець біля краю екрана — стрічки коротких відео йдуть на швидкості ×2. Після кожного свайпа палець повертається сам (Android 8+ на екрані)",
                "Keeps a finger on the screen edge — short-video feeds play at 2×. The finger returns by itself after every swipe (Android 8+ on the screen)")
            ROTATE -> tr("Повернуть пульт: вертикально ↔ горизонтально. Сам от наклона он не поворачивается (то же — кнопка ⟳ у режимов)",
                "Повернути пульт: вертикально ↔ горизонтально. Сам від нахилу він не повертається (те саме — кнопка ⟳ біля режимів)",
                "Rotate the remote upright ↔ sideways. It no longer turns by itself when tilted (same as the ⟳ button by the modes)")
            DIM -> tr("Экран телефона — максимально тусклым (картинку почти не видно, жесты работают); ещё раз — яркость как была",
                "Екран телефона — максимально тьмяним (картинку майже не видно, жести працюють); ще раз — яскравість як була",
                "Make the phone's screen as dim as possible (gestures still work); again — brightness as before")
            SWIPE_LEFT -> tr("Перелистнуть страницу влево", "Перегорнути сторінку ліворуч", "Flip the page to the left")
            SWIPE_RIGHT -> tr("Перелистнуть страницу вправо", "Перегорнути сторінку праворуч", "Flip the page to the right")
            FORWARD -> tr("Свайп влево по экрану: следующее фото, вкладка", "Свайп ліворуч: наступне фото, вкладка", "Swipe left: next photo or tab")
            SCREEN -> tr("Выключить или включить экран", "Вимкнути або ввімкнути екран", "Turn the screen off or on")
            MUTE -> tr("Выключить или вернуть звук", "Вимкнути або повернути звук", "Mute or unmute")
            KEYBOARD -> tr("Набор с клавиатуры этого телефона", "Набір з клавіатури цього телефона", "Type with this phone's keyboard")
            APPS -> tr("Запуск приложений на экране", "Запуск застосунків на екрані", "Launch apps on the screen")
            SWIPE_UP -> tr("Свайп вверх: следующее видео", "Свайп угору: наступне відео", "Swipe up: next video")
            SWIPE_DOWN -> tr("Свайп вниз: предыдущее видео", "Свайп униз: попереднє відео", "Swipe down: previous video")
            LIKE -> tr("Двойной тап по центру экрана", "Подвійний тап по центру", "Double tap the center")
            PREVIEW -> tr("Картинка экрана на тач-панели (Android 11+ на экране)", "Зображення екрана на панелі (Android 11+)", "Screen picture on the pad (Android 11+)")
            NIGHT -> tr("Тёмная панель, минимальная яркость", "Темна панель, мінімальна яскравість", "Dark pad, minimum brightness")
            SCREENSHOT -> tr("Снимок экрана (Android 9+)", "Знімок екрана (Android 9+)", "Screenshot (Android 9+)")
            else -> ""
        }

    companion object {
        fun of(id: String?): Act? = values().firstOrNull { it.id == id }

        /** Что можно поставить на панели плиток. */
        /** Режимы ① ② ③ переключаются постоянным переключателем под панелью, поэтому плитками их нет. */
        /** «Мини-экран» (снимок экрана) — только в сборке с GitHub; в сборке для Play его нет (App задаёт). */
        @Volatile var previewAllowed = true

        val tileChoices: List<Act> get() = values().filter { it != NONE && it != CLICK && it != LONG_PRESS && it != MODE1 && it != MODE2 && (it != PREVIEW || previewAllowed) }

        /** Что можно назначить на жест. */
        val gestureChoices: List<Act> get() = values().filter { it != MODE1 && it != MODE2 && it != PREVIEW && it != NIGHT && it != TIKTOK && it != ROTATE }

        /** Верхняя панель: то, что нужно изредка. */
        val defaultTiles = listOf(VOICE, KEYBOARD, APPS, SCREEN)

        /** Нижняя панель под большим пальцем: режимы, навигация, громкость. */
        val defaultBottomTiles = listOf(TIKTOK, SPEED, BACK, FORWARD, HOME, MUTE, VOL_DOWN, VOL_UP)
    }
}

/** Жесты тач-панели, которым можно назначить действие. Направление — куда двигаются пальцы. */
enum class Gest(val id: String, val default: Act) {
    TWO_TAP("two_tap", Act.LONG_PRESS),
    TWO_RIGHT("two_right", Act.BACK),
    TWO_LEFT("two_left", Act.FORWARD),
    THREE_TAP("three_tap", Act.HOME),
    THREE_UP("three_up", Act.RECENTS),
    THREE_DOWN("three_down", Act.NOTIFICATIONS),
    THREE_LEFT("three_left", Act.NONE),
    THREE_RIGHT("three_right", Act.BACK);

    val title: String
        get() = when (this) {
            TWO_TAP -> tr("Тап двумя пальцами", "Тап двома пальцями", "Two-finger tap")
            TWO_RIGHT -> tr("Мазок двумя пальцами вправо →", "Мазок двома пальцями праворуч →", "Two-finger flick right →")
            TWO_LEFT -> tr("Мазок двумя пальцами влево ←", "Мазок двома пальцями ліворуч ←", "Two-finger flick left ←")
            THREE_TAP -> tr("Тап тремя пальцами", "Тап трьома пальцями", "Three-finger tap")
            THREE_UP -> tr("Три пальца вверх ↑", "Три пальці вгору ↑", "Three fingers up ↑")
            THREE_DOWN -> tr("Три пальца вниз ↓", "Три пальці вниз ↓", "Three fingers down ↓")
            THREE_LEFT -> tr("Три пальца влево ←", "Три пальці ліворуч ←", "Three fingers left ←")
            THREE_RIGHT -> tr("Три пальца вправо →", "Три пальці праворуч →", "Three fingers right →")
        }
}
