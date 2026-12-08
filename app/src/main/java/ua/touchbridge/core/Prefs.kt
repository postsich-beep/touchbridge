package ua.touchbridge.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Экран, с которым сопряжена эта тач-панель. */
data class SavedScreen(
    val id: String,
    var name: String,
    val key: String,
    var bt: String = "",
    var host: String = "",
    var port: Int = 0,
    var lastKind: String = "",
    var lastUsed: Long = 0,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("key", key).put("bt", bt)
        .put("host", host).put("port", port).put("kind", lastKind).put("last", lastUsed)

    companion object {
        fun from(o: JSONObject) = SavedScreen(
            o.optString("id"), o.optString("name"), o.optString("key"), o.optString("bt"),
            o.optString("host"), o.optInt("port"), o.optString("kind"), o.optLong("last"),
        )
    }
}

/** Тач-панель, которой разрешено управлять этим экраном. */
data class SavedPad(val id: String, var name: String, val key: String, var lastUsed: Long = 0) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("key", key).put("last", lastUsed)

    companion object {
        fun from(o: JSONObject) = SavedPad(o.optString("id"), o.optString("name"), o.optString("key"), o.optLong("last"))
    }
}

class Prefs(ctx: Context) {
    val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("tb", Context.MODE_PRIVATE)

    private fun s(k: String, d: String) = sp.getString(k, d) ?: d
    private fun put(k: String, v: Any) {
        val e = sp.edit()
        when (v) {
            is String -> e.putString(k, v)
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
        }
        e.apply()
    }

    // ---- общее
    /** "", "screen" или "pad". */
    var role: String get() = s("role", ""); set(v) = put("role", v)
    /**
     * Открывать сохранённую роль сразу при запуске. 1.6 (решение Алексея 06.12.2026): по умолчанию — нет,
     * первым всегда выбор роли. Новый ключ: прежнее «да по умолчанию» у тех, кто его не трогал, не тянется.
     */
    var openRoleOnStart: Boolean get() = sp.getBoolean("open_role_v161", false); set(v) = put("open_role_v161", v)
    var uiLang: String get() = s("ui_lang", "auto"); set(v) = put("ui_lang", v)
    var onboarded: Boolean get() = sp.getBoolean("onboarded", false); set(v) = put("onboarded", v)

    /** Постоянный номер установки (16 байт). */
    val installId: ByteArray
        get() {
            val cur = s("install_id", "")
            if (cur.length == 32) return cur.unhex()
            val id = Crypto.random(16)
            put("install_id", id.hex())
            return id
        }

