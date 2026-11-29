package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Ptr
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Приёмочные проверки версии 1.1 — ожидания Алексея и консилиума 29.11.2026:
 * (1) в «Ленте» любой свайп вверх — следующее видео, ровно одно; (2) короткий мазок двумя пальцами уже
 * листает — по вертикали и по горизонтали, без ложного долгого нажатия и без сдвига курсора.
 * Пульт 360×450 dp, отсчёты сенсора каждые 8 мс.
 */
class AcceptanceTest {
    private class Rig(mode: Int) {
        val s = FakeSched()
        val r = Rec()
        val e = GestureEngine(s, r).apply { this.mode = mode }
        fun at(t: Long) = s.advance(t)
    }

    /**
     * Один палец: из (x0, y0) на (dx, dy) за dur мс равномерно, потом отпустить.
     */
    private fun swipe1(g: Rig, t0: Long, x0: Float, y0: Float, dx: Float, dy: Float, dur: Long) {
        g.at(t0); g.e.onDown(t0, x0, y0)
        var t = t0 + 8
        while (t < t0 + dur) {
            val k = (t - t0).toFloat() / dur
            g.at(t); g.e.onMove(t, listOf(Ptr(0, x0 + dx * k, y0 + dy * k)))
            t += 8
        }
        val te = t0 + dur
        g.at(te); g.e.onMove(te, listOf(Ptr(0, x0 + dx, y0 + dy)))
        g.e.onUp(te, x0 + dx, y0 + dy)
        g.at(te + 2000)
    }

    /**
     * Два пальца: оба ведут один и тот же путь (dx, dy) за dur мс; второй ложится на gap мс позже
     * (в той же точке пути, на 40 dp правее), оба поднимаются в конце.
     */
    private fun swipe2(g: Rig, t0: Long, dx: Float, dy: Float, dur: Long, gap: Long, x0: Float = 160f, y0: Float = 225f) {
        fun p(t: Long): Pair<Float, Float> { val k = ((t - t0).toFloat() / dur).coerceIn(0f, 1f); return (x0 + dx * k) to (y0 + dy * k) }
        g.at(t0); g.e.onDown(t0, x0, y0)
        var two = false
        var t = t0 + 8
        while (t <= t0 + dur) {
            val (x, y) = p(t)
            if (!two && t - t0 >= gap) {
                two = true
                g.at(t0 + gap); g.e.onPointerDown(t0 + gap, listOf(Ptr(0, p(t0 + gap).first, p(t0 + gap).second), Ptr(1, p(t0 + gap).first + 40f, p(t0 + gap).second)))
            }
            g.at(t)
            g.e.onMove(t, if (two) listOf(Ptr(0, x, y), Ptr(1, x + 40f, y)) else listOf(Ptr(0, x, y)))
            t += 8
        }
        val te = t0 + dur
        if (!two) { g.at(t0 + gap); g.e.onPointerDown(te, listOf(Ptr(0, x0 + dx, y0 + dy), Ptr(1, x0 + dx + 40f, y0 + dy))) }
        g.at(te)
        g.e.onMove(te, listOf(Ptr(0, x0 + dx, y0 + dy), Ptr(1, x0 + dx + 40f, y0 + dy)))
        g.e.onPointerUp(te, listOf(Ptr(0, x0 + dx, y0 + dy)))
        g.e.onUp(te + 5, x0 + dx, y0 + dy)
        g.at(te + 2000)
    }

    private val starts = listOf(180f to 225f, 30f to 225f, 330f to 225f)

