package ua.touchbridge.core

/**
 * Короткий текст сбоя (1.3): версия, цепочка ошибок и первые строки стека. Сохраняется перед тем, как процесс
 * умрёт; при следующем запуске приложение открывает выбор роли (а не снова ту роль, что упала) и показывает
 * этот текст по нажатию — его можно прислать разработчику снимком экрана. Без Android — проверяется тестами.
 */
object CrashText {
    const val MAX = 1800

    fun of(e: Throwable, version: String): String {
        val sb = StringBuilder("TouchBridge ").append(version).append('\n')
        var t: Throwable? = e
        var depth = 0
        val seen = HashSet<Throwable>()
        while (t != null && depth < 4 && seen.add(t)) {
            if (depth > 0) sb.append("← ")
            sb.append(t.javaClass.name).append(": ").append(t.message ?: "").append('\n')
            // свои строки стека полезнее системных: сначала они, потом — верх стека
            val own = t.stackTrace.filter { it.className.startsWith("ua.touchbridge") }.take(6)
            val top = t.stackTrace.take(if (own.isEmpty()) 6 else 2)
            for (f in (top + own).distinct()) sb.append("  ").append(f.className.substringAfterLast('.')).append('.').append(f.methodName)
                .append(':').append(f.lineNumber).append('\n')
            t = t.cause
            depth++
        }
        return if (sb.length > MAX) sb.substring(0, MAX) else sb.toString().trimEnd()
    }
}
