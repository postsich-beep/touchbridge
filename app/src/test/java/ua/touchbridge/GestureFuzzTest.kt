package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.GestureLog
import ua.touchbridge.pad.Ptr
import java.util.Random

/**
 * Случайные последовательности касаний в рамках того, что присылает Android (палец лёг, ещё пальцы,
 * движения, пальцы поднимаются, иногда отмена). Свойства: движок не падает, после того как все пальцы
 * подняты и вышли все таймеры, он в покое и молчит; у каждого начатого касания или прокрутки на экране
 * есть ровно один конец — иначе на экране «залип» бы палец.
 */
class GestureFuzzTest {
    private fun run(mode: Int, seed: Long, n: Int): List<String> {
        val rnd = Random(seed)
        val bad = ArrayList<String>()
        for (k in 0 until n) {
            val s = FakeSched()
            val r = Rec()
            val e = GestureEngine(s, r).apply { this.mode = mode; threeFingers = rnd.nextBoolean(); panHorizontal = rnd.nextBoolean() }
            var t = 0L
            val ptrs = LinkedHashMap<Int, FloatArray>()
            var nextId = 0
            fun list() = ptrs.map { (id, p) -> Ptr(id, p[0], p[1]) }
            try {
                val x0 = rnd.nextFloat() * 360f; val y0 = rnd.nextFloat() * 450f
                ptrs[nextId++] = floatArrayOf(x0, y0)
                e.onDown(t, x0, y0)
                var cancelled = false
                repeat(5 + rnd.nextInt(50)) {
                    if (cancelled) return@repeat
                    t += rnd.nextInt(if (rnd.nextInt(10) == 0) 600 else 40).toLong()
                    s.advance(t)
                    when (rnd.nextInt(12)) {
                        0 -> if (ptrs.size < 4) { ptrs[nextId++] = floatArrayOf(rnd.nextFloat() * 360f, rnd.nextFloat() * 450f); e.onPointerDown(t, list()) }
                        1 -> if (ptrs.size > 1) { ptrs.remove(ptrs.keys.elementAt(rnd.nextInt(ptrs.size))); e.onPointerUp(t, list()) }
                        2 -> if (rnd.nextInt(8) == 0) { e.onCancel(); cancelled = true }
                        else -> {
                            val big = rnd.nextInt(4) == 0
                            for (p in ptrs.values) { p[0] += (rnd.nextFloat() - 0.5f) * (if (big) 60f else 8f); p[1] += (rnd.nextFloat() - 0.5f) * (if (big) 60f else 8f) }
                            e.onMove(t, list())
                        }
                    }
                }
                if (!cancelled) {
                    while (ptrs.size > 1) { t += 5; s.advance(t); ptrs.remove(ptrs.keys.last()); e.onPointerUp(t, list()) }
                    t += 5; s.advance(t)
                    val p = ptrs.values.first()
                    e.onUp(t, p[0], p[1])
                }
                s.advance(t + 2000)
                val before = r.log.size
                s.advance(t + 10_000)
                fun c(x: String) = r.log.count { it == x }
                val problems = ArrayList<String>()
                if (!e.isIdle) problems.add("не в покое")
                if (r.log.size != before) problems.add("говорит после конца")
                if (c("scrollStart") != c("scrollEnd")) problems.add("прокрутка ${c("scrollStart")}/${c("scrollEnd")}")
                if (c("dragStart") != c("dragEnd")) problems.add("перетаскивание")
                if (c("direct0") != c("direct2") + c("direct3")) problems.add("касание ${c("direct0")}/${c("direct2")}+${c("direct3")}")
                if (c("a0:5") != c("a2:5") + c("a3:5")) problems.add("×2 не отпущен")
                if (c("a0:0") != c("a2:0")) problems.add("тап")
                if (r.log.count { it.startsWith("step") } > 1 + r.log.count { it == "begin" }) problems.add("лишние шаги")
                if (problems.isNotEmpty()) bad.add("seed=$seed #$k: $problems")
            } catch (x: Throwable) {
                bad.add("seed=$seed #$k: исключение $x")
            }
        }
        return bad
    }

    @Test fun mouse() { val b = run(GestureEngine.MODE_MOUSE, 20261129, 20_000); assertTrue("${b.size}: ${b.take(5)}", b.isEmpty()) }
    @Test fun touch() { val b = run(GestureEngine.MODE_TOUCH, 20261130, 20_000); assertTrue("${b.size}: ${b.take(5)}", b.isEmpty()) }
    @Test fun feed() { val b = run(GestureEngine.MODE_FEED, 20261131, 20_000); assertTrue("${b.size}: ${b.take(5)}", b.isEmpty()) }

    /** «Чёрный ящик»: записанный жест проигрывается через движок так же, как шёл вживую. */
    @Test fun recordingReplaysTheSameGesture() {
        val text = """
            # TouchBridge gestures v1 test
            0 2 1000 D 0:100.0:300.0
            0 2 1016 M 0:100.0:296.0
            0 2 1032 M 0:100.0:290.0
            0 2 1048 M 0:100.0:281.0
            0 2 1060 M 0:100.0:281.0
            0 2 1060 E 0:100.0:281.0
            0 2 2000 D 0:100.0:300.0
            0 2 2060 M 0:101.0:301.0
            0 2 2060 E 0:101.0:301.0
        """.trimIndent()
        val s = FakeSched()
        val r = Rec()
        val e = GestureEngine(s, r)
        GestureLog.replay(GestureLog.parse(text), 0, e) { s.advance(it) }
        s.advance(5000)
        assertEquals(listOf("step1", "a0:0", "a2:0"), r.events())
    }
}