    // 1. Лента: любой свайп вверх — ровно одно «следующее видео»
    @Test fun feedAnyUpSwipeIsExactlyOneNext() {
        val bad = ArrayList<String>()
        var n = 0
        for (len in listOf(6f, 10f, 15f, 25f, 50f, 120f)) for (dur in listOf(80L, 900L)) for ((x, y) in starts) for (deg in listOf(0, 25, 40)) {
            // ползти 6 dp почти секунду — это удержание (×2), а не свайп: палец так «стоит»
            if (len < 8f && dur > 400) continue
            n++
            val g = Rig(GestureEngine.MODE_FEED)
            val a = Math.toRadians(deg.toDouble())
            swipe1(g, 0, x, y, (len * sin(a)).toFloat(), (-len * cos(a)).toFloat(), dur)
            val ev = g.r.events()
            // ×2 мог на миг включиться при медленном старте — тогда он отменён, а не «отпущен»
            val ok = ev.count { it.startsWith("step") } == 1 && "step1" in ev && "a0:0" !in ev && "a2:5" !in ev
            if (!ok) bad.add("${len.roundToInt()}dp/${dur}мс/$deg°/x=${x.roundToInt()}: $ev")
        }
        assertTrue("не одно «следующее видео» в ${bad.size} из $n: ${bad.take(8)}", bad.isEmpty())
    }

    // 2. Короткий и длинный свайп дают одно и то же — готовый шаг на экране
    @Test fun feedShortAndLongSwipeAreTheSameStep() {
        val a = Rig(GestureEngine.MODE_FEED); swipe1(a, 0, 180f, 225f, 0f, -6f, 80)
        val b = Rig(GestureEngine.MODE_FEED); swipe1(b, 0, 180f, 225f, 0f, -120f, 80)
        assertEquals(listOf("step1"), a.r.events())
        assertEquals(a.r.events(), b.r.events())
    }

    // 3. Тап — пауза, два тапа — лайк
    @Test fun feedTapAndDoubleTap() {
        val g = Rig(GestureEngine.MODE_FEED)
        swipe1(g, 0, 180f, 225f, 2f, -2f, 150)
        assertEquals(listOf("a0:0", "a2:0"), g.r.events())
        g.r.log.clear()
        swipe1(g, 3000, 180f, 225f, 1f, 2f, 120)
        g.at(3270); swipe1(g, 3270, 182f, 225f, -2f, 1f, 120)
        assertEquals(listOf("a0:0", "a2:0", "a0:0", "a2:0"), g.r.events())
    }

    // 4. Палец стоит — ×2 до отпускания, дрожание не срывает
    @Test fun feedHoldSurvivesJitter() {
        val g = Rig(GestureEngine.MODE_FEED)
        g.at(0); g.e.onDown(0, 100f, 200f)
        var t = 8L
        while (t < 3000) {
            val j = if ((t / 8) % 2 == 0L) 2f else -2f
            g.at(t); g.e.onMove(t, listOf(Ptr(0, 100f + j, 200f - j))); t += 8
        }
        g.at(3000); g.e.onUp(3000, 100f, 200f)
        assertEquals(listOf("a0:5", "a2:5"), g.r.events())
    }

    // 5. Дуга: сначала вбок, потом вверх — всё равно следующее видео
    @Test fun feedArcStillGoesUp() {
        val g = Rig(GestureEngine.MODE_FEED)
        g.at(0); g.e.onDown(0, 150f, 300f)
        for (i in 1..7) { g.at(i * 8L); g.e.onMove(i * 8L, listOf(Ptr(0, 150f + i * 2f, 300f))) }
        for (i in 1..10) { g.at(56 + i * 8L); g.e.onMove(56 + i * 8L, listOf(Ptr(0, 164f, 300f - i * 8f))) }
        g.at(150); g.e.onUp(150, 164f, 220f)
        assertEquals(listOf("step1"), g.r.events())
    }

