package ua.touchbridge.core

/**
 * Журнал событий (1.6): что происходило с приложением — запуск, экраны, разрешения, Bluetooth, подключение
 * компьютера и телефонов, обновления, сбои. Человек не объясняет, «что не работает», а присылает файл JSON.
 *
 * Без Android — проверяется тестами. Хранение (файл) и выгрузка — в [Events].
 *
 * Чего в журнале нет и быть не должно: набранного и надиктованного текста, кодов сопряжения, ключей,
 * полных адресов Bluetooth (только последние две пары — по ним видно, тот же это компьютер или другой).
 */
class EventLog(private val max: Int = MAX) {
    class E(val t: Long, val cat: String, val msg: String, val data: List<Pair<String, String>> = emptyList())

    private val buf = ArrayDeque<E>()

    @Synchronized fun add(e: E) {
        buf.addLast(e)
        while (buf.size > max) buf.removeFirst()
    }

    /** Добавить старые события (из файла) перед новыми. */
    @Synchronized fun addOld(old: List<E>) {
        val keep = old.takeLast((max - buf.size).coerceAtLeast(0))
        for (i in keep.indices.reversed()) buf.addFirst(keep[i])
    }

    @Synchronized fun all(): List<E> = buf.toList()
    @Synchronized fun clear() = buf.clear()
    val size: Int
        @Synchronized get() = buf.size

    companion object {
        const val MAX = 1500
        /** Длина одного значения: стек сбоя длиннее, остальное — короткие слова. */
        const val VALUE_MAX = 2000

        /** Значение для журнала: без переводов строк по краям и не длиннее [VALUE_MAX]. */
        fun clip(s: String?): String {
            val v = (s ?: "").trim()
            return if (v.length > VALUE_MAX) v.substring(0, VALUE_MAX) + "…" else v
        }

        /** Адрес Bluetooth: видны только две последние пары («…:A1:B2»). */
        fun mac(a: String?): String {
            if (a.isNullOrBlank()) return ""
            val parts = a.split(':')
            return if (parts.size == 6) "…:" + parts[4].uppercase() + ":" + parts[5].uppercase() else "…"
        }

        // ---- хранение в файле: одна строка на событие, поля через табуляцию

        private fun escTsv(s: String): String {
            val sb = StringBuilder(s.length + 8)
            for (c in s) when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
            return sb.toString()
        }

        private fun unescTsv(s: String): String {
            if ('\\' !in s) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        't' -> sb.append('\t'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); else -> sb.append(s[i + 1])
                    }
                    i += 2
                } else { sb.append(c); i++ }
            }
            return sb.toString()
        }

        fun toLine(e: E): String {
            val sb = StringBuilder()
            sb.append(e.t).append('\t').append(escTsv(e.cat)).append('\t').append(escTsv(e.msg))
            for ((k, v) in e.data) sb.append('\t').append(escTsv(k)).append('\t').append(escTsv(v))
            return sb.toString()
        }

        fun fromLine(line: String): E? {
            val f = line.split('\t')
            if (f.size < 3) return null
            val t = f[0].toLongOrNull() ?: return null
            val data = ArrayList<Pair<String, String>>()
            var i = 3
            while (i + 1 < f.size) { data.add(unescTsv(f[i]) to unescTsv(f[i + 1])); i += 2 }
            return E(t, unescTsv(f[1]), unescTsv(f[2]), data)
        }

        // ---- JSON (свой маленький писатель: org.json в тестах без Android не работает)

        fun str(s: String): String {
            val sb = StringBuilder(s.length + 2).append('"')
            for (c in s) when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
            return sb.append('"').toString()
        }

        /** Значение JSON: числа и true/false — как есть, вложенные объекты ([Obj]) — как есть, остальное — строкой. */
        fun value(v: Any?): String = when (v) {
            null -> "null"
            is Boolean -> v.toString()
            is Int, is Long -> v.toString()
            is Float -> if (v.isFinite()) v.toString() else "null"
            is Double -> if (v.isFinite()) v.toString() else "null"
            is Obj -> v.json(0)
            is List<*> -> v.joinToString(",", "[", "]") { value(it) }
            else -> str(v.toString())
        }

        /** Одно событие в JSON; время — строкой [time] (местное) и числом (мс). */
        fun json(e: E, time: (Long) -> String): String {
            val sb = StringBuilder("{")
            sb.append("\"time\":").append(str(time(e.t)))
            sb.append(",\"ms\":").append(e.t)
            sb.append(",\"cat\":").append(str(e.cat))
            sb.append(",\"msg\":").append(str(e.msg))
            if (e.data.isNotEmpty()) {
                sb.append(",\"data\":{")
                e.data.forEachIndexed { i, (k, v) -> if (i > 0) sb.append(','); sb.append(str(k)).append(':').append(str(v)) }
                sb.append('}')
            }
            return sb.append('}').toString()
        }
    }

    /** Объект JSON с порядком полей как при добавлении — для шапки выгрузки. */
    class Obj {
        private val fields = ArrayList<Pair<String, Any?>>()
        fun put(k: String, v: Any?): Obj { fields.add(k to v); return this }

        fun json(indent: Int): String {
            if (fields.isEmpty()) return "{}"
            val pad = "  ".repeat(indent + 1)
            val sb = StringBuilder("{\n")
            fields.forEachIndexed { i, (k, v) ->
                sb.append(pad).append(str(k)).append(": ")
                sb.append(if (v is Obj) v.json(indent + 1) else value(v))
                if (i < fields.size - 1) sb.append(',')
                sb.append('\n')
            }
            return sb.append("  ".repeat(indent)).append('}').toString()
        }
    }

    /** Весь файл выгрузки: шапка (устройство, версия, состояние) и события по одному на строке. */
    fun export(head: Obj, time: (Long) -> String): String {
        val events = all()
        val h = head.json(0)
        val sb = StringBuilder(h.length + events.size * 140)
        // шапка без закрывающей скобки — дальше массив событий
        if (h == "{}") sb.append("{\n  \"events\": [\n") else sb.append(h, 0, h.length - 2).append(",\n  \"events\": [\n")
        events.forEachIndexed { i, e ->
            sb.append("    ").append(json(e, time))
            if (i < events.size - 1) sb.append(',')
            sb.append('\n')
        }
        return sb.append("  ]\n}\n").toString()
    }
}
