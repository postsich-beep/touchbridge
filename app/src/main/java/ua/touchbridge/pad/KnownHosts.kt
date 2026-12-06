package ua.touchbridge.pad

import java.util.Calendar
import java.util.TimeZone

/**
 * Компьютеры, к которым телефон уже подключался (1.7): имя, когда подключались последний раз, способ
 * (Bluetooth LE или классический). Список — по свежести: первым — последний. Компьютер не забывается:
 * открыли экран — телефон сразу ждёт (LE) или зовёт (классический) его.
 *
 * Бесплатно запоминается и подключается один компьютер — первый в списке ([slot]); несколько с быстрым
 * переключением — Pro. Убранный человеком компьютер помнится отдельно ([isHidden]): сопряжение с ним
 * осталось, и если он подключится сам, телефон не станет его мышью без спроса — покажет «рядом».
 *
 * Хранение — строка (свои настройки, см. HostsStore): «v1», затем по строке на компьютер
 * «A адрес способ время имя» и на убранный — «H адрес», поля через табуляцию. Без Android — тесты.
 */
class KnownHosts(text: String = "") {
    /** [last] — мс от 1970 (0 — время неизвестно: компьютер из прошлых версий или только «замечен»). */
    data class Host(val addr: String, val name: String, val link: String, val last: Long)

    private val list = ArrayList<Host>()
    private val hidden = LinkedHashSet<String>()

    init {
        for (line in text.split('\n')) {
            val f = line.split('\t')
            when {
                f.size >= 5 && f[0] == "A" -> {
                    val addr = f[1].uppercase()
                    if (addr.isEmpty() || list.any { it.addr == addr }) continue
                    list.add(Host(addr, unesc(f[4]), f[2].ifEmpty { LE }, f[3].toLongOrNull() ?: 0L))
                }
                f.size >= 2 && f[0] == "H" && f[1].isNotEmpty() -> hidden.add(f[1].uppercase())
            }
        }
        trim()
    }

    @Synchronized fun all(): List<Host> = list.toList()
    @Synchronized fun get(addr: String): Host? = list.firstOrNull { it.addr == addr.uppercase() }
    @Synchronized fun isEmpty(): Boolean = list.isEmpty()
    @Synchronized fun isHidden(addr: String): Boolean = addr.uppercase() in hidden
    @Synchronized fun hiddenAddrs(): Set<String> = hidden.toSet()

    /**
     * Компьютер бесплатной версии: первый в списке из тех, что ещё сопряжены ([bonded] — адреса заглавными;
     * null — неизвестно, тогда просто первый). Сопряжение стёрли на телефоне — он больше не мешает другим.
     */
    @Synchronized fun slot(bonded: Set<String>? = null): Host? = list.firstOrNull { bonded == null || it.addr in bonded }

    /** Можно ли стать мышью этого компьютера: в Pro — любого; бесплатно — только первого (или пока список пуст). */
    fun usable(addr: String, pro: Boolean, bonded: Set<String>? = null): Boolean {
        if (pro) return true
        val s = slot(bonded) ?: return true
        return s.addr == addr.uppercase()
    }

    /**
     * Компьютер стал мышью — в начало списка, со временем и именем. Убранный — снова в списке. Запись того же
     * компьютера под старым временным адресом (Mac, iPad и ТВ подключаются в первый раз под сменяемым адресом,
     * а потом — под постоянным) заменяется: то же имя, тот же способ, а старый адрес больше не сопряжён.
     * true — что-то поменялось (сохранить).
     */
    @Synchronized fun touch(addr: String, name: String?, link: String, now: Long, bonded: Set<String>? = null): Boolean {
        val a = addr.uppercase()
        hidden.remove(a)
        val old = list.firstOrNull { it.addr == a }
        val nm = cleanName(name, a) ?: old?.name ?: a
        if (old == null && bonded != null && !nm.equals(a, ignoreCase = true)) {
            list.removeAll { it.addr != a && it.addr !in bonded && it.name == nm && it.link == link }
        }
        list.removeAll { it.addr == a }
        list.add(0, Host(a, nm, link, now))
        trim()
        return true
    }

