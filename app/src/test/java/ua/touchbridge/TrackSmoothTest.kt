package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.HidPace
import ua.touchbridge.pad.Ptr
import ua.touchbridge.pad.TrackEngine
import ua.touchbridge.pad.TrackOut
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Курсор на компьютере без рывков (1.2): весь путь «палец → TrackEngine → HidPace → отчёты по 8 мс».
 * Палец моделируется как на настоящем телефоне: точки касания каждые 4 мс с дрожанием, а приходят они
 * пачками раз в кадр (16,7 мс), иногда с опозданием на кадр (подтормаживание интерфейса).
 */
class TrackSmoothTest {
    private class Rig(pro: Boolean, accel: Float = 0.6f) {
        val sched = FakeSched()
        val pace = HidPace()
        val reports = ArrayList<Pair<Long, IntArray>>()
        var moved = 0f
        val out = object : TrackOut {
            override fun move(dx: Float, dy: Float) { pace.add(dx, dy) }
            override fun moveSpan(t0: Long, t1: Long, dx: Float, dy: Float) { pace.add(t0, t1, dx, dy) }
            override fun button(b: Int, down: Boolean) {}
            override fun scroll(wx: Float, wy: Float) {}
            override fun zoom(step: Int) {}
            override fun swipe(fingers: Int, dir: Int) {}
            override fun tap(fingers: Int) {}
        }
        val eng = TrackEngine(sched, out).apply { this.pro = pro; this.accel = accel }

        /** Отчёты каждые 8 мс до момента t. */
        var nextTick = 0L
        fun ticksUntil(t: Long) {
            while (nextTick <= t) {
                pace.take(nextTick)?.let { reports.add(nextTick to it) }
                nextTick += pace.tickMs
            }
        }
    }

    /**
     * Ведём палец по прямой со скоростью v dp/мс в течение ms; noise — дрожание касания (dp);
     * lateEvery — каждый N-й кадр приходит на кадр позже (0 — никогда).
     */
    private fun stroke(r: Rig, v: Float, ms: Long, noise: Float, lateEvery: Int = 0, seed: Long = 1): Long {
        val rnd = Random(seed)
        val t0 = 1000L
        r.nextTick = t0
        r.eng.down(t0, Ptr(0, 100f, 300f))
        val samples = ArrayList<Pair<Long, Float>>()
        var t = t0
        while (t < t0 + ms) { t += 4; samples.add(t to (100f + v * (t - t0))) }
        var frame = t0
        var i = 0
        var frameNo = 0
        val pending = ArrayList<Pair<Long, Float>>()
        while (i < samples.size || pending.isNotEmpty()) {
            frame += 17
            frameNo++
            while (i < samples.size && samples[i].first <= frame) pending.add(samples[i++])
            r.ticksUntil(frame)
            r.sched.advance(frame)
            if (lateEvery > 0 && frameNo % lateEvery == 0 && i < samples.size) continue // кадр опоздал
            for ((ts, x) in pending) {
                val jx = (rnd.nextGaussian() * noise).toFloat()
                val jy = (rnd.nextGaussian() * noise).toFloat()
                r.eng.move(ts, listOf(Ptr(0, x + jx, 300f + jy)))
            }
            pending.clear()
        }
        val end = samples.last().first
        r.eng.up(end + 2, Ptr(0, samples.last().second, 300f))
        r.ticksUntil(end + 200)
        return end
    }

    private fun steady(r: Rig, from: Long, to: Long): List<Int> =
        r.reports.filter { it.first in from..to }.map { it.second[0] }

    private fun cv(xs: List<Int>): Float {
        val m = xs.average()
        val sd = sqrt(xs.map { (it - m) * (it - m) }.average())
        return (sd / m).toFloat()
    }

    @Test fun steadyStrokeGivesEvenReports() {
        val r = Rig(pro = true)
        stroke(r, 0.3f, 600, noise = 0.15f)
        // середина движения: отчёт каждые 8 мс, без пропусков, ровного размера
        val mid = steady(r, 1200, 1500)
        assertTrue("отчётов мало: ${mid.size}", mid.size >= 35)
        assertTrue("ход назад: $mid", mid.all { it > 0 })
        assertTrue("неровно: CV=${cv(mid)} $mid", cv(mid) < 0.25f)
    }

    @Test fun lateFramesDoNotJerk() {
        val r = Rig(pro = true)
        stroke(r, 0.3f, 800, noise = 0.15f, lateEvery = 7, seed = 3)
        val mid = steady(r, 1200, 1700)
        assertTrue("ход назад: $mid", mid.all { it > 0 })
        val med = mid.sorted()[mid.size / 2]
        assertTrue("рывок: ${mid.maxOrNull()} при медиане $med — $mid", mid.maxOrNull()!! <= med * 2 + 1)
        assertTrue("неровно: CV=${cv(mid)}", cv(mid) < 0.35f)
    }

    @Test fun slowPreciseMoveHasNoJitterBack() {
        val r = Rig(pro = false)
        stroke(r, 0.03f, 1500, noise = 0.25f, seed = 5)
        val xs = r.reports.map { it.second[0] }
        assertTrue("курсор дёргается назад: $xs", xs.count { it < 0 } == 0)
        val ys = r.reports.sumOf { abs(it.second[1]) }
        assertTrue("дрожание вбок: $ys px", ys <= 3)
    }

    @Test fun startHasNoJump() {
        val r = Rig(pro = true)
        stroke(r, 0.3f, 400, noise = 0.1f)
        val first = r.reports.take(6).map { it.second[0] }
        val med = steady(r, 1150, 1350).sorted().let { it[it.size / 2] }
        assertTrue("скачок на старте: $first при обычном шаге $med", first.all { it <= med * 2 + 2 })
    }

    @Test fun nothingIsLost() {
        val r = Rig(pro = true)
        r.eng.accel = 0f
        stroke(r, 0.3f, 500, noise = 0f)
        val total = r.reports.sumOf { it.second[0] }
        val expect = 0.3f * 500 * r.eng.baseGain
        assertEquals(expect, total.toFloat(), expect * 0.06f)
    }

    @Test fun paceSpreadsBatchEvenly() {
        val p = HidPace(tickMs = 8, delayMs = 20)
        // кадр принёс сразу 4 точки по 10 px за последние 16 мс
        for (i in 0 until 4) p.add(84L + i * 4, 88L + i * 4, 10f, 0f)
        val got = (100L..140L step 8).mapNotNull { p.take(it)?.get(0) }
        assertEquals(40, got.sum())
        assertTrue("разложено по нескольким отчётам: $got", got.size >= 2 && got.maxOrNull()!! <= 25)
    }

    @Test fun paceDrainBeforeClick() {
        val p = HidPace()
        p.add(1000, 1040, 30f, 0f)
        val d = p.drain(1001)
        assertEquals(30, d.sumOf { it[0] })
        assertTrue(!p.pending)
    }

    @Test fun paceNeverSendsEmptyReports() {
        val p = HidPace()
        p.add(0.2f, 0.2f)
        assertEquals(null, p.take(10))
        p.add(0.4f, 0f)
        assertEquals(1, p.take(20)!![0])
    }
}
