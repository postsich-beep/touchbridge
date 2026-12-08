package ua.touchbridge.ui

import ua.touchbridge.core.tr

/** Тексты справки. */
object Help {
    /**
     * Тачпад для компьютера — главная роль, ради неё приложение ищут в магазине (1.7): раньше «Как это работает»
     * рассказывал только про два телефона. Подключение налаживается само; на телефоне — никаких ручных шагов.
     */
    val computerHow: String get() = tr(
        "1. На этом телефоне выберите «Тачпад для компьютера».\n" +
            "2. На компьютере, Mac или ТВ откройте настройки Bluetooth и добавьте устройство «Too-Touch».\n" +
            "3. Если компьютер попросит подтвердить — подтвердите. Дальше он подключается сам. На компьютер ничего ставить не нужно.",
        "1. На цьому телефоні виберіть «Тачпад для комп'ютера».\n" +
            "2. На комп'ютері, Mac або ТВ відкрийте налаштування Bluetooth і додайте пристрій «Too-Touch».\n" +
            "3. Якщо комп'ютер попросить підтвердити — підтвердьте. Далі він підключається сам. На комп'ютер нічого встановлювати не треба.",
        "1. On this phone choose “Computer trackpad”.\n" +
            "2. On the computer, Mac or TV open Bluetooth settings and add the device “Too-Touch”.\n" +
            "3. If the computer asks you to confirm, confirm. After that it connects by itself. Nothing to install on the computer.",
    )

    /** «Как это работает» с первого экрана: компьютер, потом два телефона — с заголовками. */
    val overview: String get() =
        tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad") + "\n" + computerHow + "\n\n" +
            tr("Два телефона", "Два телефони", "Two phones") + "\n" + howItWorks

    val howItWorks: String get() = tr(
        "1. Установите Too-Touch на оба устройства (телефон, планшет — любой Android).\n" +
            "2. На том, которым хотите управлять, выберите «Экран» и включите службу управления.\n" +
            "3. На втором выберите «Пульт» — он найдёт экран по Bluetooth или Wi‑Fi.\n" +
            "4. Введите код, который покажет экран. Готово: дальше достаточно открыть приложение на обоих.",
        "1. Встановіть Too-Touch на обидва пристрої (телефон, планшет — будь-який Android).\n" +
            "2. На тому, яким хочете керувати, оберіть «Екран» і ввімкніть службу керування.\n" +
            "3. На другому оберіть «Пульт» — він знайде екран через Bluetooth або Wi‑Fi.\n" +
            "4. Введіть код, який покаже екран. Готово: далі достатньо відкрити застосунок на обох.",
        "1. Install Too-Touch on both devices (any Android phone or tablet).\n" +
            "2. On the one you want to control, choose “Screen” and enable the control service.\n" +
            "3. On the other, choose “Remote” — it finds the screen over Bluetooth or Wi‑Fi.\n" +
            "4. Enter the code shown on the screen. Next time just open the app on both.",
    )

    /** Два пальца — одинаково в ① и ②. */
    private val twoFingers: String get() = tr(
        "2 пальца: короткий мазок ↑↓ — шаг, ведёте — лента идёт за пальцами\nмазок → — назад · ← — вперёд · щипок — масштаб",
        "2 пальці: короткий мазок ↑↓ — крок, ведете — стрічка йде за пальцями\nмазок → — назад · ← — вперед · щипок — масштаб",
        "2 fingers: short flick ↑↓ — one step, slide — content follows\nflick → — back · ← — forward · pinch — zoom",
    )

    val gestures: String get() = tr(
        "② Мышь\n1 палец — курсор · 2× тап — нажать\n3× тап — двойное нажатие (лайк)\nудержание — долгое нажатие\n2× тап и вести — перетащить\n",
        "② Миша\n1 палець — курсор · 2× тап — натиснути\n3× тап — подвійне натискання (лайк)\nутримання — довге натискання\n2× тап і вести — перетягнути\n",
        "② Mouse\n1 finger — cursor · double tap — click\ntriple tap — double click (like)\nhold — long press\ndouble tap & drag — drag\n",
    ) + twoFingers

