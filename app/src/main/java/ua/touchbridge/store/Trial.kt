package ua.touchbridge.store

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

/*
 * Пробный Pro (1.7, только сборка play; решение Алексея 06.12.2026): 10 дней полного Pro с первого запуска,
 * потом остаётся бесплатная часть. После удаления и повторной установки пробный заново не начинается.
 *
 * Своего сервера у приложения нет, поэтому запись о пробном лежит в нескольких местах («слоях»). При каждом запуске
 * берём самое раннее начало из всех слоёв (и самое позднее виденное время, и самый большой отсчёт) и записываем итог
 * обратно во все:
 *  1. файл trial.xml в памяти приложения. Его — и только его — Android кладёт в резервную копию в аккаунте Google
 *     и переносит на новый телефон (res/xml/backup_rules.xml, data_extraction_rules.xml); при установке Android
 *     возвращает файл ещё до первого запуска;
 *  2. Block Store в Google Play services (только сборка play: Store.trialClouds). Переживает удаление приложения на
 *     этом же телефоне, если в телефоне включено резервное копирование Google; при блокировке экрана уходит в облако
 *     со сквозным шифрованием и возвращается на новом телефоне.
 * Ни один слой не уходит разработчику: это резервная копия самого пользователя.
 *
 * Перевод часов: назад — ничего не даёт (помним самое позднее время, которое видели, а прошедшее время считаем ещё и
 * по часам «с загрузки телефона», которые не переводятся); вперёд — только тратит пробный.
 *
 * Логика — на чистом Kotlin (часы и хранилища — интерфейсы), её проверяет TrialTest; внизу файла — адаптеры Android.
 */

/** Запись о пробном периоде — одна и та же во всех слоях. Время — мс по часам телефона. */
data class TrialRecord(
    /** Начало пробного. При слиянии слоёв побеждает самое раннее. */
    val start: Long,
    /** Самое позднее время часов, которое видело приложение (защита от перевода часов назад). */
    val seen: Long,
    /** Сколько пробного прошло по счёту приложения: время с загрузки телефона и ход часов только вперёд. */
    val used: Long,
) {
    /** Сколько пробного прошло: по счёту приложения или по часам от начала — что больше. */
    val elapsed: Long get() = maxOf(used, seen - start)

    /** Слияние слоёв: самое раннее начало, самое позднее виденное время, самый большой отсчёт. */
    fun merge(o: TrialRecord?): TrialRecord =
        if (o == null) this else TrialRecord(minOf(start, o.start), maxOf(seen, o.seen), maxOf(used, o.used))

    /** Эта запись (в каком-то слое) отстаёт от [now] так, что слой стоит перезаписать. */
    fun behind(now: TrialRecord, slack: Long): Boolean =
        now.start < start || now.seen - seen > slack || now.used - used > slack

    fun encode(): String = "$PREFIX$start:$seen:$used"

    companion object {
        private const val PREFIX = "tt1:"

        /** null — записи нет или она испорчена (такая не считается). */
        fun decode(s: String?): TrialRecord? {
            if (s == null || !s.startsWith(PREFIX)) return null
            val p = s.substring(PREFIX.length).split(':')
            if (p.size != 3) return null
            val start = p[0].toLongOrNull() ?: return null
            val seen = p[1].toLongOrNull() ?: return null
            val used = p[2].toLongOrNull() ?: return null
            if (start < Trial.MIN_VALID_CLOCK || seen < start || used < 0) return null
            return TrialRecord(start, seen, used)
        }
    }
}

/** Последний отсчёт на этом телефоне (часы, время с загрузки, номер загрузки). Только здесь, в копию не уходит. */
data class TrialMark(val wall: Long, val sinceBoot: Long, val boot: Long?) {
    fun encode(): String = "$wall:$sinceBoot:${boot ?: -1}"

    companion object {
        fun decode(s: String?): TrialMark? {
            val p = s?.split(':') ?: return null
            if (p.size != 3) return null
            val wall = p[0].toLongOrNull() ?: return null
            val since = p[1].toLongOrNull() ?: return null
            val boot = p[2].toLongOrNull() ?: return null
            return TrialMark(wall, since, boot.takeIf { it >= 0 })
        }
    }
}

