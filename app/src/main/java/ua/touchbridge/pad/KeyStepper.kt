package ua.touchbridge.pad

/**
 * Кнопки громкости при погашенном экране пульта → шаги ленты (1.1.8).
 * Система передаёт нажатие как «громче / тише» (direction +1 / −1), а отпускание — как 0. Одно нажатие —
 * ровно один шаг: повторы удержания не считаются, пока кнопку не отпустят. Если отпускания не приходят
 * (бывает на части прошивок), новое нажатие узнаётся по паузе — длиннее, чем 0,5 с до первого повтора удержания.
 */
class KeyStepper(private val quietMs: Long = 600L) {
    private var released = true
    private var lastDown = Long.MIN_VALUE / 4

    /** Нажатие в момент t: GestureEngine.A_UP (следующее видео), A_DOWN (предыдущее) или -1 — не шаг. */
    fun press(t: Long, direction: Int): Int {
        if (direction == 0) { released = true; return -1 }
        val fresh = released || t - lastDown >= quietMs
        lastDown = t
        if (!fresh) return -1
        released = false
        // «тише» (вниз) — следующее видео, как свайп вверх; «громче» — предыдущее
        return if (direction < 0) GestureEngine.A_UP else GestureEngine.A_DOWN
    }
}
