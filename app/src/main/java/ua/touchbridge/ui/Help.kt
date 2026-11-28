package ua.touchbridge.ui

import ua.touchbridge.core.tr

/** Тексты справки. */
object Help {
    val howItWorks: String get() = tr(
        "1. Установите TouchBridge на оба устройства (телефон, планшет — любой Android).\n" +
            "2. На том, которым хотите управлять, выберите «Экран» и включите службу управления.\n" +
            "3. На втором выберите «Тач-панель» — она найдёт экран по Bluetooth или Wi‑Fi.\n" +
            "4. Введите 3 цифры, которые покажет экран. Готово: дальше достаточно открыть приложение на обоих.",
        "1. Встановіть TouchBridge на обидва пристрої (телефон, планшет — будь-який Android).\n" +
            "2. На тому, яким хочете керувати, оберіть «Екран» і ввімкніть службу керування.\n" +
            "3. На другому оберіть «Тач-панель» — вона знайде екран через Bluetooth або Wi‑Fi.\n" +
            "4. Введіть 3 цифри, які покаже екран. Готово: далі достатньо відкрити застосунок на обох.",
        "1. Install TouchBridge on both devices (any Android phone or tablet).\n" +
            "2. On the one you want to control, choose “Screen” and enable the control service.\n" +
            "3. On the other, choose “Touchpad” — it finds the screen over Bluetooth or Wi‑Fi.\n" +
            "4. Enter the 3 digits shown on the screen. Next time just open the app on both.",
    )

    val gestures: String get() = tr(
        "② Мышь\n1 палец — курсор · 2× тап — нажать\n3× тап — двойное нажатие (лайк)\nудержание — долгое нажатие\n2× тап и вести — перетащить\n2 пальца ↑↓ ←→ — листать в любую сторону\n3 пальца: тап — домой, → назад, ↑ недавние, ↓ шторка",
        "② Миша\n1 палець — курсор · 2× тап — натиснути\n3× тап — подвійне натискання (лайк)\nутримання — довге натискання\n2× тап і вести — перетягнути\n2 пальці ↑↓ ←→ — гортати в будь-який бік\n3 пальці: тап — додому, → назад, ↑ недавні, ↓ шторка",
        "② Mouse\n1 finger — cursor · double tap — click\ntriple tap — double click (like)\nhold — long press\ndouble tap & drag — drag\n2 fingers ↑↓ ←→ — scroll any way\n3 fingers: tap — home, → back, ↑ recents, ↓ notifications",
    )

    val touchGestures: String get() = tr(
        "① Свайпы — панель как сам экран\nгде коснулись — там и касание на экране\nсвайп — листать · тап — нажать · 2× тап — лайк\nдержите — палец держится (TikTok: у края — ×2)\nдержать и вести — перетащить\n2 пальца — прокрутка · щипок — масштаб",
        "① Свайпи — панель як сам екран\nде торкнулися — там і дотик на екрані\nсвайп — гортати · тап — натиснути · 2× тап — лайк\nтримаєте — палець тримається (TikTok: біля краю — ×2)\nтримати й вести — перетягнути\n2 пальці — прокрутка · щипок — масштаб",
        "① Swipes — the pad is the screen\na touch lands where you touch\nswipe — scroll · tap — click · double tap — like\nhold — the finger stays down (TikTok: at the edge — 2×)\nhold and slide — drag\n2 fingers — scroll · pinch — zoom",
    )

    /** Горизонтальный пульт: короткие подсказки для двух зон. */
    val zoneMouse: String get() = tr(
        "Мышь\n1 палец — курсор\n2× тап — нажать (открыть)\nудержание — долгое нажатие\n2× тап и вести — перетащить\n2 пальца — листать",
        "Миша\n1 палець — курсор\n2× тап — натиснути (відкрити)\nутримання — довге натискання\n2× тап і вести — перетягнути\n2 пальці — гортати",
        "Mouse\n1 finger — cursor\ndouble tap — click (open)\nhold — long press\ndouble tap & slide — drag\n2 fingers — scroll",
    )

