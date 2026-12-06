package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.HidPace

/**
 * Задержка курсора (1.6): буфер HidPace подстраивается под то, как быстро доходят касания. Касания идут сразу
 * (requestUnbufferedDispatch) — буфер сжимается до 6–8 мс; пачками раз в кадр — остаётся большим, без рывков.
 */
class LatencyTest {
    /** Палец идёт ровно: точка каждые [stepMs], доходит до нас через [lag] мс (функция от номера точки). */
    private fun run(p: HidPace, ms: Long, stepMs: Long, dxPerPoint: Float, lag: (Int) -> Long): List<Pair<Long, Int>> {
        data class Pt(val t0: Long, val t1: Long, val arrive: Long)
        val pts = ArrayList<Pt>()
        var t = 1000L
        var i = 0
        while (t < 1000L + ms) { pts.add(Pt(t, t + stepMs, t + stepMs + lag(i))); t += stepMs; i++ }
        val out = ArrayList<Pair<Long, Int>>()
        var next = 0
        var now = 1000L
        val end = 1000L + ms + 200L
        while (now <= end) {
            // всё, что дошло к этому моменту, — в буфер (в порядке прихода)
            while (next < pts.size && pts[next].arrive <= now) { val q = pts[next++]; p.add(q.t0, q.t1, dxPerPoint, 0f, q.arrive) }
            p.take(now)?.let { out.add(now to it[0]) }
            now += p.tickMs
        }
        return out
    }

    @Test fun bufferShrinksWhenTouchesArriveAtOnce() {
        val p = HidPace(tickMs = 8, delayMs = 20, adaptive = true)
        val r = run(p, 600, 4, 1f) { 2L }
        assertTrue("буфер должен сжаться: ${p.delayNow} мс", p.delayNow <= 8L)
        assertEquals("ничего не потеряно", 150, r.sumOf { it.second })
    }

    @Test fun bufferStaysLargeForBatchedFrames() {
        val p = HidPace(tickMs = 8, delayMs = 20, adaptive = true)
        // пачка раз в 16 мс: первая точка пачки опаздывает на 14 мс, последняя — на 2
        run(p, 600, 4, 1f) { i -> 14L - (i % 4) * 4L }
        assertTrue("пачки — буфер не меньше 14 мс: ${p.delayNow}", p.delayNow >= 14L)
    }

    @Test fun fixedBufferUnchangedWithoutAdaptive() {
        val p = HidPace(tickMs = 8, delayMs = 20)
        run(p, 300, 4, 1f) { 2L }
        assertEquals(20L, p.delayNow)
    }

    @Test fun firstReportComesSoonAfterTouch() {
        val p = HidPace(tickMs = 8, delayMs = 20, adaptive = true)
        // разогрев: буфер успел подстроиться под касания без пачек
        run(p, 400, 4, 1f) { 2L }
        p.reset()
        // новый мазок: точка в момент 5000–5004, дошла в 5006; отчёты каждые 8 мс
        p.add(5000, 5004, 3f, 0f, 5006)
        var first = -1L
        var t = 5000L
        while (t < 5100L && first < 0) { if (p.take(t) != null) first = t; t += 8 }
        assertTrue("первый отчёт через ${first - 5004} мс после касания", first in 5004L..5020L)
    }

    @Test fun adaptiveStrokeIsEven() {
        val p = HidPace(tickMs = 8, delayMs = 20, adaptive = true)
        val r = run(p, 800, 4, 1f) { i -> if (i % 9 == 0) 5L else 2L }
        // середина мазка: отчёты ровные, без пропусков и рывков
        val mid = r.filter { it.first in 1300L..1700L }.map { it.second }
        assertTrue("отчётов мало: ${mid.size}", mid.size >= 45)
        assertTrue("неровно: $mid", mid.all { it in 1..3 })
    }
}
