package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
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
