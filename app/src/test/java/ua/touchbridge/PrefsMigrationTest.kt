package ua.touchbridge

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.core.Gest
import ua.touchbridge.core.Prefs

/** SharedPreferences в памяти — без Android. */
class MemPrefs(init: Map<String, Any> = emptyMap()) : SharedPreferences {
    val m = HashMap<String, Any?>(init)
    override fun getAll(): MutableMap<String, *> = HashMap(m)
    override fun getString(k: String, d: String?): String? = m[k] as String? ?: d
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(k: String, d: MutableSet<String>?): MutableSet<String>? = m[k] as MutableSet<String>? ?: d
    override fun getInt(k: String, d: Int): Int = m[k] as Int? ?: d
    override fun getLong(k: String, d: Long): Long = m[k] as Long? ?: d
    override fun getFloat(k: String, d: Float): Float = m[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean): Boolean = m[k] as Boolean? ?: d
    override fun contains(k: String): Boolean = m.containsKey(k)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = Ed()

    private inner class Ed : SharedPreferences.Editor {
        val ch = HashMap<String, Any?>()
        var clr = false
        private fun put(k: String, v: Any?): SharedPreferences.Editor { ch[k] = v; return this }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v)
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v)
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun remove(k: String) = put(k, null)
        override fun clear(): SharedPreferences.Editor { clr = true; return this }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clr) m.clear()
            for ((k, v) in ch) if (v == null) m.remove(k) else m[k] = v
        }
    }
}

/**
 * Prefs без Android. В стабовом android.jar у методов нет тела (ClassFormatError при загрузке ContextWrapper),
 * поэтому Prefs создаётся в обход конструктора (Unsafe.allocateInstance), а поле sp подставляется отражением.
 * Prefs читает и пишет только через sp — этого достаточно для проверки миграций.
 */
object FakeCtx {
    fun prefs(p: SharedPreferences): Prefs {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val u = f.get(null)
        val prefs = u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, Prefs::class.java) as Prefs
        Prefs::class.java.getDeclaredField("sp").apply { isAccessible = true }.set(prefs, p)
        return prefs
    }
}

/** Миграции настроек: обновление с любой старой версии не должно терять плитки, режимы и жесты. */
class PrefsMigrationTest {
    @Test fun freshInstallGetsDefaults() {
        val sp = MemPrefs()
        val p = FakeCtx.prefs(sp)
        p.migrateTiles()
        assertEquals(Act.defaultTiles, p.tiles)
        assertEquals(Act.defaultBottomTiles, p.bottomTiles)
        assertEquals("mouse", p.modePortrait)
        assertEquals("zones", p.modeLandscape)
        assertEquals(true, sp.m["mig_bars"]); assertEquals(true, sp.m["mig_speed"])
        // свежая установка не должна записывать наборы плиток — иначе будущие значения по умолчанию её не коснутся
        assertTrue(sp.m.keys.none { it.startsWith("tiles") })
        for (g in Gest.values()) assertEquals(g.default, p.gesture(g))
    }

    /** 1.0.4: одна панель с режимами и навигацией; «Лента» была включена флагом feed_mode. */
    @Test fun from104SingleBarAndFeedFlag() {
        val sp = MemPrefs(mapOf("tiles" to "voice,mode1,back,home,keyboard,tiktok,vol_up,apps", "feed_mode" to true))
        val p = FakeCtx.prefs(sp)
        p.migrateTiles()
        // наверху остаётся только то, что не переехало вниз; mode1 больше не плитка
        assertEquals(listOf(Act.VOICE, Act.KEYBOARD, Act.APPS), p.tiles)
        assertEquals(Act.defaultBottomTiles, p.bottomTiles)
        assertEquals("feed", p.modePortrait)
    }