    // 6. Вниз — предыдущее; явно вбок — профиль / назад; вверх под 40° вбок не уходит
    @Test fun feedDownAndSideways() {
        for (len in listOf(10f, 25f, 120f)) for (dur in listOf(80L, 900L)) {
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 200f, 0f, len, dur)
            assertTrue("вниз $len/$dur: ${g.r.events()}", g.r.events().count { it.startsWith("step") } == 1 && "step2" in g.r.events())
        }
        for (deg in listOf(0, 15, 25)) for (sign in listOf(-1f, 1f)) {
            val a = Math.toRadians(deg.toDouble())
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 225f, sign * 60f * cos(a).toFloat(), -60f * sin(a).toFloat(), 150)
            assertEquals("вбок $deg° $sign", listOf(if (sign < 0) "step3" else "step4"), g.r.events())
        }
        for (sign in listOf(-1f, 1f)) {
            val a = Math.toRadians(40.0)
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 300f, sign * 80f * sin(a).toFloat(), -80f * cos(a).toFloat(), 150)
            assertEquals(listOf("step1"), g.r.events())
        }
    }

    private val dirs = listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)

    private fun twoMatrix(check: (len: Float, dur: Long, gap: Long, dx: Float, dy: Float, g: Rig) -> String?): List<String> {
        val bad = ArrayList<String>()
        for (len in listOf(8f, 15f, 25f, 40f, 80f)) for (dur in listOf(60L, 120L, 300L)) for (gap in listOf(0L, 30L, 80L, 150L)) {
            if (gap >= dur) continue
            for ((ux, uy) in dirs) {
                val g = Rig(GestureEngine.MODE_MOUSE)
                swipe2(g, 0, ux * len, uy * len, dur, gap)
                check(len, dur, gap, ux * len, uy * len, g)?.let { bad.add("${len.roundToInt()}dp/${dur}мс/gap$gap/(${ux.roundToInt()},${uy.roundToInt()}): $it") }
            }
        }
        return bad
    }

    // 7. Мазок двумя пальцами всегда листает (или «назад/вперёд») и никогда не нажимает
    @Test fun mouseTwoFingerStrokeAlwaysScrollsNeverPresses() {
        val bad = twoMatrix { _, _, _, _, _, g ->
            val ev = g.r.events()
            val acted = ev.any { it == "scrollStart" || it == "flick" || it == "two_right" || it == "two_left" }
            val pressed = ev.any { it == "two_tap" || it == "click" || it == "long" }
            if (!acted || pressed) ev.toString() else null
        }
        assertTrue("${bad.size}: ${bad.take(8)}", bad.isEmpty())
    }

    // 8. Курсор после жеста двумя пальцами — там же, где был
    @Test fun mouseTwoFingerStrokeLeavesCursorInPlace() {
        val bad = twoMatrix { _, _, _, _, _, g -> if (abs(g.r.moved) > 0.01f || abs(g.r.movedY) > 0.01f) "курсор ${g.r.moved},${g.r.movedY}" else null }
        assertTrue("${bad.size}: ${bad.take(8)}", bad.isEmpty())
    }

    // 9. Если второй палец опоздал не больше чем на 80 мс, в прокрутку идёт не меньше 80 % пути
    @Test fun mouseTwoFingerStrokeDeliversThePath() {
        val bad = twoMatrix { len, _, gap, dx, dy, g ->
            if (gap > 80) return@twoMatrix null
            val ev = g.r.events()
            if (dx != 0f && ("two_right" in ev || "two_left" in ev)) return@twoMatrix null   // вбок мазком — «назад/вперёд»
            val got = abs(if (dx != 0f) g.r.scrolledX else g.r.scrolled) + abs(g.r.flicked)
            if (got < 0.8f * len) "передано ${"%.1f".format(got)} из $len" else null
        }
        assertTrue("${bad.size}: ${bad.take(8)}", bad.isEmpty())
    }

    // 10. Тап двумя пальцами — только если пальцы почти не сдвинулись
    @Test fun twoFingerTapOnlyWhenStill() {
        val g = Rig(GestureEngine.MODE_MOUSE)
        swipe2(g, 0, 2f, -2f, 200, 20)
        assertEquals(listOf("two_tap"), g.r.events())
        val h = Rig(GestureEngine.MODE_MOUSE)
        swipe2(h, 0, 0f, -4.6f, 200, 20)
        assertTrue(h.r.events().toString(), "two_tap" !in h.r.events())
    }

    // 11. Один палец остался лежать — следующий мазок вторым снова листает
    @Test fun secondStrokeWithOneFingerResting() {
        val g = Rig(GestureEngine.MODE_MOUSE)
        g.at(0); g.e.onDown(0, 160f, 300f)
        g.at(10); g.e.onPointerDown(10, listOf(Ptr(0, 160f, 300f), Ptr(1, 200f, 300f)))
        for (i in 1..15) { g.at(10 + i * 8L); g.e.onMove(10 + i * 8L, listOf(Ptr(0, 160f, 300f - i * 4f), Ptr(1, 200f, 300f - i * 4f))) }
        g.at(140); g.e.onPointerUp(140, listOf(Ptr(0, 160f, 240f)))
        g.r.log.clear(); g.r.scrolled = 0f; g.r.flicked = 0f
        g.at(400); g.e.onPointerDown(400, listOf(Ptr(0, 160f, 240f), Ptr(1, 200f, 240f)))
        for (i in 1..10) { g.at(400 + i * 8L); g.e.onMove(400 + i * 8L, listOf(Ptr(0, 160f, 240f - i * 4f), Ptr(1, 200f, 240f - i * 4f))) }
        g.at(490); g.e.onPointerUp(490, listOf(Ptr(0, 160f, 200f))); g.e.onUp(500, 160f, 200f)
        val ev = g.r.events()
        assertTrue(ev.toString(), "scrollStart" in ev || "flick" in ev)
        assertEquals(40f, abs(g.r.scrolled) + abs(g.r.flicked), 1f)
    }

    // 12. ①: второй палец в первые 0,15 с — касание отменяется, даже если первый уже ехал
    @Test fun touchEarlySecondFingerCancels() {
        for (pre in listOf(5f, 15f, 40f)) for (gap in listOf(40L, 100L, 150L)) {
            val g = Rig(GestureEngine.MODE_TOUCH)
            g.at(0); g.e.onDown(0, 160f, 300f)
            val steps = (gap / 8).toInt().coerceAtLeast(1)
            for (i in 1..steps) { val t = i * 8L; g.at(t); g.e.onMove(t, listOf(Ptr(0, 160f, 300f - pre * i / steps))) }
            g.at(gap); g.e.onPointerDown(gap, listOf(Ptr(0, 160f, 300f - pre), Ptr(1, 200f, 300f - pre)))
            val ev = g.r.events()
            assertTrue("$pre dp, $gap мс: $ev", "direct3" in ev && "direct2" !in ev)
        }
    }

    // ---- 1.1.8 (29.11.2026, вечер): ③ вбок работает, и после него вверх-вниз снова листают

    // 13. Вбок с обычным для большого пальца уводом вверх или вниз (до 35°) — ровно один шаг вбок
    @Test fun feedSidewaysWithThumbDriftIsSideways() {
        val bad = ArrayList<String>()
        var n = 0
        for (len in listOf(10f, 16f, 25f, 60f, 140f)) for (dur in listOf(70L, 250L, 900L)) for ((x, y) in starts)
            for (deg in listOf(0, 10, 20, 30, 35)) for (sign in listOf(-1f, 1f)) for (vs in listOf(-1f, 1f)) {
                // медленно сдвинуть на 10 dp за секунду — это удержание (×2) с дрожью, а не мазок
                if (len < 16f && dur > 400) continue
                n++
                val g = Rig(GestureEngine.MODE_FEED)
                val a = Math.toRadians(deg.toDouble())
                swipe1(g, 0, x, y, sign * len * cos(a).toFloat(), vs * len * sin(a).toFloat(), dur)
                val ev = g.r.events()
                val want = if (sign < 0) "step3" else "step4"
                val ok = ev.count { it.startsWith("step") } == 1 && want in ev && "a0:0" !in ev && "a2:5" !in ev
                if (!ok) bad.add("${len.roundToInt()}dp/${dur}мс/$deg°/${if (sign < 0) "влево" else "вправо"}/${if (vs < 0) "вверх" else "вниз"}/x=${x.roundToInt()}: $ev")
            }
        assertTrue("вбок не сработал в ${bad.size} из $n: ${bad.take(8)}", bad.isEmpty())
    }

    // 14. Вбок по дуге большого пальца (касательная сначала вбок, потом под 45°) — тоже вбок
    @Test fun feedSidewaysThumbArc() {
        for (sign in listOf(-1f, 1f)) for (bend in listOf(-1f, 1f)) for (dur in listOf(90L, 300L)) {
            val g = Rig(GestureEngine.MODE_FEED)
            val r = 80f
            g.at(0); g.e.onDown(0, 180f, 225f)
            var t = 8L
            while (t <= dur) {
                val th = Math.toRadians(45.0 * t / dur)
                val x = 180f + sign * r * sin(th).toFloat()
                val y = 225f + bend * r * (1 - cos(th)).toFloat()
                g.at(t); g.e.onMove(t, listOf(Ptr(0, x, y))); t += 8
            }
            g.at(dur + 5); g.e.onUp(dur + 5, 180f + sign * r * 0.707f, 225f + bend * r * 0.293f)
            assertEquals("дуга $sign/$bend/$dur", listOf(if (sign < 0) "step3" else "step4"), g.r.events())
        }
    }

    // 15. Вбок, вверх, вправо, вниз, вверх подряд — каждый своим шагом, ничего не залипает
    @Test fun feedSideThenUpDownKeepWorking() {
        val g = Rig(GestureEngine.MODE_FEED)
        var t = 0L
        val moves = listOf(-70f to -14f, 0f to -50f, 70f to 10f, 4f to 40f, -6f to -12f, 30f to -4f, 0f to -9f)
        for ((dx, dy) in moves) { swipe1(g, t, 180f, 225f, dx, dy, 140); t += 140 + 2000 }
        assertEquals(listOf("step3", "step1", "step4", "step2", "step1", "step4", "step1"), g.r.events())
        // и быстро, с паузой 120 мс между касаниями
        val q = Rig(GestureEngine.MODE_FEED)
        t = 0L
        for ((dx, dy) in moves) {
            q.at(t); q.e.onDown(t, 180f, 225f)
            for (i in 1..10) { q.at(t + i * 8L); q.e.onMove(t + i * 8L, listOf(Ptr(0, 180f + dx * i / 10f, 225f + dy * i / 10f))) }
            q.at(t + 85); q.e.onUp(t + 85, 180f + dx, 225f + dy)
            t += 85 + 120
        }
        q.at(t + 2000)
        assertEquals(g.r.events(), q.r.events())
    }

    // 16. Вверх даже сильно наискосок (до 50° от вертикали) — следующее видео; совсем полого — уже вбок
    @Test fun feedSteepDiagonalStillNext() {
        for (deg in listOf(45, 50)) for (sign in listOf(-1f, 1f)) {
            val a = Math.toRadians(deg.toDouble())
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 300f, sign * 60f * sin(a).toFloat(), -60f * cos(a).toFloat(), 150)
            assertEquals("$deg° $sign", listOf("step1"), g.r.events())
        }
        for (deg in listOf(60, 70)) for (sign in listOf(-1f, 1f)) {
            val a = Math.toRadians(deg.toDouble())
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 300f, sign * 60f * sin(a).toFloat(), -60f * cos(a).toFloat(), 150)
            assertEquals("$deg° $sign", listOf(if (sign < 0) "step3" else "step4"), g.r.events())
        }
    }

    // 17. Дрожь вбок на пару миллиметров — пауза (тап), не профиль
    @Test fun feedTinySideJitterIsATap() {
        for (dx in listOf(-6f, -4f, 4f, 6f)) {
            val g = Rig(GestureEngine.MODE_FEED); swipe1(g, 0, 180f, 225f, dx, 1f, 120)
            assertEquals("$dx", listOf("a0:0", "a2:0"), g.r.events())
        }
    }
}
