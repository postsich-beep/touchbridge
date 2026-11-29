package ua.touchbridge.pad

import java.util.ArrayDeque

/**
 * «Чёрный ящик» жестов: пульт помнит сырые касания последней минуты (что именно пришло в движок жестов),
 * а файл можно отправить разработчику. В тестах запись проигрывается через тот же движок — так реальные
 * движения превращаются в проверки без доступа к телефону.
 *
 * Строка: `зона режим время вид id:x:y …`; вид — D (палец лёг), P (ещё палец), M (движение),
 * U (палец поднят, перечислены оставшиеся), E (последний поднят), C (отмена). x, y — dp тачпада.
 */
object GestureLog {
    @Volatile var enabled = false
    private const val KEEP_MS = 60_000L
    private val lines = ArrayDeque<Pair<Long, String>>()

    fun clear() = synchronized(lines) { lines.clear() }

    fun record(zone: Int, mode: Int, t: Long, kind: Char, ptrs: List<Ptr>) {
        if (!enabled) return
        val sb = StringBuilder()
        sb.append(zone).append(' ').append(mode).append(' ').append(t).append(' ').append(kind)
        for (p in ptrs) sb.append(' ').append(p.id).append(':').append(fmt(p.x)).append(':').append(fmt(p.y))
        synchronized(lines) {
            lines.addLast(t to sb.toString())
            while (lines.isNotEmpty() && t - lines.first.first > KEEP_MS) lines.removeFirst()
        }
    }

    private fun fmt(v: Float): String = (Math.round(v * 10f) / 10f).toString()

    /** Запись целиком, с заголовком. */
    fun dump(header: String): String = synchronized(lines) {
        val sb = StringBuilder("# TouchBridge gestures v1 ").append(header).append('\n')
        for (l in lines) sb.append(l.second).append('\n')
        sb.toString()
    }

    val size: Int get() = synchronized(lines) { lines.size }

    /** Одна разобранная строка записи. */
    class Event(val zone: Int, val mode: Int, val t: Long, val kind: Char, val ptrs: List<Ptr>)

    fun parse(text: String): List<Event> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            val f = line.split(' ')
            if (f.size < 4) return@mapNotNull null
            val ptrs = f.drop(4).mapNotNull { p ->
                val q = p.split(':')
                if (q.size != 3) null else Ptr(q[0].toInt(), q[1].toFloat(), q[2].toFloat())
            }
            Event(f[0].toInt(), f[1].toInt(), f[2].toLong(), f[3][0], ptrs)
        }.toList()

    /**
     * Проиграть события одной зоны через движок. advance(t) — перевести часы на время события
     * (в тестах — ручные часы, чтобы сработали таймеры удержания и т. п.).
     */
    fun replay(events: List<Event>, zone: Int, engine: GestureEngine, advance: (Long) -> Unit) {
        for (e in events) {
            if (e.zone != zone) continue
            advance(e.t)
            engine.mode = e.mode
            when (e.kind) {
                'D' -> e.ptrs.firstOrNull()?.let { engine.onDown(e.t, it.x, it.y) }
                'P' -> engine.onPointerDown(e.t, e.ptrs)
                'M' -> engine.onMove(e.t, e.ptrs)
                'U' -> engine.onPointerUp(e.t, e.ptrs)
                'E' -> e.ptrs.firstOrNull()?.let { engine.onUp(e.t, it.x, it.y) }
                'C' -> engine.onCancel()
            }
        }
    }
}