    // ---- тач-панель
    var speed: Float get() = sp.getFloat("speed", 1.8f); set(v) = put("speed", v)
    var accel: Float get() = sp.getFloat("accel", 1.0f); set(v) = put("accel", v)
    var scrollSpeed: Float get() = sp.getFloat("scroll_speed", 1.2f); set(v) = put("scroll_speed", v)
    var invertScroll: Boolean get() = sp.getBoolean("invert_scroll", false); set(v) = put("invert_scroll", v)
    var tapToClick: Boolean get() = sp.getBoolean("tap_click", false); set(v) = put("tap_click", v)
    var haptics: Boolean get() = sp.getBoolean("haptics", true); set(v) = put("haptics", v)
    var hints: Boolean get() = sp.getBoolean("hints", true); set(v) = put("hints", v)
    var volumeKeys: Boolean get() = sp.getBoolean("volume_keys", true); set(v) = put("volume_keys", v)
    var backKey: Boolean get() = sp.getBoolean("back_key", true); set(v) = put("back_key", v)
    var tileRows: Int get() = sp.getInt("tile_rows", 2); set(v) = put("tile_rows", v)
    var tileLabels: Boolean get() = sp.getBoolean("tile_labels", true); set(v) = put("tile_labels", v)
    /** Режим одного пальца в вертикальном пульте: "finger" — ① свайпы (панель = экран), "mouse" — ②, "tiktok". */
    /**
     * Режим пульта, свой для каждого положения: "touch" — ① Экран, "mouse" — ② Мышь, "feed" — ③ Лента,
     * "voice" — ④ Голос (1.9), "zones" — две зоны (только горизонтально). Поворот пульта режим не меняет.
     */
    var modePortrait: String
        get() = when (val m = sp.getString("mode_portrait", null) ?: s("pad_mode", "mouse")) {
            "touch", "finger" -> "touch"; "feed", "tiktok" -> "feed"; "voice" -> "voice"; else -> "mouse"
        }
        set(v) = put("mode_portrait", v)
    var modeLandscape: String
        get() = when (val m = s("mode_landscape", "zones")) { "touch", "mouse", "feed", "voice" -> m; else -> "zones" }
        set(v) = put("mode_landscape", v)
    /** Какое приложение открывает плитка «Лента» ("" — не открывать). */
    var feedApp: String get() = s("feed_app", ""); set(v) = put("feed_app", v)
    /** В ③ кнопки громкости пульта листают ленту. */
    var feedVolumeKeys: Boolean get() = sp.getBoolean("feed_volume", true); set(v) = put("feed_volume", v)
    var threeFingers: Boolean get() = sp.getBoolean("three_fingers", false); set(v) = put("three_fingers", v)
    var recordGestures: Boolean get() = sp.getBoolean("record_gestures", false); set(v) = put("record_gestures", v)
    /** Пока экран пульта погашен (в любом режиме), кнопки громкости листают ленту. */
    var screenOffFeed: Boolean get() = sp.getBoolean("feed_screen_off", true); set(v) = put("feed_screen_off", v)
    /** Кнопки громкости для ленты наоборот: «громче» — следующее видео. */
    var volSwap: Boolean get() = sp.getBoolean("vol_swap", false); set(v) = put("vol_swap", v)
    /** Громкость музыки пульта до «взвода» при погашенном экране (-1 — нечего возвращать). */
    var savedMusicVol: Int get() = sp.getInt("saved_music_vol", -1); set(v) { sp.edit().putInt("saved_music_vol", v).apply() }
    /** Экран: порт в сети, на котором ждали пульт в прошлый раз (пульт переподключается по сохранённому адресу). */
    var lanPort: Int get() = sp.getInt("lan_port", 0); set(v) { sp.edit().putInt("lan_port", v).apply() }
    /** Скрытый экран пульта: всё исчезает, касания работают, горит только 👁 (сохраняется до повторного нажатия). */
    var padHidden: Boolean get() = sp.getBoolean("pad_hidden", false); set(v) = put("pad_hidden", v)
    /** Сколько раз сама показывалась подсказка режима (после двух раз — только по «?»). */
    fun hintShown(mode: String): Int = sp.getInt("hint_n_$mode", 0)
    fun hintSeen(mode: String) = sp.edit().putInt("hint_n_$mode", hintShown(mode) + 1).apply()
    /** Пульт уже спрашивал разрешение на уведомления (Android 13+). */
    var askedNotifPad: Boolean get() = sp.getBoolean("asked_notif_pad", false); set(v) = put("asked_notif_pad", v)
    /**
     * Положение пульта. По кнопке ⟳ (с 1.1.8): "portrait", "landscape", "landscape_rev" — пульт сам не крутится.
     * "auto" — по датчику, как держат телефон.
     */
    var orientation: String get() = s("orientation", "portrait"); set(v) = put("orientation", v)
    /** Какой стороной лёг горизонтальный пульт в прошлый раз ("landscape" / "landscape_rev"). */
    var landSide: String get() = s("land_side", "landscape"); set(v) = put("land_side", v)
    /** 1.1.8: поворот только по кнопке — «по датчику» из прошлых версий один раз закрепляем там, где пульт сейчас. */
    fun migrateOrientation(nowLand: Boolean) {
        if (sp.getBoolean("orient_v2", false)) return
        put("orient_v2", true)
        if (s("orientation", "auto") == "auto") orientation = if (nowLand) landSide else "portrait"
    }
    /** Горизонтальный пульт: зона свайпов слева, мышь справа (по умолчанию наоборот). */
    var swapZones: Boolean get() = sp.getBoolean("swap_zones", false); set(v) = put("swap_zones", v)
    var keepPadAwake: Boolean get() = sp.getBoolean("pad_awake", true); set(v) = put("pad_awake", v)
    var night: Boolean get() = sp.getBoolean("night", false); set(v) = put("night", v)
    var voiceLang: String get() = s("voice_lang", "auto"); set(v) = put("voice_lang", v)
    var voiceAutoInsert: Boolean get() = sp.getBoolean("voice_auto", true); set(v) = put("voice_auto", v)
    var voiceCommands: Boolean get() = sp.getBoolean("voice_cmd", true); set(v) = put("voice_cmd", v)
    var voiceMode: String get() = s("voice_mode", "text"); set(v) = put("voice_mode", v)
    /** ④ Голос (1.9): микрофон слушает, пока открыта вкладка (выключатель на ней). */
    var voiceOn: Boolean get() = sp.getBoolean("voice_on", true); set(v) = put("voice_on", v)
    /** ④ Голос: команды «id<TAB>слово<TAB>действие» (VoiceCmds). */
    var voiceCmds: String get() = s("voice_cmds", ""); set(v) = put("voice_cmds", v)
    /** ④ Голос: чувствительность микрофона 0..3 (Sensitivity; по умолчанию высокая). */
    /** Новый ключ (1.9, 08.12 вечер): уровни стали строже, прежний выбор («высокая» по умолчанию 1.9.112) не переносится. */
    var voiceSens: Int get() = sp.getInt("voice_sens2", ua.touchbridge.voice.Sensitivity.DEFAULT); set(v) = put("voice_sens2", v)
    /** Кнопки гарнитуры (громче/тише, кнопка) листают ленту в любом режиме пульта (1.9). */
    var headsetKeys: Boolean get() = sp.getBoolean("headset_keys", true); set(v) = put("headset_keys", v)
    /** ④ Голос: звук медиа приглушён на время распознавания (щелчки) — вернуть, если приложение упало. */
    var voiceMutedMusic: Boolean get() = sp.getBoolean("voice_muted", false); set(v) = put("voice_muted", v)
    var hidLayout: String get() = s("hid_layout", "en"); set(v) = put("hid_layout", v)
    var lastScreenId: String get() = s("last_screen", ""); set(v) = put("last_screen", v)

