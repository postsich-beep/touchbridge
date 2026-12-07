package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Проверка шага ленты (1.1.13). Жалоба: на фото-каруселях TikTok (листаются вбок) и на рекламе шаг с пульта
 * не перелистывает, а пальцем по экрану — перелистывает. Готовый свайп снизу (0,72 высоты) попадает на
 * элементы, которые сами забирают касание: карусель фотографий, карточку рекламы с кнопкой «Подробнее».
 * Человек начинает мазок где придётся и при неудаче просто повторяет.
 *
 * Что делаем: запоминаем «что на экране» до шага (видимые надписи: автор, подпись, музыка — без цифр, чтобы
 * счётчики и «2/5» карусели не мешали) и смотрим через ~0,4 с. Лента сдвинулась (пришёл вертикальный скролл
 * большого списка или надписи сменились) — всё хорошо, а заодно запоминаем, какой элемент — сама лента.
 * Не сдвинулась — запасной путь: попросить саму ленту перелистнуть (действие спецвозможностей «прокрутить
 * вперёд/назад» — касания тут вообще ни при чём), а если она так не умеет — второй свайп из другого места
 * (с середины экрана, медленнее).
 *
 * 1.8: «что на экране до шага» — снимок, прочитанный в фоне, пока лента стояла (после прошлого шага и раз
 * в 2 с, пока лентой пользуются). Обход дерева — десятки и сотни мс; раньше он шёл перед каждым свайпом,
 * и свайп ждал. Снимок годится, пока экран не трогали (gen не менялся) и он не старше SNAP_MAX_AGE.
 * Снимок и всё вокруг него — только из главного потока; signature() можно звать из любого.
 */
class FeedCheck(private val svc: AccessibilityService) {
    /** Лента, узнанная по удачному шагу: пакет, id и класс элемента, который прокручивался по вертикали. */
    private var pagerPkg: String? = null
    private var pagerId: String? = null
    private var pagerCls: String? = null

    /** Идёт проверка шага — ловим вертикальные скроллы. */
    var watching = false
    var sawScroll = false
        private set

    fun begin() { watching = true; sawScroll = false }
    fun end() { watching = false }

    // ---- снимок «что на экране» до шага (главный поток)
    private var snap: String? = null
    private var snapAt = 0L
    private var snapGen = -1
    /** Меняется, когда картинка могла смениться: шаг, касание с пульта, смена приложения. */
    private var gen = 0
    private var reading = false

    /** Снимок для шага сейчас: null — нет свежего. */
    fun snapFor(now: Long): String? = snap?.takeIf { snapGen == gen && now - snapAt in 0L..SNAP_MAX_AGE }

    /** Картинка сейчас сменится (или сменилась) — снимок больше не годится. */
    fun invalidateSnap() { gen++; snap = null }

    /** Готовый снимок (например, «после» проверки шага — лента уже стоит). */
    fun setSnap(s: String?, at: Long) { if (s != null) { snap = s; snapAt = at; snapGen = gen } }

    /** Окно сменилось: другое приложение — снимок не годится (своё окно и окна того же приложения — годится). */
    fun onWindow(pkg: String?) {
        val mine = snap?.substringBefore('|') ?: return
        if (pkg != null && pkg != mine && pkg != svc.packageName) invalidateSnap()
    }

    /** Прочитать снимок в фоне; пока читали, картинка сменилась (gen другой) — выбросить. */
    fun snapNow(bg: Handler, main: Handler, w: Int, h: Int) {
        if (reading) return
        reading = true
        val g = gen
        val t = SystemClock.uptimeMillis()
        val posted = bg.post {
            val s = try { signature(w, h) } catch (_: Exception) { null }
            main.post {
                reading = false
                if (g == gen && s != null) { snap = s; snapAt = t; snapGen = g }
            }
        }
        if (!posted) reading = false
    }

    fun snapLater(bg: Handler, main: Handler, w: Int, h: Int, delayMs: Long) {
        main.postDelayed({ snapNow(bg, main, w, h) }, delayMs)
    }