    val touchGestures: String get() = tr(
        "① Экран — панель как сам экран\nгде коснулись — там и касание на экране\nсвайп — листать · тап — нажать · 2× тап — лайк\nдержите — палец держится · держать и вести — перетащить\n",
        "① Екран — панель як сам екран\nде торкнулися — там і дотик на екрані\nсвайп — гортати · тап — натиснути · 2× тап — лайк\nтримаєте — палець тримається · тримати й вести — перетягнути\n",
        "① Screen — the pad is the screen\na touch lands where you touch\nswipe — scroll · tap — click · double tap — like\nhold — the finger stays down · hold and slide — drag\n",
    ) + twoFingers

    /** ◫ Две зоны: подсказки для каждой. */
    val zoneMouse: String get() = tr(
        "Мышь\n1 палец — курсор\n2× тап — нажать (открыть)\nудержание — долгое нажатие\n2 пальца — листать",
        "Миша\n1 палець — курсор\n2× тап — натиснути (відкрити)\nутримання — довге натискання\n2 пальці — гортати",
        "Mouse\n1 finger — cursor\ndouble tap — click (open)\nhold — long press\n2 fingers — scroll",
    )

    val zoneTouch: String get() = tr(
        "Экран — эта зона как сам экран\nгде коснулись — там касание\nсвайп — листать · тап — нажать\nдержите — палец держится на экране",
        "Екран — ця зона як сам екран\nде торкнулися — там дотик\nсвайп — гортати · тап — натиснути\nтримаєте — палець тримається на екрані",
        "Screen — this zone is the screen\na touch lands where you touch\nswipe — scroll · tap — click\nhold — the finger stays on the screen",
    )

    val feedGestures: String get() = tr(
        "③ Лента\nлюбой свайп вверх — следующее видео, вниз — предыдущее\n(коротко, длинно, медленно, с края — неважно)\nвбок — профиль / назад · тап — пауза · 2× тап — лайк\nпалец стоит — скорость ×2 · плитка «×2» держит сама\nкнопки громкости пульта тоже листают\nпогасите экран пульта — громкость листает и так (в любом режиме)\n⟳ — повернуть пульт (сам он не крутится) · 👁 — скрыть всё с экрана пульта",
        "③ Стрічка\nбудь-який свайп угору — наступне відео, вниз — попереднє\n(коротко, довго, повільно, з краю — неважливо)\nубік — профіль / назад · тап — пауза · 2× тап — лайк\nпалець стоїть — швидкість ×2 · плитка «×2» тримає сама\nкнопки гучності пульта теж гортають\nзгасіть екран пульта — гучність гортає й так (у будь-якому режимі)\n⟳ — повернути пульт (сам він не крутиться) · 👁 — сховати все з екрана пульта",
        "③ Feed\nany swipe up — next video, down — previous\n(short, long, slow, from the edge — doesn't matter)\nsideways — profile / back · tap — pause · double tap — like\nfinger still — 2× speed · the “×2” tile holds for you\nthe remote's volume keys flip too\nturn the remote's screen off — the volume keys still flip (any mode)\n⟳ — rotate the remote (it doesn't turn by itself) · 👁 — hide everything on the remote's screen",
    )

    /** ④ Голос (1.9). */
    val voice: String get() = tr(
        "④ Голос\nскажите «вниз» — следующее видео, «вверх» — предыдущее\n«влево», «вправо», «ввод» (пауза), «назад»\n✎ — свои команды: слово, действие и свой голос (3 раза)\nзаписан свой голос — пульт слышит только вас и без интернета\nмикрофон слушает, пока открыта вкладка и экран пульта включён (и скрытый 👁)\nпалец на панели — команды не выполняются; касания — как в ③ Ленте",
        "④ Голос\nскажіть «вниз» — наступне відео, «вгору» — попереднє\n«ліворуч», «праворуч», «ввід» (пауза), «назад»\n✎ — свої команди: слово, дія і свій голос (3 рази)\nзаписано свій голос — пульт чує лише вас і без інтернету\nмікрофон слухає, поки відкрита вкладка й екран пульта ввімкнений (і прихований 👁)\nпалець на панелі — команди не виконуються; дотики — як у ③ Стрічці",
        "④ Voice\nsay “down” — next video, “up” — previous\n“left”, “right”, “enter” (pause), “back”\n✎ — your own commands: word, action and your voice (3 times)\nyour voice recorded — the remote hears only you, no internet needed\nthe mic listens while the tab is open and the remote's screen is on (hidden 👁 too)\nfinger on the panel — commands wait; touches work as in ③ Feed",
    )

