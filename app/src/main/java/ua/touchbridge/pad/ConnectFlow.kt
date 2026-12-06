package ua.touchbridge.pad

/**
 * Подключение компьютера по этапам (1.7): что показать человеку, пока он ждёт, и что записать в журнал.
 *
 * Этапы двигаются только по настоящим событиям Bluetooth — объявление пошло, компьютер взял связь, идёт
 * сопряжение, компьютер читает описание мыши и подписывается, телефон стал мышью, — а не по таймеру. Если
 * этап затянулся ([STALL_MS] без новых событий), экран один раз подсказывает, что сделать на компьютере
 * ([hint]). Каждое событие помнит время от открытия экрана — по журналу видно, где теряются секунды.
 *
 * Без Android — проверяется тестами (ConnectFlowTest). Обращения — из главного потока.
 */
class ConnectFlow {
    /** Что видит человек. Порядок важен: дальше по списку — ближе к цели. */
    enum class Stage {
        /** Экран компьютера закрыт. */
        IDLE,
        /** Телефон готовится: службы Bluetooth, имя «Too-Touch». */
        STARTING,
        /** Телефон виден (LE — идёт объявление, классический — профиль готов) и ждёт компьютер. */
        VISIBLE,
        /** Компьютер взял связь. */
        LINKED,
        /** Сопряжение: компьютер и телефон обмениваются ключами. */
        SECURING,
        /** Компьютер читает описание мыши и подписывается на неё. */
        SETTING_UP,
        /** Телефон — мышь этого компьютера. */
        READY;

        /** Компьютер уже что-то делает с телефоном (знак показывает бег точек к монитору). */
        val linking: Boolean get() = this == LINKED || this == SECURING || this == SETTING_UP
    }

    /** События каналов ([HidLe], [HidClassic]). */
    enum class Ev {
        START,
        /** LE: службы открыты (классический — не бывает). */
        SERVICES,
        /** LE: объявление пошло; классический: профиль зарегистрирован. */
        ADVERTISING,
        LINK_UP,
        BONDING,
        BONDED,
        /** Компьютер читает службу мыши. */
        HID_READ,
        /** Компьютер подписался на отчёт. */
        SUBSCRIBED,
        HOST,
        /** Связь с компьютером, который подключался, оборвалась (он ещё не стал хозяином). */
        LINK_DOWN,
        /** Подключённый компьютер ушёл. */
        HOST_LOST,
        /** Компьютер сменил интервал связи. */
        INTERVAL,
        /** Первое движение курсора после подключения. */
        FIRST_MOVE,
        STOP,
    }

    /** Подсказка, что сделать НА КОМПЬЮТЕРЕ, если этап затянулся. */
    enum class Hint {
        NONE,
        /** Знакомый компьютер не отзывается: разбудить его, включить на нём Bluetooth. */
        WAKE,
        /** Новый компьютер взял связь, но дальше не идёт: выбрать «Too-Touch» в списке на компьютере. */
        PICK,
        /** Сопряжение ждёт подтверждения. */
        CONFIRM,
        /** Компьютер застрял на настройке: выключить и включить на нём Bluetooth. */
        RETRY,
    }

    /** Итог события: этап сменился (перерисовать экран) и стоит ли писать строку в журнал. */
    class Step(val changed: Boolean, val log: Boolean)

    var stage = Stage.IDLE
        private set
    /** Когда открыли экран (часы uptimeMillis). */
    var openedAt = 0L
        private set
    /** Когда было последнее продвижение — от него считается «затянулось». */
    var progressAt = 0L
        private set
    /** Про затянувшийся этап журнал уже знает (пишем один раз на этап). */
    var stallLogged = false
    private val seen = HashSet<Ev>()

    fun start(now: Long) {
        stage = Stage.STARTING
        openedAt = now
        progressAt = now
        stallLogged = false
        seen.clear()
        seen.add(Ev.START)
    }

    /** Bluetooth снова включили (экран тот же): заново с подготовки, время — по-прежнему от открытия экрана. */
    fun restart(now: Long) {
        if (stage == Stage.IDLE) return
        stage = Stage.STARTING
        progressAt = now
        stallLogged = false
        seen.removeAll(ATTEMPT)
        seen.remove(Ev.SERVICES)
        seen.remove(Ev.ADVERTISING)
    }

