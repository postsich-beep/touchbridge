package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.core.Gest
import ua.touchbridge.pad.Computer
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.ui.FreePro
import ua.touchbridge.ui.FreePro.F
import java.io.File

/** Раскладка Free/Pro (решение 08.12.2026: бесплатно — только мышь): таблица FreePro и то, что из неё следует для движков. */
class FreeProTest {

    /** Бесплатно по решению Алексея 08.12 — только мышь; остальное в Pro. */
    @Test fun decisionIsInTheTable() {
        val free = listOf(F.CURSOR, F.CLICK, F.RIGHT_CLICK, F.ONE_COMPUTER, F.PAD_MOUSE, F.PAD_BACK)
        val pro = listOf(F.SCROLL, F.MEDIA_KEYS, F.BASIC_KEYS, F.GESTURES_34, F.TYPE_TEXT, F.DICTATION, F.MULTI_COMPUTER,
            F.MOMENTUM, F.POINTER_ACCEL, F.GESTURE_SETUP,
            F.PAD_SCREEN, F.PAD_FEED, F.PAD_VOICE, F.PAD_ZONES, F.PAD_TWO_FINGERS, F.PAD_BUTTONS,
            F.PAD_KEYBOARD, F.PAD_TILE_SETUP, F.PAD_ACCEL, F.PAD_GESTURE_SETUP)
        for (f in free) assertFalse("$f должно быть бесплатным", f.pro)
        for (f in pro) assertTrue("$f должно быть в Pro", f.pro)
        for (f in free) assertTrue(FreePro.allowed(f, pro = false))
        for (f in pro) assertFalse(FreePro.allowed(f, pro = false))
    }

    /** Сборка с GitHub (и купленный Pro): Pro.unlocked = true — не блокируется ничего. */
    @Test fun withProNothingIsLocked() {
        for (f in F.values()) assertTrue("$f", FreePro.allowed(f, pro = true))
        for (a in Act.values()) assertTrue("$a", FreePro.actAllowed(a, pro = true))
        for (k in Computer.Key.values()) assertTrue("$k", FreePro.allowed(FreePro.keyFeature(k), pro = true))
        assertEquals(Act.VOICE, FreePro.padGesture(true, Act.VOICE, Act.HOME))
        assertEquals(1.7f, FreePro.compAccel(true, 1.7f), 0f)
        assertEquals(2.5f, FreePro.padAccel(true, 2.5f), 0f)
        assertTrue(FreePro.compMomentum(true, true))
        assertTrue(FreePro.compThreeDrag(true, true))
    }

    /** У каждой роли есть и цельная бесплатная часть, и понятный Pro. */
    @Test fun bothRolesHaveFreeAndPro() {
        for (r in FreePro.Role.values()) {
            val fs = F.values().filter { it.role == r }
            // 08.12: бесплатно — только мышь (у пульта: мышь, «Назад», вид пульта)
            assertTrue("$r: бесплатного мало", fs.count { !it.pro } >= 3)
            assertTrue("$r: Pro пуст", fs.count { it.pro } >= 4)
        }
    }

    /** Пульт без Pro: «Назад» и мышь; остальные кнопки — Pro. Режимы: бесплатна только ② «Мышь». */
    @Test fun remoteActs() {
        val free = Act.values().filter { FreePro.actAllowed(it, pro = false) }.toSet()
        assertEquals(FreePro.FREE_ACTS, free)
        assertTrue(Act.BACK in free)
        for (a in listOf(Act.HOME, Act.VOL_UP, Act.MUTE, Act.SPEED, Act.DIM, Act.APPS, Act.SWIPE_UP, Act.VOICE, Act.KEYBOARD, Act.MODE1, Act.TIKTOK))
            assertFalse("$a должно быть в Pro", FreePro.actAllowed(a, false))
        // свой жест без Pro — стандартный; с Pro — свой
        for (g in Gest.values()) assertEquals(g.default, FreePro.padGesture(false, Act.VOICE, g.default))
        // режимы
        assertEquals("mouse", FreePro.padMode("mouse", false))
        for (m in listOf("touch", "feed", "voice", "zones")) {
            assertEquals("$m без Pro", "mouse", FreePro.padMode(m, false))
            assertEquals("$m с Pro", m, FreePro.padMode(m, true))
        }
    }