    val zoneTouch: String get() = tr(
        "Свайпы — эта зона как сам экран\nгде коснулись — там касание\nсвайп — листать · тап — нажать\nдержите — палец держится на экране\n(TikTok: у края — скорость ×2)",
        "Свайпи — ця зона як сам екран\nде торкнулися — там дотик\nсвайп — гортати · тап — натиснути\nтримаєте — палець тримається на екрані\n(TikTok: біля краю — швидкість ×2)",
        "Swipes — this zone is the screen\na touch lands where you touch\nswipe — scroll · tap — click\nhold — the finger stays on the screen\n(TikTok: at the edge — 2× speed)",
    )

    val feedGestures: String get() = tr(
        "TikTok\nвверх — следующее видео · вниз — предыдущее\nвлево — профиль автора · вправо — назад\nтап — пауза · 2× тап — лайк\nдержать палец — скорость ×2\nплитка «×2» держит сама",
        "TikTok\nвгору — наступне відео · вниз — попереднє\nліворуч — профіль автора · праворуч — назад\nтап — пауза · 2× тап — лайк\nтримати палець — швидкість ×2\nплитка «×2» тримає сама",
        "TikTok\nup — next video · down — previous\nleft — creator profile · right — back\ntap — pause · double tap — like\nhold — 2× speed\nthe “×2” tile holds for you",
    )

    val accessibility: String get() = tr(
        "Служба спецвозможностей нужна, чтобы TouchBridge мог нажимать и листать за вас: двигать курсор, нажимать, прокручивать, вводить текст. " +
            "Данные не уходят в интернет — только на вашу тач-панель.\n\n" +
            "Откройте: Настройки → Спецвозможности (на Xiaomi: Расширенные настройки → Спецвозможности) → Скачанные/Установленные службы → TouchBridge → Включить.\n\n" +
            "Если переключатель серый (Android 13+): Настройки → Приложения → TouchBridge → ⋮ вверху справа → «Разрешить ограниченные настройки», затем включите службу снова.",
        "Служба спеціальних можливостей потрібна, щоб TouchBridge міг натискати й гортати за вас: рухати курсор, натискати, прокручувати, вводити текст. " +
            "Дані не йдуть в інтернет — лише на вашу тач-панель.\n\n" +
            "Відкрийте: Налаштування → Спеціальні можливості (на Xiaomi: Розширені налаштування → Спеціальні можливості) → Завантажені служби → TouchBridge → Увімкнути.\n\n" +
            "Якщо перемикач сірий (Android 13+): Налаштування → Застосунки → TouchBridge → ⋮ угорі праворуч → «Дозволити обмежені налаштування», потім увімкніть службу знову.",
        "The accessibility service lets TouchBridge tap and scroll for you: move the cursor, click, scroll, type. " +
            "Nothing goes to the internet — only to your touchpad.\n\n" +
            "Open Settings → Accessibility → Downloaded/Installed services → TouchBridge → On.\n\n" +
            "If the switch is greyed out (Android 13+): Settings → Apps → TouchBridge → ⋮ top right → “Allow restricted settings”, then enable the service again.",
    )

    val xiaomi: String get() = tr(
        "Xiaomi/Redmi/POCO могут останавливать приложения в фоне. Чтобы экран всегда ждал панель:\n" +
            "• Безопасность → Разрешения → Автозапуск → TouchBridge — включить;\n" +
            "• Настройки → Приложения → TouchBridge → Контроль активности → Нет ограничений;\n" +
            "• В списке недавних приложений потяните карточку TouchBridge вниз и закрепите замком.",
        "Xiaomi/Redmi/POCO можуть зупиняти застосунки у фоні. Щоб екран завжди чекав панель:\n" +
            "• Безпека → Дозволи → Автозапуск → TouchBridge — увімкнути;\n" +
            "• Налаштування → Застосунки → TouchBridge → Контроль активності → Без обмежень;\n" +
            "• У списку недавніх застосунків потягніть картку TouchBridge униз і закріпіть замком.",
        "Xiaomi/Redmi/POCO may stop apps in the background. To keep the screen ready:\n" +
            "• Security → Permissions → Autostart → TouchBridge — on;\n" +
            "• Settings → Apps → TouchBridge → Battery saver → No restrictions;\n" +
            "• In Recents, pull the TouchBridge card down and lock it.",
    )
}