    /** 1.0.5: свой нижний набор без «×2» — «×2» встаёт сразу после «Ленты», один раз. */
    @Test fun from105SpeedTileInsertedOnce() {
        val sp = MemPrefs(mapOf("mig_bars" to true, "tiles_bottom" to "back,tiktok,home"))
        val p = FakeCtx.prefs(sp)
        p.migrateTiles(); p.migrateTiles()
        assertEquals(listOf(Act.BACK, Act.TIKTOK, Act.SPEED, Act.HOME), p.bottomTiles)
        // «Ленты» в наборе нет — «×2» в начало (документируем поведение)
        val p2 = FakeCtx.prefs(MemPrefs(mapOf("mig_bars" to true, "tiles_bottom" to "back,home")))
        p2.migrateTiles()
        assertEquals(listOf(Act.SPEED, Act.BACK, Act.HOME), p2.bottomTiles)
        // «×2» уже наверху — вниз не дублируется
        val p3 = FakeCtx.prefs(MemPrefs(mapOf("mig_bars" to true, "tiles" to "speed,voice", "tiles_bottom" to "back")))
        p3.migrateTiles()
        assertEquals(listOf(Act.BACK), p3.bottomTiles)
    }

    /** Мусор и устаревшие id в сохранённых наборах — отбрасываются, повторы схлопываются, не падаем. */
    @Test fun corruptedTileListsAreCleaned() {
        val p = FakeCtx.prefs(MemPrefs(mapOf("tiles" to "voice,,voice,unknown,mode2,click,none,DIM,dim", "tiles_bottom" to "")))
        assertEquals(listOf(Act.VOICE, Act.DIM), p.tiles)
        assertEquals(emptyList<Act>(), p.bottomTiles) // пользователь убрал всё — пусто, а не «по умолчанию»
        p.tiles = listOf(Act.HOME, Act.BACK)
        assertEquals(listOf(Act.HOME, Act.BACK), p.tiles)
    }

    @Test fun legacyModeNamesMapToCurrent() {
        fun mode(vararg kv: Pair<String, Any>) = FakeCtx.prefs(MemPrefs(mapOf(*kv))).modePortrait
        assertEquals("touch", mode("pad_mode" to "finger"))
        assertEquals("feed", mode("pad_mode" to "tiktok"))
        assertEquals("mouse", mode("pad_mode" to "что-то"))
        assertEquals("touch", mode("pad_mode" to "tiktok", "mode_portrait" to "touch")) // новое важнее старого
        assertEquals("zones", FakeCtx.prefs(MemPrefs(mapOf("mode_landscape" to "finger"))).modeLandscape)
        assertEquals("feed", FakeCtx.prefs(MemPrefs(mapOf("mode_landscape" to "feed"))).modeLandscape)
    }

    /** 1.1.8: «по датчику» закрепляется там, где пульт сейчас; выбранное вручную не трогаем; один раз. */
    @Test fun orientationMigration() {
        val a = FakeCtx.prefs(MemPrefs(mapOf("orientation" to "auto", "land_side" to "landscape_rev")))
        a.migrateOrientation(nowLand = true)
        assertEquals("landscape_rev", a.orientation)
        a.orientation = "auto"; a.migrateOrientation(nowLand = false) // второй раз — ничего
        assertEquals("auto", a.orientation)
        val b = FakeCtx.prefs(MemPrefs(mapOf("orientation" to "auto")))
        b.migrateOrientation(nowLand = false)
        assertEquals("portrait", b.orientation)
        val c = FakeCtx.prefs(MemPrefs(mapOf("orientation" to "landscape")))
        c.migrateOrientation(nowLand = false)
        assertEquals("landscape", c.orientation)
    }

    @Test fun gestureStorage() {
        val sp = MemPrefs(mapOf("g_two_tap" to "unknown_act"))
        val p = FakeCtx.prefs(sp)
        assertEquals(Gest.TWO_TAP.default, p.gesture(Gest.TWO_TAP)) // мусор → по умолчанию
        p.setGesture(Gest.THREE_LEFT, Act.SCREENSHOT)
        assertEquals("screenshot", sp.m["g_three_left"])
        assertEquals(Act.SCREENSHOT, p.gesture(Gest.THREE_LEFT))
    }

    /** Номер установки постоянный: от него зависит, узнает ли экран сопряжённый пульт. */
    @Test fun installIdIsStable() {
        val sp = MemPrefs()
        val p = FakeCtx.prefs(sp)
        val a = p.installId; val b = p.installId
        assertEquals(16, a.size)
        assertTrue(a.contentEquals(b))
        assertEquals(32, (sp.m["install_id"] as String).length)
    }
}
