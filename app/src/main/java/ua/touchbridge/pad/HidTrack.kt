package ua.touchbridge.pad

import kotlin.math.abs

/**
 * Жесты TrackEngine → отчёты Bluetooth HID (режим «Компьютер»). Здесь — что значит жест на этой ОС:
 * мазок тремя пальцами вверх на Mac — Ctrl+↑, в Windows — Win+Tab; щипок — ⌘± или Ctrl+колесо.
 * os, custom, threeDrag и pro задаёт экран из настроек.
 */
class HidTrack(private val hid: Hid, private val ui: Ui) : TrackOut {
    interface Ui {
        /** Короткая подпись жеста посреди тачпада («Обзор окон»). */
        fun showAction(a: Computer.A)
        fun showZoom(step: Int) {}
        fun proOnly(what: Int)
        fun haptic(kind: Int)
    }

    @Volatile var os = Computer.WIN
    @Volatile var custom: Map<String, Computer.A> = emptyMap()
    @Volatile var threeDrag = false
    @Volatile var pro = false
    /** dp прокрутки на один щелчок колеса (меньше — быстрее и мельче). */
    var notchDp = 12f

    private var buttons = 0
    private var remW = 0f
    private var remP = 0f

    override fun move(dx: Float, dy: Float) = hid.mouse(dx, dy)
    override fun moveSpan(t0: Long, t1: Long, dx: Float, dy: Float) = hid.mouseSpan(t0, t1, dx, dy)
    override fun touchStart() = hid.wake()

    override fun button(b: Int, down: Boolean) {
        buttons = if (down) buttons or b else buttons and b.inv()
        hid.buttonsMask(buttons)
    }

    override fun scroll(wx: Float, wy: Float) {
        remW += wy / notchDp
        remP += wx / notchDp
        val w = remW.toInt()
        val p = remP.toInt()
        remW -= w
        remP -= p
        if (w != 0 || p != 0) hid.wheel(w, p)
    }

    override fun zoom(step: Int) {
        if (!pro) return
        val c = Computer.zoomChord(os, step) ?: return
        if (c.key != 0) hid.chord(c) else hid.modWheel(c.mod, step)
        ui.showZoom(step)
    }

    override fun swipe(fingers: Int, dir: Int) {
        if (!pro) return
        val a = Computer.action(os, custom, fingers, dir, threeDrag)
        perform(a)
    }

    override fun tap(fingers: Int) {
        if (!pro) return
        if (fingers == 3) { hid.click(4); ui.showAction(Computer.A.MIDDLE_CLICK) }
    }

    override fun proOnly(what: Int) = ui.proOnly(what)
    override fun haptic(kind: Int) = ui.haptic(kind)

    fun perform(a: Computer.A) {
        if (a == Computer.A.NONE) return
        val c = Computer.chord(os, a) ?: return
        hid.chord(c)
        ui.showAction(a)
    }

    fun key(k: Computer.Key) { Computer.keyChord(os, k)?.let { hid.chord(it) } }

    /** Связь пропала или экран закрыли — отпустить кнопки, обнулить остатки. */
    fun reset() {
        if (buttons != 0) { buttons = 0; hid.buttonsMask(0) }
        remW = 0f; remP = 0f
    }

    companion object {
        /** Сколько dp на щелчок при данной «скорости прокрутки» (1 — обычная). */
        fun notchFor(scrollSpeed: Float): Float = (12f / scrollSpeed.coerceIn(0.3f, 4f)).let { if (abs(it) < 2f) 2f else it }
    }
}
