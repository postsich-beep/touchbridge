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

    val fingerGestures: String get() = tr(
        "① Палец — панель как сам экран\nбыстрый мазок — свайп в этом месте экрана\nприложил и повёл — стрелка идёт под пальцем\nтап — нажать там, где стрелка\nтап и сразу держать — зажать / перетащить\n2 пальца — прокрутка",
        "① Палець — панель як сам екран\nшвидкий мазок — свайп у цьому місці екрана\nприклав і повів — стрілка йде під пальцем\nтап — натиснути там, де стрілка\nтап і одразу тримати — затиснути / перетягнути\n2 пальці — прокрутка",
        "① Finger — the pad is the screen\nquick flick — a swipe at that spot\nrest and slide — the pointer follows your finger\ntap — click where the pointer is\ntap, then hold — press / drag\n2 fingers — scroll",
    )

    val feedGestures: String get() = tr(
        "TikTok\nвверх — следующее видео · вниз — предыдущее\nвлево — профиль автора · вправо — назад\nтап — пауза · 2× тап — лайк\nдержать палец — скорость ×2",
        "TikTok\nвгору — наступне відео · вниз — попереднє\nліворуч — профіль автора · праворуч — назад\nтап — пауза · 2× тап — лайк\nтримати палець — швидкість ×2",
        "TikTok\nup — next video · down — previous\nleft — creator profile · right — back\ntap — pause · double tap — like\nhold — 2× speed",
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