    /**
     * Компьютер подключился, но мышью не стал (бесплатно — уже есть свой): запомнить в конце списка, чтобы
     * человек его видел (с отметкой Pro). Убранный — не добавлять. true — список изменился.
     */
    @Synchronized fun note(addr: String, name: String?, link: String): Boolean {
        val a = addr.uppercase()
        if (a in hidden || list.any { it.addr == a }) return false
        list.add(Host(a, cleanName(name, a) ?: a, link, 0L))
        trim()
        return true
    }

    /** Первый запуск 1.7: последний компьютер из прошлой версии — в начало (время неизвестно). */
    @Synchronized fun seed(addr: String, name: String?, link: String): Boolean {
        val a = addr.uppercase()
        if (a.isEmpty() || list.any { it.addr == a }) return false
        list.add(0, Host(a, cleanName(name, a) ?: a, link, 0L))
        trim()
        return true
    }

    /** Человек убрал компьютер из списка. true — был в списке. */
    @Synchronized fun remove(addr: String): Boolean {
        val a = addr.uppercase()
        val had = list.removeAll { it.addr == a }
        if (had) { hidden.remove(a); hidden.add(a); while (hidden.size > MAX_HIDDEN) hidden.remove(hidden.first()) }
        return had
    }

    /** Сопряжение с компьютером стёрто — забыть совсем (и из убранных). */
    @Synchronized fun forget(addr: String): Boolean {
        val a = addr.uppercase()
        val had = list.removeAll { it.addr == a }
        return hidden.remove(a) || had
    }

    @Synchronized fun format(): String {
        val sb = StringBuilder("v1")
        for (h in list) sb.append("\nA\t").append(h.addr).append('\t').append(h.link).append('\t').append(h.last).append('\t').append(esc(h.name))
        for (a in hidden) sb.append("\nH\t").append(a)
        return sb.toString()
    }

    private fun trim() { while (list.size > MAX) list.removeAt(list.size - 1) }

    /** Когда подключались последний раз — для подписи в списке. */
    enum class When { NEVER, JUST_NOW, TODAY, YESTERDAY, EARLIER }

    companion object {
        const val LE = "le"
        const val CLASSIC = "classic"
        /** Сколько компьютеров помнить (столько же подписок хранит CccStore). */
        const val MAX = 8
        const val MAX_HIDDEN = 16

        /** Имя без мусора; пустое или равное адресу — неизвестно (null). */
        fun cleanName(name: String?, addr: String): String? {
            val n = name?.replace('\t', ' ')?.replace('\n', ' ')?.trim()
            return if (n.isNullOrEmpty() || n.equals(addr, ignoreCase = true)) null else n
        }

        private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

        private fun unesc(s: String): String {
            if ('\\' !in s) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); else -> sb.append(s[i + 1]) }
                    i += 2
                } else { sb.append(c); i++ }
            }
            return sb.toString()
        }

        /** [last] относительно [now] в часовом поясе [tz]: «только что» (2 мин), сегодня, вчера или раньше. */
        fun whenOf(last: Long, now: Long, tz: TimeZone = TimeZone.getDefault()): When {
            if (last <= 0L) return When.NEVER
            if (now - last in 0L until 120_000L) return When.JUST_NOW
            val a = Calendar.getInstance(tz).apply { timeInMillis = last }
            val b = Calendar.getInstance(tz).apply { timeInMillis = now }
            if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return When.TODAY
            b.add(Calendar.DAY_OF_YEAR, -1)
            if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return When.YESTERDAY
            return When.EARLIER
        }
    }
}

/**
 * Решения о компьютерах (1.7) — без Android, проверяется тестами: кем стать для компьютера, который взял
 * связь; кого ждать при открытии экрана; что показать в списке «Ваши компьютеры».
 */