    val hidden: String get() = tr(
        "В правом верхнем углу — две кнопки, видны всегда:\n☀ — экран телефона максимально тусклый (жесты работают); ещё раз — яркость как была\n👁 — скрыть всё с экрана пульта: он не гаснет, жесты, громкость и связь работают, остаются только ☀ и 👁; нажмите 👁 — всё вернётся\nточка у 👁: янтарная — связь переподключается, красная — нет связи\nсвязь пропала — два длинных вибро, вернулась — один короткий",
        "У правому верхньому куті — дві кнопки, видно завжди:\n☀ — екран телефона максимально тьмяний (жести працюють); ще раз — яскравість як була\n👁 — сховати все з екрана пульта: він не гасне, жести, гучність і зв'язок працюють, лишаються тільки ☀ і 👁; натисніть 👁 — усе повернеться\nкрапка біля 👁: бурштинова — зв'язок перепідключається, червона — немає зв'язку\nзв'язок зник — дві довгі вібрації, повернувся — одна коротка",
        "Two buttons in the top right corner, always visible:\n☀ — the phone's screen as dim as possible (gestures work); again — brightness as before\n👁 — hide everything on the remote: it stays on, gestures, volume and the link work, only ☀ and 👁 remain; tap 👁 to bring it all back\na dot by 👁: amber — reconnecting, red — no link\nlink lost — two long buzzes, back — one short",
    )

    val accessibility: String get() = tr(
        "Служба спецвозможностей нужна, чтобы Too-Touch мог нажимать и листать за вас: двигать курсор, нажимать, прокручивать, вводить текст. " +
            "Данные не уходят в интернет — только на ваш пульт.\n\n" +
            "Откройте: Настройки → Спецвозможности (на Xiaomi: Расширенные настройки → Спецвозможности) → Скачанные/Установленные службы → Too-Touch → Включить.\n\n" +
            "Если переключатель серый (Android 13+): Настройки → Приложения → Too-Touch → ⋮ вверху справа → «Разрешить ограниченные настройки», затем включите службу снова.",
        "Служба спеціальних можливостей потрібна, щоб Too-Touch міг натискати й гортати за вас: рухати курсор, натискати, прокручувати, вводити текст. " +
            "Дані не йдуть в інтернет — лише на ваш пульт.\n\n" +
            "Відкрийте: Налаштування → Спеціальні можливості (на Xiaomi: Розширені налаштування → Спеціальні можливості) → Завантажені служби → Too-Touch → Увімкнути.\n\n" +
            "Якщо перемикач сірий (Android 13+): Налаштування → Застосунки → Too-Touch → ⋮ угорі праворуч → «Дозволити обмежені налаштування», потім увімкніть службу знову.",
        "The accessibility service lets Too-Touch tap and scroll for you: move the cursor, click, scroll, type. " +
            "Nothing goes to the internet — only to your remote.\n\n" +
            "Open Settings → Accessibility → Downloaded/Installed services → Too-Touch → On.\n\n" +
            "If the switch is greyed out (Android 13+): Settings → Apps → Too-Touch → ⋮ top right → “Allow restricted settings”, then enable the service again.",
    )

    val xiaomi: String get() = tr(
        "Xiaomi/Redmi/POCO могут останавливать приложения в фоне. Чтобы экран всегда ждал панель:\n" +
            "• Безопасность → Разрешения → Автозапуск → Too-Touch — включить;\n" +
            "• Настройки → Приложения → Too-Touch → Контроль активности → Нет ограничений;\n" +
            "• В списке недавних приложений потяните карточку Too-Touch вниз и закрепите замком.",
        "Xiaomi/Redmi/POCO можуть зупиняти застосунки у фоні. Щоб екран завжди чекав панель:\n" +
            "• Безпека → Дозволи → Автозапуск → Too-Touch — увімкнути;\n" +
            "• Налаштування → Застосунки → Too-Touch → Контроль активності → Без обмежень;\n" +
            "• У списку недавніх застосунків потягніть картку Too-Touch униз і закріпіть замком.",
        "Xiaomi/Redmi/POCO may stop apps in the background. To keep the screen ready:\n" +
            "• Security → Permissions → Autostart → Too-Touch — on;\n" +
            "• Settings → Apps → Too-Touch → Battery saver → No restrictions;\n" +
            "• In Recents, pull the Too-Touch card down and lock it.",
    )
}