    var tiles: List<Act>
        get() {
            val raw = sp.getString("tiles", null) ?: return Act.defaultTiles
            return raw.split(',').mapNotNull { Act.of(it) }.filter { it in Act.tileChoices }.distinct()
        }
        set(v) = put("tiles", v.joinToString(",") { it.id })

    /** Нижняя панель плиток (под большим пальцем). */
    var bottomTiles: List<Act>
        get() {
            val raw = sp.getString("tiles_bottom", null) ?: return Act.defaultBottomTiles
            return raw.split(',').mapNotNull { Act.of(it) }.filter { it in Act.tileChoices }.distinct()
        }
        set(v) = put("tiles_bottom", v.joinToString(",") { it.id })

    /**
     * Переход на две панели (версия 1.0.5), один раз: режимы, навигация и громкость уезжают вниз.
     * У тех, кто менял набор плиток, из верхней панели убирается только то, что переехало.
     */
    fun migrateTiles() {
        if (!sp.getBoolean("mig_bars", false)) {
            put("mig_bars", true)
            if (sp.getBoolean("feed_mode", false)) put("pad_mode", "tiktok")
            if (sp.getString("tiles", null) != null) tiles = tiles.filter { it !in Act.defaultBottomTiles }
        }
        // версия 1.0.6: плитка «×2» — рядом с TikTok у тех, кто свой набор уже менял
        if (!sp.getBoolean("mig_speed", false)) {
            put("mig_speed", true)
            if (sp.getString("tiles_bottom", null) != null && Act.SPEED !in tiles && Act.SPEED !in bottomTiles) {
                val cur = bottomTiles.toMutableList()
                cur.add(cur.indexOf(Act.TIKTOK) + 1, Act.SPEED)
                bottomTiles = cur
            }
        }
    }