/** Часы. В тестах — свои. */
interface TrialClock {
    /** Часы телефона, мс (их можно перевести). */
    fun now(): Long
    /** Время с загрузки телефона, мс, включая сон (переводом часов не меняется). */
    fun sinceBoot(): Long
    /** Номер загрузки телефона; null — неизвестен (Android 6). */
    fun boot(): Long?
}

/** Хранилище строки с чтением сразу (файл в памяти телефона). */
interface TrialStore {
    fun read(): String?
    fun write(value: String)
}

/** Хранилище с ответом позже (Block Store). ok = false — прочитать не удалось (тогда туда и не пишем). */
interface TrialCloud {
    fun read(done: (ok: Boolean, value: String?) -> Unit)
    fun write(value: String)
}

/** Сколько осталось. started = false — пробный ещё не начат (часы телефона явно неверны). */
data class TrialState(val started: Boolean, val leftMs: Long) {
    val active: Boolean get() = leftMs > 0
    val ended: Boolean get() = started && leftMs <= 0
    /** Целых дней с округлением вверх: 10 сразу после начала, 1 — в последние сутки, 0 — закончился. */
    val daysLeft: Int get() = if (leftMs <= 0) 0 else ((leftMs + Trial.DAY - 1) / Trial.DAY).toInt()
}

/**
 * Пробный период: слияние слоёв и отсчёт времени. [local] — запись (файл, который берёт резервная копия Android),
 * [mark] — последний отсчёт на этом телефоне, [clouds] — слои с ответом позже (Block Store).
 */
class Trial(
    private val clock: TrialClock,
    private val local: TrialStore,
    private val mark: TrialStore,
    private val clouds: List<TrialCloud> = emptyList(),
    days: Int = Pro.TRIAL_DAYS,
) {
    val lengthMs: Long = days * DAY

    @Volatile var record: TrialRecord? = null
        private set

    /** Что лежит в облачном слое (после удачного чтения). */
    private val cloudKnown = arrayOfNulls<TrialRecord>(clouds.size)
    private val cloudRead = BooleanArray(clouds.size)

    /** Запись изменилась по ответу облачного слоя (вызывается в его потоке). */
    @Volatile var onChange: (() -> Unit)? = null

    val state: TrialState
        get() = record.let { r -> if (r == null) TrialState(false, lengthMs) else TrialState(true, lengthMs - r.elapsed) }

    /** Отсчитать время с прошлого раза, слить с файлом, записать во все прочитанные слои. */
    @Synchronized
    fun tick(): TrialState {
        val w = clock.now()
        val e = clock.sinceBoot()
        val b = clock.boot()
        val wallOk = w >= MIN_VALID_CLOCK
        val inFile = TrialRecord.decode(local.read())
        val prev = TrialMark.decode(mark.read())
        val known = inFile?.merge(record) ?: record
        val r = if (known == null) {
            // часы явно неверны (сели и сбросились) — начнём, когда пойдут правильно; до тех пор Pro открыт
            if (!wallOk) return state
            TrialRecord(w, w, 0)
        } else {
            val step = when {
                // запись вернулась из резервной копии (переустановка, новый телефон): с последнего виденного времени
                prev == null -> if (wallOk) maxOf(0L, w - known.seen) else 0L
                // та же загрузка телефона: время с загрузки не переводится — сколько прошло, столько и считаем
                b != null && prev.boot == b && e >= prev.sinceBoot -> e - prev.sinceBoot
                // телефон перезагружали: по часам, только вперёд (назад перевели — ничего не прибавляем)
                wallOk && prev.wall > 0 -> maxOf(0L, w - prev.wall)
                else -> 0L
            }
            TrialRecord(known.start, if (wallOk) maxOf(known.seen, w) else known.seen, known.used + step)
        }
        mark.write(TrialMark(if (wallOk) w else 0L, e, b).encode())
        save(r, inFile)
        return state
    }

    /** Прочитать облачные слои; ответы сливаются с записью (самое раннее начало побеждает). */
    fun load() {
        for (i in clouds.indices) {
            try { clouds[i].read { ok, v -> offer(i, ok, v) } } catch (_: Exception) {}
        }
    }

    @Synchronized
    internal fun offer(i: Int, ok: Boolean, value: String?) {
        // не прочитали — туда и не пишем: иначе можно затереть более раннее начало, которого мы не видели
        if (!ok) return
        val c = TrialRecord.decode(value)
        cloudRead[i] = true
        cloudKnown[i] = c
        val before = record
        val r = before?.merge(c) ?: c ?: return
        save(r, TrialRecord.decode(local.read()))
        if (r != before) onChange?.invoke()
    }

    private fun save(r: TrialRecord, inFile: TrialRecord?) {
        record = r
        if (inFile != r) local.write(r.encode())
        for (i in clouds.indices) {
            if (!cloudRead[i]) continue
            val k = cloudKnown[i]
            if (k == null || k.behind(r, CLOUD_SLACK)) {
                try { clouds[i].write(r.encode()) } catch (_: Exception) {}
                cloudKnown[i] = r
            }
        }
    }

    companion object {
        const val DAY = 24L * 60 * 60 * 1000
        /** Раньше 1 января 2026 (UTC) часы телефона точно неверны: по таким часам пробный не начинаем и не считаем. */
        const val MIN_VALID_CLOCK = 1_767_225_600_000L
        /** Облачный слой перезаписываем, когда отсчёт ушёл вперёд больше чем на час (а более раннее начало — сразу). */
        const val CLOUD_SLACK = 60L * 60 * 1000
        /** Файл записи — единственное, что приложение отдаёт в резервную копию Android (res/xml/backup_rules.xml…). */
        const val FILE = "trial"
        const val KEY = "rec"
    }
}

