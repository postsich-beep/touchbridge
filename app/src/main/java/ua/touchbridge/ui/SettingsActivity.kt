package ua.touchbridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import ua.touchbridge.BuildConfig
import ua.touchbridge.core.Act
import ua.touchbridge.core.Gest
import ua.touchbridge.core.L
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.ui.Ui.add
import ua.touchbridge.update.Updater

/**
 * Все настройки: пульт, кнопки громкости, плитки, жесты, голос, экран, компьютер, лаборатория, приложение.
 * 1.7: разделы роли этого телефона — первыми (компьютер не прячется в «Лаборатории»); выбор в списке
 * и возврат на экран не сбрасывают прокрутку наверх; место прокрутки переживает поворот.
 */
class SettingsActivity : Base() {
    private lateinit var col: LinearLayout
    private var scroll: android.widget.ScrollView? = null
    /** Куда прокрутить после пересборки (поворот экрана). */
    private var restoreY = 0
    private var resumedOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreY = savedInstanceState?.getInt(KEY_SCROLL) ?: 0
        build()
    }

    override fun onResume() {
        super.onResume()
        // первый показ уже собран в onCreate; дальше — пересобрать (могли сменить роль, плитки, язык)
        if (resumedOnce) build() else resumedOnce = true
    }

    private val proListener: () -> Unit = { build() }
    override fun onStart() { super.onStart(); ua.touchbridge.store.Pro.listen(proListener) }
    override fun onStop() { super.onStop(); ua.touchbridge.store.Pro.unlisten(proListener) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SCROLL, scroll?.scrollY ?: 0)
    }

    private fun build() {
        val y = scroll?.scrollY ?: restoreY
        restoreY = 0
        col = Ui.column(this)
        col.add(Ui.title(this, tr("Настройки", "Налаштування", "Settings")))
        // Pro бесплатен для всех (сборка github и play, пока продажа выключена) — строку «Too-Touch Pro» не показываем
        if (!ua.touchbridge.store.Store.FREE) col.add(ProGate.statusRow(this), 12f)

        // сначала — то, чем этот телефон занят сейчас
        val blocks: List<() -> Unit> = when (prefs.role) {
            "computer" -> listOf({ computerBlock() }, { padBlock() }, { screenBlock() })
            "screen" -> listOf({ screenBlock() }, { padBlock() }, { computerBlock() })
            else -> listOf({ padBlock() }, { screenBlock() }, { computerBlock() })
        }
        for (b in blocks) b()
        labBlock()
        appBlock()
        col.add(footer())
        val sv = Ui.scroll(this, col)
        scroll = sv
        setContentView(sv)
        if (y > 0) sv.post { sv.scrollTo(0, y) }
    }

    /** Тачпад для компьютера: свои настройки — отдельным экраном. */
    private fun computerBlock() {
        col.add(sectionTitle(tr("Компьютер", "Комп'ютер", "Computer")))
        col.add(Ui.row(this, "laptop", tr("Тачпад для компьютера", "Тачпад для комп'ютера", "Computer trackpad"),
            tr("Телефон — тачпад и клавиатура для компьютера, Mac или ТВ по Bluetooth", "Телефон — тачпад і клавіатура для комп'ютера, Mac або ТВ через Bluetooth", "Your phone as a Bluetooth trackpad and keyboard for a computer, Mac or TV"), Ui.icon(this, "chevron", 20f, C.DIM)) {
            startActivity(Intent(this, ComputerSettingsActivity::class.java))
        })
    }

    /** Пульт: курсор, касания, кнопки телефона, плитки, жесты, голос. */
    private fun padBlock() {
        col.add(sectionTitle(tr("Пульт", "Пульт", "Remote")))
        col.add(slider(tr("Скорость курсора", "Швидкість курсора", "Cursor speed"), 0.5f, 4f, prefs.speed) { prefs.speed = it })
        if (ProGate.allowed(FreePro.F.PAD_ACCEL)) col.add(slider(tr("Ускорение", "Прискорення", "Acceleration"), 0f, 2f, prefs.accel) { prefs.accel = it })
        else col.add(ProGate.row(this, FreePro.F.PAD_ACCEL, null, tr("Ускорение", "Прискорення", "Acceleration"), null, null) {})
        col.add(slider(tr("Скорость прокрутки", "Швидкість прокрутки", "Scroll speed"), 0.4f, 3f, prefs.scrollSpeed) { prefs.scrollSpeed = it })
        col.add(switch(tr("Обратная прокрутка", "Зворотна прокрутка", "Reverse scrolling"),
            tr("Выключено: страница едет вслед за пальцами, как на Mac", "Вимкнено: сторінка їде за пальцями, як на Mac", "Off: content follows the fingers, like a Mac"), prefs.invertScroll) { prefs.invertScroll = it })
        col.add(switch(tr("Одиночный тап — нажатие", "Одиночний тап — натискання", "Tap to click"),
            tr("Выключено: нажатие только двойным тапом (защита от случайных)", "Вимкнено: натискання лише подвійним тапом", "Off: click only with a double tap"), prefs.tapToClick) { prefs.tapToClick = it })
        col.add(switch(tr("Жесты тремя пальцами", "Жести трьома пальцями", "Three-finger gestures"),
            tr("Тап — домой, вверх — недавние, вниз — шторка. Выключено: случайное касание не выбросит из приложения",
                "Тап — додому, вгору — недавні, вниз — шторка. Вимкнено: випадковий дотик не викине із застосунку",
                "Tap — home, up — recents, down — notifications. Off: a stray touch won't throw you out of the app"), prefs.threeFingers) { prefs.threeFingers = it })
        col.add(switch(tr("Вибрация", "Вібрація", "Vibration"), tr("Отклик на нажатия и жесты", "Відгук на натискання й жести", "Feedback for clicks and gestures"), prefs.haptics) { prefs.haptics = it })
        col.add(switch(tr("Подсказки жестов", "Підказки жестів", "Gesture hints"), null, prefs.hints) { prefs.hints = it })
        // пульт держит связь при погашенном экране — на Xiaomi фоновые ограничения могут её усыплять
        if (Build.VERSION.SDK_INT >= 23) {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                col.add(Ui.row(this, "battery", tr("Батарея пульта без ограничений", "Батарея пульта без обмежень", "Unrestricted battery for the remote"),
                    tr("Чтобы при погашенном экране связь не засыпала (Xiaomi: ещё «Автозапуск» и «Нет ограничений»)",
                        "Щоб при згаслому екрані зв'язок не засинав (Xiaomi: ще «Автозапуск» і «Без обмежень»)",
                        "So the link doesn't fall asleep with the screen off (Xiaomi: also Autostart and No restrictions)"),
                    Ui.icon(this, "chevron", 20f, C.DIM)) {
                    // сборка для Play — без прямого запроса (правила Play): список приложений, там «Без ограничений»
                    try {
                        if (BuildConfig.STORE == "play") throw IllegalStateException()
                        @android.annotation.SuppressLint("BatteryLife")
                        val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))
                        startActivity(i)
                    } catch (_: Exception) {
                        if (BuildConfig.STORE == "play") Ui.toast(this, tr("Найдите Too-Touch → «Без ограничений»", "Знайдіть Too-Touch → «Без обмежень»", "Find Too-Touch → “Unrestricted”"))
                        try { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
                    }
                })
            }
        }
        col.add(switch(tr("Кнопка «Назад» пульта", "Кнопка «Назад» пульта", "Remote Back key"),
            tr("«Назад» этого телефона = «Назад» на экране", "«Назад» цього телефона = «Назад» на екрані", "This phone's Back = Back on the screen"), prefs.backKey) { prefs.backKey = it })
        col.add(switch(tr("Не гасить экран пульта", "Не гасити екран пульта", "Keep the remote awake"), null, prefs.keepPadAwake) { prefs.keepPadAwake = it })
        col.add(choice(tr("Поворот пульта", "Поворот пульта", "Remote rotation"),
            listOf("lock" to tr("Только кнопкой ⟳", "Лише кнопкою ⟳", "Only with the ⟳ button"),
                "auto" to tr("Как держу телефон", "Як тримаю телефон", "As I hold the phone")),
            if (prefs.orientation == "auto") "auto" else "lock") {
            if (it == "auto") prefs.orientation = "auto"
            else if (prefs.orientation == "auto") prefs.orientation = "portrait"
        })
        col.add(switch(tr("◫ Две зоны: экран слева, мышь справа", "◫ Дві зони: екран ліворуч, миша праворуч", "◫ Two zones: screen left, mouse right"),
            tr("Горизонтальный пульт. Выключено: слева мышь, справа экран", "Горизонтальний пульт. Вимкнено: ліворуч миша, праворуч екран",
                "Sideways remote. Off: mouse on the left, screen on the right"), prefs.swapZones) { prefs.swapZones = it })

        col.add(sectionTitle(tr("Кнопки громкости пульта", "Кнопки гучності пульта", "Remote volume keys")))
        col.add(switch(tr("В ① и ② — громкость экрана", "В ① і ② — гучність екрана", "In ① and ② — the screen's volume"),
            tr("Кнопки громкости этого телефона меняют громкость экрана", "Кнопки гучності цього телефона змінюють гучність екрана", "This phone's volume keys change the screen's volume"), prefs.volumeKeys) { prefs.volumeKeys = it })
        col.add(switch(tr("Кнопки громкости листают ленту в ③", "Кнопки гучності гортають стрічку в ③", "Volume keys flip the feed in ③"),
            tr("Вниз — следующее видео, вверх — предыдущее. Можно совсем не смотреть на пульт",
                "Вниз — наступне відео, вгору — попереднє. Можна взагалі не дивитися на пульт",
                "Down — next video, up — previous. No need to look at the remote"), prefs.feedVolumeKeys) { prefs.feedVolumeKeys = it })
        col.add(switch(tr("Экран пульта погашен — громкость листает ленту", "Екран пульта згашено — гучність гортає стрічку", "Remote screen off — volume keys flip the feed"),
            tr("В любом режиме: погасите экран кнопкой питания — связь держится, каждое нажатие — одно видео с вибрацией. Без нажатий 20 мин пульт отключится сам",
                "У будь-якому режимі: згасіть екран кнопкою живлення — зв'язок тримається, кожне натискання — одне відео з вібрацією. Без натискань 20 хв пульт відключиться сам",
                "In any mode: turn the screen off with the power key — the link stays, each press is one video with a buzz. Disconnects after 20 min without presses"),
            prefs.screenOffFeed) { prefs.screenOffFeed = it })
        // 1.9: кнопки на проводе гарнитуры — листание в любом режиме
        col.add(switch(tr("Кнопки гарнитуры листают ленту", "Кнопки гарнітури гортають стрічку", "Headset buttons flip the feed"),
            tr("В любом режиме: громче/тише на гарнитуре — видео, кнопка — пауза", "У будь-якому режимі: гучніше/тихіше на гарнітурі — відео, кнопка — пауза",
                "In any mode: headset volume up/down — video, button — pause"), prefs.headsetKeys) { prefs.headsetKeys = it })
        col.add(switch(tr("Громче — следующее видео", "Гучніше — наступне відео", "Volume up — next video"),
            tr("Выключено: тише — следующее, громче — предыдущее", "Вимкнено: тихіше — наступне, гучніше — попереднє", "Off: volume down — next, up — previous"),
            prefs.volSwap) { prefs.volSwap = it })

        col.add(sectionTitle(tr("Плитки", "Плитки", "Tiles")))
        // редактор открывается и без Pro: там видно набор и работает «Как было по умолчанию», правки — Pro
        col.add(Ui.row(this, "edit", tr("Набор и порядок плиток", "Набір і порядок плиток", "Tile set and order"),
            tr("Добавляйте и убирайте, как плитки в шторке", "Додавайте й прибирайте, як плитки в шторці", "Add and remove like quick-settings tiles"),
            if (ProGate.allowed(FreePro.F.PAD_TILE_SETUP)) Ui.icon(this, "chevron", 20f, C.DIM) else ProGate.badge(this)) {
            startActivity(Intent(this, TileEditorActivity::class.java))
        })
        if (ProGate.allowed(FreePro.F.PAD_TILE_SETUP)) {
            col.add(choice(tr("Рядов плиток сверху", "Рядів плиток згори", "Top tile rows"), listOf("1" to "1", "2" to "2", "3" to "3"), prefs.tileRows.toString()) { prefs.tileRows = it.toInt() })
            col.add(switch(tr("Подписи под плитками", "Підписи під плитками", "Tile labels"), null, prefs.tileLabels) { prefs.tileLabels = it })
        } else {
            col.add(ProGate.row(this, FreePro.F.PAD_TILE_SETUP, null, tr("Рядов плиток сверху", "Рядів плиток згори", "Top tile rows"), prefs.tileRows.toString(), null) {})
            col.add(ProGate.row(this, FreePro.F.PAD_TILE_SETUP, null, tr("Подписи под плитками", "Підписи під плитками", "Tile labels"), null, null) {})
        }
        // 1.2: без готового списка чужих брендов — человек сам пишет, какое приложение открывать
        col.add(Ui.row(this, null, tr("Плитка «Лента» открывает", "Плитка «Стрічка» відкриває", "The Feed tile opens"),
            prefs.feedApp.ifEmpty { tr("Ничего (только режим ③)", "Нічого (лише режим ③)", "Nothing (mode ③ only)") }, Ui.icon(this, "chevron", 20f, C.DIM)) {
            val input = android.widget.EditText(this).apply {
                setTextColor(C.TEXT); setText(prefs.feedApp); hint = tr("Название приложения на экране", "Назва застосунку на екрані", "App name on the screen device")
            }
            AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                .setTitle(tr("Плитка «Лента» открывает", "Плитка «Стрічка» відкриває", "The Feed tile opens"))
                .setView(android.widget.FrameLayout(this).apply { setPadding(dpi(20f), dpi(8f), dpi(20f), 0); addView(input) })
                .setPositiveButton("OK") { _, _ -> prefs.feedApp = input.text.toString().trim(); build() }
                .setNeutralButton(tr("Ничего", "Нічого", "Nothing")) { _, _ -> prefs.feedApp = ""; build() }
                .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
        })

        col.add(sectionTitle(tr("Жесты", "Жести", "Gestures")))
        val ownGestures = ProGate.allowed(FreePro.F.PAD_GESTURE_SETUP)
        for (g in Gest.values()) {
            col.add(ProGate.row(this, FreePro.F.PAD_GESTURE_SETUP, null, g.title, (if (ownGestures) prefs.gesture(g) else g.default).title,
                Ui.icon(this, "chevron", 20f, C.DIM)) { pickGesture(g) })
        }

        col.add(sectionTitle(tr("Голос", "Голос", "Voice")))
        if (ProGate.allowed(FreePro.F.PAD_VOICE)) {
            // ④ Голос: чувствительность микрофона (то же — в «Голосовых командах» на вкладке)
            col.add(choice(tr("Чувствительность микрофона", "Чутливість мікрофона", "Microphone sensitivity"),
                listOf("0" to tr("Низкая — для громкого цеха", "Низька — для гучного цеху", "Low — for loud places"),
                    "1" to tr("Обычная", "Звичайна", "Normal"), "2" to tr("Высокая", "Висока", "High"),
                    "3" to tr("Максимальная — тихий микрофон, гарнитура", "Максимальна — тихий мікрофон, гарнітура", "Maximum — quiet mic, headset")),
                prefs.voiceSens.toString()) { prefs.voiceSens = it.toInt() })
            col.add(choice(tr("Язык распознавания", "Мова розпізнавання", "Recognition language"),
                listOf("auto" to tr("Как в приложении", "Як у застосунку", "Same as app"), "ru-RU" to "Русский", "uk-UA" to "Українська", "en-US" to "English"),
                prefs.voiceLang) { prefs.voiceLang = it })
            col.add(switch(tr("Вставлять сразу", "Вставляти одразу", "Insert right away"),
                tr("Сказанное сразу появляется на экране (можно отменить)", "Сказане одразу з'являється на екрані (можна скасувати)", "Speech goes straight to the screen (undo available)"), prefs.voiceAutoInsert) { prefs.voiceAutoInsert = it })
        } else {
            col.add(ProGate.row(this, FreePro.F.PAD_VOICE, null, tr("Язык распознавания", "Мова розпізнавання", "Recognition language"), null, null) {})
            col.add(ProGate.row(this, FreePro.F.PAD_VOICE, null, tr("Вставлять сразу", "Вставляти одразу", "Insert right away"), null, null) {})
        }
    }

    /** Этот телефон как экран: курсор и поведение на управляемом телефоне. */
    private fun screenBlock() {
        col.add(sectionTitle(tr("Этот телефон как экран", "Цей телефон як екран", "This device as the screen")))
        col.add(choice(tr("Размер курсора", "Розмір курсора", "Cursor size"),
            listOf("0" to tr("Маленький", "Малий", "Small"), "1" to tr("Средний", "Середній", "Medium"), "2" to tr("Большой", "Великий", "Large")),
            prefs.cursorSize.toString()) { prefs.cursorSize = it.toInt() })
        col.add(choice(tr("Плавность курсора", "Плавність курсора", "Cursor smoothing"),
            listOf("0" to tr("Без сглаживания (мгновенно)", "Без згладжування (миттєво)", "Off (instant)"),
                "1" to tr("Плавно", "Плавно", "Smooth"), "2" to tr("Очень плавно (чуть отстаёт)", "Дуже плавно (трохи відстає)", "Very smooth (slight lag)")),
            prefs.cursorSmooth.toString()) { prefs.cursorSmooth = it.toInt() })
        col.add(choice(tr("Прятать курсор через", "Ховати курсор через", "Hide cursor after"),
            listOf("3" to trf("{0} с", "{0} с", "{0} s", 3), "5" to trf("{0} с", "{0} с", "{0} s", 5), "10" to trf("{0} с", "{0} с", "{0} s", 10), "60" to trf("{0} мин", "{0} хв", "{0} min", 1)), prefs.cursorHideSec.toString()) { prefs.cursorHideSec = it.toInt() })
        col.add(choice(tr("Где прокручивать", "Де прокручувати", "Where to scroll"),
            listOf("cursor" to tr("Под курсором", "Під курсором", "Under the cursor"), "center" to tr("В центре экрана", "У центрі екрана", "Screen center")),
            prefs.scrollAnchor) { prefs.scrollAnchor = it })
        col.add(switch(tr("Показывать нажатия", "Показувати натискання", "Show taps"), tr("Кольцо в месте нажатия", "Кільце в місці натискання", "A ring where you tap"), prefs.showTouches) { prefs.showTouches = it })
        col.add(switch(tr("Экран не гаснет при подключении", "Екран не гасне при підключенні", "Keep screen on while connected"), null, prefs.keepScreenOn) { prefs.keepScreenOn = it })
        col.add(switch(tr("Разблокировать свайпом", "Розблокувати свайпом", "Swipe to unlock"),
            tr("После включения экрана провести вверх (без PIN-кода)", "Після ввімкнення екрана провести вгору (без PIN-коду)", "Swipe up after waking (no PIN)"), prefs.swipeUnlock) { prefs.swipeUnlock = it })
        col.add(switch(tr("Подключение по Wi‑Fi", "Підключення через Wi‑Fi", "Wi‑Fi connections"),
            tr("Кроме Bluetooth, ждать панель в той же сети Wi‑Fi", "Окрім Bluetooth, чекати панель у тій самій мережі", "Also accept the pad on the same Wi‑Fi"), prefs.lanEnabled) { prefs.lanEnabled = it })
    }

    private fun labBlock() {
        col.add(sectionTitle(tr("Лаборатория", "Лабораторія", "Lab")))
        if (Act.previewAllowed) col.add(slider(tr("Мини-экран: кадров в секунду", "Міні-екран: кадрів за секунду", "Mini screen: frames per second"), 0.5f, 3f, prefs.previewFps) { prefs.previewFps = it })
        col.add(switch(tr("Записывать жесты", "Записувати жести", "Record gestures"),
            tr("Пульт помнит касания последней минуты — если жест сработал не так, отправьте запись разработчику",
                "Пульт пам'ятає дотики останньої хвилини — якщо жест спрацював не так, надішліть запис розробнику",
                "The remote keeps the last minute of touches — if a gesture misbehaves, send the recording"), prefs.recordGestures) {
            prefs.recordGestures = it
            ua.touchbridge.pad.GestureLog.enabled = it
            if (!it) ua.touchbridge.pad.GestureLog.clear()
        })
        col.add(Ui.row(this, "touch", tr("Отправить запись жестов", "Надіслати запис жестів", "Send gesture recording"), null) { shareGestures() })
    }

    private fun appBlock() {
        col.add(sectionTitle(tr("Приложение", "Застосунок", "App")))
        col.add(choice(tr("Язык", "Мова", "Language"),
            listOf("auto" to tr("Как в системе", "Як у системі", "System")) + L.LANGS.entries.map { it.key to it.value },
            prefs.uiLang) { prefs.uiLang = it; L.apply(it); recreate() })
        col.add(switch(tr("Сразу открывать мою роль", "Одразу відкривати мою роль", "Open my role on start"), null, prefs.openRoleOnStart) { prefs.openRoleOnStart = it })
        col.add(Ui.row(this, "swipe_up", tr("Сменить роль", "Змінити роль", "Change role"), null) {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHOOSE, true))
        })
        // обновления — только в сборке с GitHub (в Play обновляет сам Play)
        if (Updater.enabled) {
            col.add(switch(tr("Автообновление", "Автооновлення", "Auto update"),
                tr("Проверять новые версии на GitHub", "Перевіряти нові версії на GitHub", "Check GitHub for new versions"), prefs.autoUpdate) { prefs.autoUpdate = it })
            col.add(Ui.row(this, "download", tr("Проверить обновление", "Перевірити оновлення", "Check for update"), tr("Версия ", "Версія ", "Version ") + BuildConfig.VERSION_NAME) {
                if (!Updater.enabled) { Ui.toast(this, tr("Сборка без обновлений", "Збірка без оновлень", "This build has no updates")); return@row }
                Ui.toast(this, tr("Проверяю…", "Перевіряю…", "Checking…"))
                Updater.check(this) { info ->
                    if (info == null) Ui.toast(this, tr("У вас последняя версия", "У вас остання версія", "You have the latest version"))
                    else AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                        .setTitle(tr("Версия ", "Версія ", "Version ") + info.name)
                        .setMessage(info.notes.ifEmpty { tr("Доступна новая версия", "Доступна нова версія", "A new version is available") })
                        .setPositiveButton(tr("Обновить", "Оновити", "Update")) { _, _ -> startUpdate(info, null) }
                        .setNegativeButton(tr("Позже", "Пізніше", "Later"), null).show()
                }
            })
        }
        // журнал событий (1.6): отправить файл или начать с чистого листа
        col.add(logRow())
        col.add(Ui.row(this, "log", tr("Очистить журнал", "Очистити журнал", "Clear log"),
            trf("Записей: {0}. Без набранного текста и кодов; есть модель телефона и имена Bluetooth-устройств", "Записів: {0}. Без набраного тексту й кодів; є модель телефона та імена Bluetooth-пристроїв", "Entries: {0}. No typed text or codes; includes the phone model and Bluetooth device names",
                ua.touchbridge.core.Events.count.toString())) {
            ua.touchbridge.core.Events.clear()
            ua.touchbridge.core.Events.log("app", "log cleared")
            Ui.toast(this, tr("Журнал очищен", "Журнал очищено", "Log cleared"))
            build()
        })
        col.add(Ui.row(this, "check", tr("Политика конфиденциальности", "Політика конфіденційності", "Privacy policy"), null) { openUrl(ConsentActivity.PRIVACY_URL) })
        col.add(Ui.row(this, "help", tr("Как пользоваться", "Як користуватися", "How to use"), null) { info("Too-Touch", Help.overview + "\n\n" + Help.touchGestures + "\n\n" + Help.gestures + "\n\n" + Help.feedGestures + "\n\n" + Help.hidden) })
        // в сборке для Play ссылки на GitHub нет: там лежит отдельная версия с самообновлением
        if (BuildConfig.STORE != "play") col.add(Ui.row(this, "lab", tr("Исходный код и вопросы", "Вихідний код і питання", "Source code and issues"), "GitHub") { openUrl(repoUrl()) })
    }

    /** «Чёрный ящик»: запись последней минуты касаний — текстом в любой мессенджер или почту. */
    private fun shareGestures() {
        val log = ua.touchbridge.pad.GestureLog
        if (log.size == 0) {
            Ui.toast(this, if (prefs.recordGestures) tr("Пока пусто: повторите жест на пульте и вернитесь сюда", "Поки порожньо: повторіть жест на пульті й поверніться сюди", "Empty: repeat the gesture on the remote and come back")
            else tr("Сначала включите «Записывать жесты»", "Спочатку увімкніть «Записувати жести»", "Turn on “Record gestures” first"))
            return
        }
        val d = resources.displayMetrics
        val text = log.dump("${BuildConfig.VERSION_NAME} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} ${(d.widthPixels / d.density).toInt()}x${(d.heightPixels / d.density).toInt()}dp")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Too-Touch gestures")
            .putExtra(Intent.EXTRA_TEXT, if (text.length > 400_000) text.takeLast(400_000) else text)
        try { startActivity(Intent.createChooser(send, tr("Отправить запись", "Надіслати запис", "Send recording"))) } catch (_: Exception) {}
    }

    private fun switch(title: String, sub: String?, value: Boolean, set: (Boolean) -> Unit): View {
        val sw = Switch(this).apply { isChecked = value; setOnCheckedChangeListener { _, b -> set(b) } }
        return Ui.row(this, null, title, sub, sw) { sw.toggle() }
    }

    private fun slider(title: String, lo: Float, hi: Float, value: Float, set: (Float) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(4f), dpi(8f), dpi(4f), dpi(4f)) }
        val label = Ui.text(this, "", 16f)
        fun show(v: Float) { label.text = title + ": " + String.format(L.locale, "%.1f", v) }
        show(value)
        box.addView(label)
        val steps = ((hi - lo) * 10).toInt()
        box.addView(SeekBar(this).apply {
            max = steps
            progress = ((value - lo) * 10).toInt().coerceIn(0, steps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = lo + p / 10f
                    show(v)
                    if (fromUser) set(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return box
    }

    private fun choice(title: String, options: List<Pair<String, String>>, current: String, set: (String) -> Unit): View {
        val name = options.firstOrNull { it.first == current }?.second ?: options.first().second
        return Ui.row(this, null, title, name, Ui.icon(this, "chevron", 20f, C.DIM)) {
            AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == current }) { d, i ->
                    set(options[i].first)
                    d.dismiss()
                    build()
                }.show()
        }
    }

    private fun pickGesture(g: Gest) {
        val acts = Act.gestureChoices
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(g.title)
            .setSingleChoiceItems(acts.map { it.title }.toTypedArray(), acts.indexOf(prefs.gesture(g))) { d, i ->
                prefs.setGesture(g, acts[i])
                d.dismiss()
                build()
            }
            .setNeutralButton(tr("По умолчанию", "За замовчуванням", "Default")) { _, _ -> prefs.setGesture(g, g.default); build() }
            .show()
    }

    @Suppress("unused")
    private val center = Gravity.CENTER

    companion object {
        private const val KEY_SCROLL = "scrollY"
    }
}