    fun gesture(g: Gest): Act = Act.of(sp.getString("g_" + g.id, null)) ?: g.default
    fun setGesture(g: Gest, a: Act) = put("g_" + g.id, a.id)

    var screens: List<SavedScreen>
        get() = try {
            val a = JSONArray(s("screens", "[]"))
            (0 until a.length()).map { SavedScreen.from(a.getJSONObject(it)) }
        } catch (_: Exception) { emptyList() }
        set(v) = put("screens", JSONArray().apply { v.forEach { put(it.json()) } }.toString())

    fun saveScreen(sc: SavedScreen) { screens = screens.filter { it.id != sc.id } + sc }
    fun forgetScreen(id: String) { screens = screens.filter { it.id != id } }

    // ---- экран
    var pads: List<SavedPad>
        get() = try {
            val a = JSONArray(s("pads", "[]"))
            (0 until a.length()).map { SavedPad.from(a.getJSONObject(it)) }
        } catch (_: Exception) { emptyList() }
        set(v) = put("pads", JSONArray().apply { v.forEach { put(it.json()) } }.toString())

    fun savePad(p: SavedPad) { pads = pads.filter { it.id != p.id } + p }
    fun forgetPad(id: String) { pads = pads.filter { it.id != id } }

    /** 0 — маленький, 1 — средний, 2 — большой. */
    var cursorSize: Int get() = sp.getInt("cursor_size", 1); set(v) = put("cursor_size", v)
    var cursorHideSec: Int get() = sp.getInt("cursor_hide", 5); set(v) = put("cursor_hide", v)
    /** Плавность курсора: 0 — без сглаживания, 1 — обычная, 2 — сильная. */
    var cursorSmooth: Int get() = sp.getInt("cursor_smooth", 1); set(v) = put("cursor_smooth", v)
    var keepScreenOn: Boolean get() = sp.getBoolean("screen_awake", true); set(v) = put("screen_awake", v)
    /** "cursor" — прокрутка там, где курсор; "center" — всегда в центре экрана. */
    var scrollAnchor: String get() = s("scroll_anchor", "cursor"); set(v) = put("scroll_anchor", v)
    var lanEnabled: Boolean get() = sp.getBoolean("lan", true); set(v) = put("lan", v)
    var swipeUnlock: Boolean get() = sp.getBoolean("swipe_unlock", false); set(v) = put("swipe_unlock", v)
    var showTouches: Boolean get() = sp.getBoolean("show_touches", true); set(v) = put("show_touches", v)
    var previewFps: Float get() = sp.getFloat("preview_fps", 1f); set(v) = put("preview_fps", v)
    var startOnBoot: Boolean get() = sp.getBoolean("boot", true); set(v) = put("boot", v)

