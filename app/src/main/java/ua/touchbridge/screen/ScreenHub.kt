package ua.touchbridge.screen

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** Состояние стороны «Экран» для интерфейса: служба пишет, экраны приложения читают. */
object ScreenHub {
    enum class St { NO_SERVICE, WAITING, PAIRING, CONNECTED }

    class Snap(
        val state: St = St.NO_SERVICE,
        val padName: String = "",
        val kind: String = "",
        val code: String? = null,
        val btListening: Boolean = false,
        val lanPort: Int = 0,
        val note: String? = null,
    )

    @Volatile var snap = Snap()
        private set
    @Volatile var service: ControlService? = null
    @Volatile var pairingUntil = 0L
        private set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    fun set(s: Snap) {
        snap = s
        main.post { listeners.forEach { it() } }
    }

    fun update(f: (Snap) -> Snap) = set(f(snap))

    /** Разрешить новой тач-панели сопряжение на ближайшие minutes минут. */
    fun openPairing(minutes: Int = 10) {
        pairingUntil = System.currentTimeMillis() + minutes * 60_000L
        main.post { listeners.forEach { it() } }
    }

    fun closePairing() { pairingUntil = 0 }

    val pairingOpen: Boolean get() = System.currentTimeMillis() < pairingUntil
}