/** Что показывать о Pro — из покупки и пробного (чистая функция, проверяется тестами). */
data class ProView(val owned: Boolean, val trialDaysLeft: Int, val trialEndedUnseen: Boolean, val unlocked: Boolean) {
    companion object {
        /**
         * [free] — сборка с GitHub (Pro всем, пробного нет). [purchasesKnown] — Play уже ответил о покупках (или
         * ждать перестали): до этого сообщение о конце пробного не показываем — вдруг Pro куплен, а после
         * переустановки покупка ещё не пришла.
         */
        fun of(free: Boolean, owned: Boolean, trial: TrialState?, endSeen: Boolean, purchasesKnown: Boolean): ProView = when {
            free -> ProView(owned = true, trialDaysLeft = 0, trialEndedUnseen = false, unlocked = true)
            owned -> ProView(owned = true, trialDaysLeft = 0, trialEndedUnseen = false, unlocked = true)
            trial == null -> ProView(owned = false, trialDaysLeft = 0, trialEndedUnseen = false, unlocked = false)
            else -> ProView(
                owned = false, trialDaysLeft = trial.daysLeft,
                trialEndedUnseen = trial.ended && !endSeen && purchasesKnown, unlocked = trial.active,
            )
        }
    }
}

// ---- адаптеры Android

/** Часы Android: System.currentTimeMillis, elapsedRealtime и номер загрузки (Settings.Global.BOOT_COUNT, Android 7+). */
class AndroidTrialClock(ctx: Context) : TrialClock {
    private val cr = ctx.applicationContext.contentResolver
    override fun now(): Long = System.currentTimeMillis()
    override fun sinceBoot(): Long = SystemClock.elapsedRealtime()
    override fun boot(): Long? = if (Build.VERSION.SDK_INT < 24) null else try {
        Settings.Global.getInt(cr, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }?.toLong()
    } catch (_: Exception) { null }
}

/** Строка в SharedPreferences. */
class PrefsTrialStore(private val sp: SharedPreferences, private val key: String) : TrialStore {
    override fun read(): String? = try { sp.getString(key, null) } catch (_: Exception) { null }
    override fun write(value: String) { sp.edit().putString(key, value).apply() }

    companion object {
        /** Файл trial.xml — тот, что уходит в резервную копию. */
        fun record(ctx: Context) = PrefsTrialStore(ctx.applicationContext.getSharedPreferences(Trial.FILE, Context.MODE_PRIVATE), Trial.KEY)
    }
}