    // ---- компьютер (тачпад и клавиатура по Bluetooth, 1.2)
    /** ОС компьютера: "auto" — угадать по имени, иначе mac / win / linux / tv. */
    var compOs: String get() = s("comp_os", "auto"); set(v) = put("comp_os", v)
    var compSpeed: Float get() = sp.getFloat("comp_speed", 1f); set(v) = put("comp_speed", v)
    var compAccel: Float get() = sp.getFloat("comp_accel", 0.6f); set(v) = put("comp_accel", v)
    var compScroll: Float get() = sp.getFloat("comp_scroll", 1f); set(v) = put("comp_scroll", v)
    var compNatural: Boolean get() = sp.getBoolean("comp_natural", true); set(v) = put("comp_natural", v)
    var compMomentum: Boolean get() = sp.getBoolean("comp_momentum", true); set(v) = put("comp_momentum", v)
    var compLongRight: Boolean get() = sp.getBoolean("comp_long_right", true); set(v) = put("comp_long_right", v)
    var compThreeDrag: Boolean get() = sp.getBoolean("comp_three_drag", false); set(v) = put("comp_three_drag", v)
    /** Свои назначения жестов, для каждой ОС отдельно: "3u=OVERVIEW;4l=BACK". */
    fun compGestures(os: String): String = s("comp_g_$os", "")
    fun setCompGestures(os: String, v: String) = put("comp_g_$os", v)
    var compHintsSeen: Boolean get() = sp.getBoolean("comp_hints_seen", false); set(v) = put("comp_hints_seen", v)
    /** Способ подключения к компьютеру (1.3): "" — сам выбрать (Bluetooth LE, если телефон умеет), "le", "classic". */
    var compLink: String get() = s("comp_link", ""); set(v) = put("comp_link", v)
    /** Последний компьютер: "le:АДРЕС" или "classic:АДРЕС" — к нему подключаемся сами. */
    var compLastHost: String get() = s("comp_last_host", ""); set(v) = put("comp_last_host", v)
    /** Подписки компьютеров на отчёты BLE-мыши (CccStore). */
    var leCcc: String get() = s("le_ccc", ""); set(v) = put("le_ccc", v)
    /** Настоящее имя телефона в Bluetooth, пока он называется «Too-Touch» (BtName); "" — не меняли. */
    var btNameBackup: String get() = s("bt_name_backup", ""); set(v) = put("bt_name_backup", v)

    // ---- Pro и согласие
    /** Последнее известное состояние покупки Pro (проверяется в Play при каждом запуске). */
    var proCached: Boolean get() = sp.getBoolean("pro_cached", false); set(v) = put("pro_cached", v)
    /**
     * Пробный Pro (1.7, сборка play): последний отсчёт на этом телефоне (store.TrialMark). Сама запись о пробном —
     * в отдельном файле trial.xml (его берёт резервная копия); этот файл (tb.xml) в копию не уходит.
     */
    var trialMark: String get() = s("trial_mark", ""); set(v) = put("trial_mark", v)
    /** Сообщение «пробный Pro закончился» уже показано (Pro.markTrialEndSeen). */
    var trialEndSeen: Boolean get() = sp.getBoolean("trial_end_seen", false); set(v) = put("trial_end_seen", v)
    /** Согласие на службу спецвозможностей: версия текста раскрытия и время (0 — не давали). */
    var a11yConsentVer: Int get() = sp.getInt("a11y_consent_ver", 0); set(v) = put("a11y_consent_ver", v)
    var a11yConsentAt: Long get() = sp.getLong("a11y_consent_at", 0L); set(v) = put("a11y_consent_at", v)
    /** Разовые подсказки, показанные уже: набор ключей через запятую. */
    fun has(key: String): Boolean = sp.contains(key)

    fun seen(key: String): Boolean = s("seen", "").split(',').contains(key)
    fun markSeen(key: String) { if (!seen(key)) put("seen", (s("seen", "").split(',').filter { it.isNotEmpty() } + key).joinToString(",")) }

    // ---- обновления
    var autoUpdate: Boolean get() = sp.getBoolean("auto_update", true); set(v) = put("auto_update", v)
    var lastUpdateCheck: Long get() = sp.getLong("upd_check", 0); set(v) = put("upd_check", v)
    var lastUpdateJson: String get() = s("upd_json", ""); set(v) = put("upd_json", v)
    var lastRunVersion: Int get() = sp.getInt("last_run_ver", 0); set(v) = put("last_run_ver", v)

    /** Последний сбой (CrashText). crashNew — ещё не показан: при запуске открываем выбор роли, а не упавшую роль. */
    val crashText: String get() = s("crash_text", "")
    var crashNew: Boolean get() = sp.getBoolean("crash_new", false); set(v) = put("crash_new", v)
    /** Пишется сразу на диск: процесс после этого умирает. */
    fun saveCrashNow(text: String) { sp.edit().putString("crash_text", text).putBoolean("crash_new", true).commit() }
}