object HostPolicy {
    /** Что сделать с компьютером, который на связи. */
    enum class Act {
        /** Стать его мышью сейчас (он подписан на мышь). */
        HOST,
        /** Знакомый компьютер без подписки — подписать самим и стать мышью сразу. */
        ADOPT_NOW,
        /** Подождать: подпишется сам; нет — подписать самим (HidLe.adoptLater). */
        ADOPT_LATER,
        /** Держать связь, но мышью не становиться: ждём другой компьютер или он только в Pro. */
        STANDBY,
    }

    /**
     * [subscribed] — компьютер подписан на мышь; [fresh] — сопрягся прямо сейчас, пока экран открыт (человек
     * сам добавил его на компьютере — всегда принимаем); [target] — компьютер, который человек выбрал в списке.
     */
    fun decide(addr: String, subscribed: Boolean, fresh: Boolean, hosts: KnownHosts, pro: Boolean, target: String?, bonded: Set<String>? = null): Act {
        val a = addr.uppercase()
        if (fresh) return if (subscribed) Act.HOST else Act.ADOPT_LATER
        if (target != null && !target.equals(a, ignoreCase = true)) return Act.STANDBY
        if (target == null && hosts.isHidden(a)) return Act.STANDBY
        if (!hosts.usable(a, pro, bonded)) return Act.STANDBY
        if (subscribed) return Act.HOST
        return if (hosts.get(a) != null || target != null) Act.ADOPT_NOW else Act.ADOPT_LATER
    }

    /**
     * Кого ждать (LE) или звать (классический), когда компьютер ещё не подключён: выбранный в списке; иначе
     * бесплатно — свой компьютер ([KnownHosts.slot]), если он этого способа; в Pro — последний этого способа.
     */
    fun waitFor(hosts: KnownHosts, link: String, pro: Boolean, target: String?, bonded: Set<String>?): KnownHosts.Host? {
        if (target != null) return hosts.get(target) ?: KnownHosts.Host(target.uppercase(), target.uppercase(), link, 0L)
        if (!pro) return hosts.slot(bonded)?.takeIf { it.link == link }
        return hosts.all().firstOrNull { it.link == link && (bonded == null || it.addr in bonded) }
    }

    /** Строка списка «Ваши компьютеры». */
    data class Row(val addr: String, val name: String, val link: String, val last: Long, val state: State, val locked: Boolean, val removable: Boolean)

    enum class State { CONNECTED, NEARBY, IDLE }

    /**
     * Список для экрана: знакомые компьютеры, которые ещё сопряжены ([bonded]; null — не знаем, все), и
     * убранные, если они сейчас рядом ([nearby] — на связи, но не хозяин; [names] — их имена). Бесплатно все,
     * кроме своего, — с отметкой Pro. Подключённый не убирается (сначала переключиться или закрыть экран).
     */
    fun rows(hosts: KnownHosts, pro: Boolean, host: String?, nearby: Set<String>, bonded: Set<String>?, names: Map<String, String> = emptyMap()): List<Row> {
        val h = host?.uppercase()
        val near = nearby.map { it.uppercase() }.toSet()
        val slot = hosts.slot(bonded)?.addr
        fun state(a: String) = when (a) { h -> State.CONNECTED; in near -> State.NEARBY; else -> State.IDLE }
        val out = ArrayList<Row>()
        for (x in hosts.all()) {
            if (bonded != null && x.addr !in bonded && x.addr != h) continue
            val st = state(x.addr)
            out.add(Row(x.addr, x.name, x.link, x.last, st, !pro && slot != null && x.addr != slot && x.addr != h, st != State.CONNECTED))
        }
        for (a in near) if (hosts.isHidden(a) && out.none { it.addr == a }) {
            out.add(Row(a, names[a] ?: a, KnownHosts.LE, 0L, State.NEARBY, !pro && slot != null, false))
        }
        return out
    }
}