    /** Клавиши (08.12): все — Pro; основные (Esc, Enter, Tab, удаление, стрелки) — BASIC_KEYS, остальные — быстрые. */
    @Test fun keys() {
        val free = Computer.Key.values().filter { FreePro.allowed(FreePro.keyFeature(it), false) }.toSet()
        assertEquals(emptySet<Computer.Key>(), free)
        for (k in listOf(Computer.Key.ESC, Computer.Key.ENTER, Computer.Key.TAB, Computer.Key.BACKSPACE, Computer.Key.DELETE,
            Computer.Key.UP, Computer.Key.DOWN, Computer.Key.LEFT, Computer.Key.RIGHT)) assertEquals(F.BASIC_KEYS, FreePro.keyFeature(k))
        for (k in listOf(Computer.Key.COPY, Computer.Key.PASTE, Computer.Key.SCREENSHOT, Computer.Key.NEW_TAB))
            assertEquals(F.SHORTCUTS, FreePro.keyFeature(k))
    }

    /** Тонкие настройки без Pro — стандартные значения, ровно те, что по умолчанию в настройках (Prefs). */
    @Test fun fineSettingsFallBackToPrefsDefaults() {
        val prefs = File(SrcTree.main, "core/Prefs.kt").readText()
        fun def(key: String): Float = Regex("\"$key\",\\s*([0-9.]+)f").find(prefs)!!.groupValues[1].toFloat()
        assertEquals(def("comp_accel"), FreePro.FREE_COMP_ACCEL, 0f)
        assertEquals(def("accel"), FreePro.FREE_PAD_ACCEL, 0f)
        assertEquals(FreePro.FREE_COMP_ACCEL, FreePro.compAccel(false, 1f), 0f)
        assertEquals(FreePro.FREE_PAD_ACCEL, FreePro.padAccel(false, 3f), 0f)
        assertFalse(FreePro.compMomentum(false, true))
        assertFalse(FreePro.compThreeDrag(false, true))
        assertFalse(FreePro.compMomentum(true, false))
    }

    @Test fun status() {
        assertEquals(FreePro.Status.FULL, FreePro.status(unlocked = true, inTrial = false, pending = false))
        assertEquals(FreePro.Status.FULL, FreePro.status(unlocked = true, inTrial = false, pending = true))
        assertEquals(FreePro.Status.TRIAL, FreePro.status(unlocked = true, inTrial = true, pending = false))
        assertEquals(FreePro.Status.TRIAL, FreePro.status(unlocked = true, inTrial = true, pending = true))
        assertEquals(FreePro.Status.PENDING, FreePro.status(unlocked = false, inTrial = false, pending = true))
        assertEquals(FreePro.Status.FREE, FreePro.status(unlocked = false, inTrial = false, pending = false))
        // пробный без включённого Pro не обещаем: проверки идут по Pro.unlocked
        assertEquals(FreePro.Status.FREE, FreePro.status(unlocked = false, inTrial = true, pending = false))
    }

    /** «Курсор такой же плавный, как в Pro»: одно и то же движение пальца даёт тот же путь курсора и те же клики. */
    @Test fun freeCursorIsTheSameAsPro() {
        fun run(pro: Boolean): TrackEngineTest.Out {
            val s = FakeSched()
            val o = TrackEngineTest.Out()
            val e = TrackEngine(s, o).apply {
                this.pro = pro
                accel = FreePro.compAccel(pro, FreePro.FREE_COMP_ACCEL)
                momentum = FreePro.compMomentum(pro, true)
            }
            var t = 0L
            e.down(t, Ptr(0, 50f, 50f))
            for (i in 1..60) {
                t += 8
                s.advance(t)
                // разгон и торможение — чтобы сработало и ускорение
                val x = 50f + 200f * (1 - kotlin.math.cos(Math.PI * i / 60).toFloat()) / 2
                e.move(t, listOf(Ptr(0, x, 50f + i)))
            }
            t += 4; s.advance(t); e.up(t, Ptr(0, 250f, 110f))
            // клик
            t += 400; s.advance(t); e.down(t, Ptr(0, 250f, 110f)); t += 60; s.advance(t); e.up(t, Ptr(0, 250f, 110f))
            s.advance(t + 1000)
            return o
        }
        val free = run(pro = false)
        val pro = run(pro = true)
        assertTrue("курсор двигался", free.mx > 100f)
        assertEquals(pro.mx, free.mx, 0.0001f)
        assertEquals(pro.my, free.my, 0.0001f)
        assertEquals(pro.log, free.log)
    }
}