    /** Событие скролла: большой элемент (≥ половины экрана) сдвинулся по вертикали — это и есть лента. */
    fun onEvent(e: AccessibilityEvent, screenH: Int) {
        if (!watching || e.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        if (Build.VERSION.SDK_INT >= 28 && e.scrollDeltaY == 0) return
        val src = try { e.source } catch (_: Exception) { null } ?: return
        val r = Rect()
        try { src.getBoundsInScreen(r) } catch (_: Exception) { return }
        if (r.height() < screenH / 2) return
        sawScroll = true
        pagerPkg = e.packageName?.toString()
        pagerId = try { src.viewIdResourceName } catch (_: Exception) { null }
        pagerCls = src.className?.toString()
    }

    /** «Что на экране»: видимые надписи без цифр. null — прочитать нельзя (тогда шаг не перепроверяем). */
    fun signature(screenW: Int, screenH: Int): String? {
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return null
        val out = java.util.TreeSet<String>()
        val r = Rect()
        var n = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || n > MAX_NODES || depth > 40) return
            n++
            try {
                if (node.isVisibleToUser) {
                    node.getBoundsInScreen(r)
                    if (r.bottom > 0 && r.top < screenH && r.right > 0 && r.left < screenW) {
                        FeedText.norm(node.text)?.let { out.add(it) }
                        FeedText.norm(node.contentDescription)?.let { out.add(it) }
                    }
                }
                for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
            } catch (_: Exception) {}
        }
        walk(root, 0)
        return FeedText.join(root.packageName?.toString(), out)
    }

    /** Попросить саму ленту перелистнуть. true — получилось. */
    fun scrollPager(forward: Boolean, screenH: Int): Boolean {
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        if (root.packageName?.toString() != pagerPkg) return false
        val act = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val r = Rect()
        val candidates = ArrayList<AccessibilityNodeInfo>()
        val id = pagerId
        if (id != null) try { candidates.addAll(root.findAccessibilityNodeInfosByViewId(id)) } catch (_: Exception) {}
        if (candidates.isEmpty()) {
            var n = 0
            fun walk(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || n > MAX_NODES || depth > 40) return
                n++
                try {
                    if (node.isScrollable && node.className?.toString() == pagerCls) candidates.add(node)
                    for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
                } catch (_: Exception) {}
            }
            walk(root, 0)
        }
        for (node in candidates) {
            try {
                if (!node.isVisibleToUser) continue
                node.getBoundsInScreen(r)
                if (r.height() < screenH / 2) continue
                if (node.performAction(act)) return true
            } catch (_: Exception) {}
        }
        return false
    }

    companion object {
        private const val MAX_NODES = 600
        /** Снимок старше этого «до шага» не годится (обновляется раз в 2 с, пока лентой пользуются). */
        private const val SNAP_MAX_AGE = 4500L
    }
}

/** Чистая логика «подписи» экрана — без Android, проверяется тестами. */
object FeedText {
    private val digits = Regex("[0-9]")
    private val spaces = Regex("\\s+")

    /** Надпись без цифр и лишних пробелов; null — если в ней меньше трёх букв (счётчики, «2/5», «0:15»). */
    fun norm(cs: CharSequence?): String? {
        val t = cs?.toString()?.replace(digits, "")?.replace(spaces, " ")?.trim() ?: return null
        if (t.count { it.isLetter() } < 3) return null
        return t.take(80)
    }

    fun join(pkg: String?, texts: Collection<String>): String? {
        if (texts.isEmpty()) return null
        return (pkg ?: "") + "|" + texts.sorted().take(60).joinToString("|")
    }

    /** Лента сдвинулась: был скролл, или подписи не прочитать, или они сменились. */
    fun moved(before: String?, after: String?, sawScroll: Boolean): Boolean =
        sawScroll || before == null || after == null || before != after
}

/**
 * Сводка шагов ленты на телефоне-экране для журнала (1.8): сколько шагов, сколько ждали в очереди, откуда взято
 * «что на экране до шага», чем кончилась проверка. Отдельными строками в журнал идут только медленные шаги и
 * повторы — журнал общий с подключением к компьютеру, засорять его нельзя. Без Android — проверяется тестами.
 */
class StepStats(private val every: Int = 25) {
    private var n = 0
    private var waitSum = 0L
    private var waitMax = 0L
    private var readMax = 0L
    private val pre = IntArray(3)
    private val res = IntArray(6)

    /** Шаг ушёл: wait — сколько ждал в очереди, pre — PRE_*, readMs — чтение экрана перед свайпом. Раз в every шагов — сводка. */
    fun step(wait: Long, pre: Int, readMs: Long): List<Pair<String, Any?>>? {
        n++
        waitSum += wait
        if (wait > waitMax) waitMax = wait
        if (readMs > readMax) readMax = readMs
        if (pre in this.pre.indices) this.pre[pre]++
        if (n < every) return null
        val out = listOf<Pair<String, Any?>>(
            "n" to n, "wait_avg_ms" to waitSum / n, "wait_max_ms" to waitMax, "read_max_ms" to readMax,
            "pre_snap" to this.pre[PRE_SNAP], "pre_read" to this.pre[PRE_SYNC], "pre_none" to this.pre[PRE_NONE],
            "moved_scroll" to res[RES_SCROLL], "moved_text" to res[RES_TEXT], "unchecked" to res[RES_UNCHECKED],
            "skipped" to res[RES_SKIP], "retry_pager" to res[RES_PAGER], "retry_swipe" to res[RES_SWIPE2],
        )
        n = 0; waitSum = 0L; waitMax = 0L; readMax = 0L
        this.pre.fill(0); res.fill(0)
        return out
    }

    /** Чем кончилась проверка шага (RES_*). */
    fun result(r: Int) { if (r in res.indices) res[r]++ }

    companion object {
        /** «До шага»: не брали (серия быстрых шагов, вбок) / снимок из фона / прочитали перед свайпом (как до 1.8). */
        const val PRE_NONE = 0
        const val PRE_SNAP = 1
        const val PRE_SYNC = 2

        /** Проверку пропустили (пошёл новый шаг) / лента прокрутилась / надписи сменились / проверить нечем / повтор. */
        const val RES_SKIP = 0
        const val RES_SCROLL = 1
        const val RES_TEXT = 2
        const val RES_UNCHECKED = 3
        const val RES_PAGER = 4
        const val RES_SWIPE2 = 5

        fun preName(p: Int) = when (p) { PRE_SNAP -> "snap"; PRE_SYNC -> "read"; else -> "none" }
    }
}
