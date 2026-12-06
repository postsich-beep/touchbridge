package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.ui.LogoMark
import java.io.File

/** Знак Too-Touch: дуга из точек, бег точек туда-обратно, одинаковый рисунок в приложении и в значке. */
class LogoMarkTest {
    private fun dashes(shift: Float): List<Pair<Float, Float>> {
        val r = ArrayList<Pair<Float, Float>>()
        LogoMark.forEachDash(shift) { a, b -> r.add(a to b) }
        return r
    }

    private fun pt(s: Float): FloatArray = FloatArray(2).also { LogoMark.point(s, it) }

    @Test fun arcEndsAtSquares() {
        val a = pt(0f)
        val b = pt(LogoMark.length)
        // концы дуги — над серединами букв T (середина синей x=15+4.25+10, оранжевой x=57+4.25+10)
        assertEquals(LogoMark.PHONE_X + LogoMark.PITCH + LogoMark.CELL / 2, a[0], 0.01f); assertEquals(44f, a[1], 0.01f)
        assertEquals(LogoMark.SCREEN_X + LogoMark.PITCH + LogoMark.CELL / 2, b[0], 0.01f); assertEquals(44f, b[1], 0.01f)
        assertEquals(61.42f, LogoMark.length, 0.1f)
        // верх дуги — посередине, на высоте ~24.5
        assertEquals(24.5f, pt(LogoMark.length / 2)[1], 0.1f)
    }

    @Test fun lettersAreTwoTOfFiveCells() {
        assertEquals(10, LogoMark.CELLS.size)
        // буквы не налезают друг на друга и помещаются в безопасный круг значка (радиус 45.8 вокруг центра)
        assertTrue(LogoMark.PHONE_X + 2 * LogoMark.PITCH + LogoMark.CELL < LogoMark.SCREEN_X)
        val bottom = LogoMark.T_Y + 2 * LogoMark.PITCH + LogoMark.CELL
        val right = LogoMark.SCREEN_X + 2 * LogoMark.PITCH + LogoMark.CELL
        assertTrue(Math.hypot((50 - LogoMark.PHONE_X).toDouble(), (bottom - 50).toDouble()) < 45.8)
        assertTrue(Math.hypot((right - 50).toDouble(), (bottom - 50).toDouble()) < 45.8)
    }

    @Test fun eightDotsAboveTheSquares() {
        val d = dashes(0f)
        assertEquals(8, d.size)
        assertEquals(0f, d.first().first, 1e-4f)
        for ((a, b) in d) {
            assertTrue(b >= a && b - a <= LogoMark.DASH + 1e-4f)
            for (s in floatArrayOf(a, b)) assertTrue("точка налезает на буквы", pt(s)[1] + LogoMark.DOT / 2 < LogoMark.T_Y)
        }
    }

    @Test fun dotsRunThreeSecondsEachWay() {
        assertEquals(0f, LogoMark.shift(0), 1e-4f)
        assertEquals(17f, LogoMark.shift(1500), 1e-3f)
        assertEquals(34f, LogoMark.shift(3000), 1e-3f)
        assertEquals(17f, LogoMark.shift(4500), 1e-3f)
        assertEquals(0f, LogoMark.shift(6000), 1e-3f)
        assertEquals(LogoMark.shift(1234), LogoMark.shift(1234 + 6000L * 7), 1e-3f)
        // крайние положения дают тот же рисунок — без скачка, когда бег разворачивается
        val a = dashes(0f)
        val b = dashes(LogoMark.TRAVEL)
        assertEquals(a.size, b.size)
        for (i in a.indices) { assertEquals(a[i].first, b[i].first, 1e-3f); assertEquals(a[i].second, b[i].second, 1e-3f) }
        // по пути точек не меньше 7 и не больше 9 (входят у одного квадрата, уходят у другого)
        for (ms in 0L..6000L step 50) assertTrue(dashes(LogoMark.shift(ms)).size in 7..9)
    }

    /** Значок приложения (tools/logo.py) нарисован теми же точками, что и знак в приложении. */
    @Test fun launcherIconMatches() {
        val xml = File(SrcTree.root, "app/src/main/res/drawable/ic_launcher_foreground.xml").readText()
        val path = Regex("""pathData="(M[^"]+)" android:strokeColor""").find(xml)!!.groupValues[1]
        val nums = Regex("""-?\d+(?:\.\d+)?""").findAll(path).map { it.value.toFloat() }.toList()
        val d = dashes(0f)
        assertEquals(d.size * 4, nums.size)
        for ((i, dash) in d.withIndex()) {
            val a = pt(dash.first)
            val b = pt(dash.second)
            assertEquals(a[0], nums[i * 4], 0.05f); assertEquals(a[1], nums[i * 4 + 1], 0.05f)
            assertEquals(b[0], nums[i * 4 + 2], 0.05f); assertEquals(b[1], nums[i * 4 + 3], 0.05f)
        }
    }
}