    /** Сколько прошло от открытия экрана, мс. */
    fun elapsed(now: Long): Long = if (openedAt == 0L) 0L else now - openedAt

    fun on(ev: Ev, now: Long): Step {
        if (ev == Ev.START) { start(now); return Step(true, true) }
        // после нового подключения снова записать первое движение и интервал
        if (ev == Ev.HOST) { seen.remove(Ev.FIRST_MOVE); seen.remove(Ev.INTERVAL) }
        val first = seen.add(ev)
        val next = next(stage, ev)
        val changed = next != stage
        if (changed) {
            stage = next
            progressAt = now
            stallLogged = false
            // ушли назад (связь оборвалась) — снова записать, как пойдёт следующая попытка
            if (ev == Ev.LINK_DOWN || ev == Ev.HOST_LOST) seen.removeAll(ATTEMPT)
        } else if (ev in PROGRESS && stage.linking) progressAt = now
        return Step(changed, changed || first)
    }

    /** Этап затянулся: столько-то без продвижения, а компьютер ещё не подключён. */
    fun stalled(now: Long): Boolean = waiting && now - progressAt >= STALL_MS

    /** Через сколько мс этап будет считаться затянувшимся (−1 — сейчас не ждём; 0 — уже). */
    fun stallIn(now: Long): Long = if (!waiting) -1L else maxOf(0L, progressAt + STALL_MS - now)

    private val waiting: Boolean get() = stage == Stage.VISIBLE || stage.linking

    /** [known] — ждём знакомый компьютер (он подключается сам). */
    fun hint(now: Long, known: Boolean): Hint {
        if (!stalled(now)) return Hint.NONE
        return when (stage) {
            // новый компьютер: шаги и так на экране
            Stage.VISIBLE -> if (known) Hint.WAKE else Hint.NONE
            Stage.LINKED -> if (known) Hint.RETRY else Hint.PICK
            Stage.SECURING -> Hint.CONFIRM
            Stage.SETTING_UP -> Hint.RETRY
            else -> Hint.NONE
        }
    }

    companion object {
        /** Столько без новых событий — этап затянулся, пора подсказать. */
        const val STALL_MS = 9_000L

        /** События, которые двигают дело, даже если этап тот же (компьютер читает службу кусками). */
        private val PROGRESS = setOf(Ev.LINK_UP, Ev.BONDING, Ev.BONDED, Ev.HID_READ, Ev.SUBSCRIBED)
        /** События одной попытки подключения. */
        private val ATTEMPT = setOf(Ev.LINK_UP, Ev.BONDING, Ev.BONDED, Ev.HID_READ, Ev.SUBSCRIBED, Ev.HOST, Ev.LINK_DOWN, Ev.HOST_LOST)

        /** Следующий этап. Вперёд — только по событиям; назад — только если связь оборвалась. */
        fun next(s: Stage, ev: Ev): Stage = when (ev) {
            Ev.START -> Stage.STARTING
            Ev.STOP -> Stage.IDLE
            Ev.ADVERTISING -> if (s == Stage.STARTING || s == Stage.IDLE) Stage.VISIBLE else s
            Ev.LINK_UP -> upTo(s, Stage.LINKED)
            Ev.BONDING -> upTo(s, Stage.SECURING)
            Ev.BONDED, Ev.HID_READ, Ev.SUBSCRIBED -> upTo(s, Stage.SETTING_UP)
            Ev.HOST -> Stage.READY
            Ev.LINK_DOWN -> if (s.linking) Stage.VISIBLE else s
            Ev.HOST_LOST -> if (s == Stage.READY) Stage.VISIBLE else s
            Ev.SERVICES, Ev.INTERVAL, Ev.FIRST_MOVE -> s
        }

        /** Вперёд до [to], если ещё не там и не подключено. */
        private fun upTo(s: Stage, to: Stage): Stage = if (s == Stage.IDLE || s == Stage.READY || s.ordinal >= to.ordinal) s else to
    }
}
