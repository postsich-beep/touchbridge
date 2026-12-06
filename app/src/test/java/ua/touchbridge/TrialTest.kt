package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.store.ProView
import ua.touchbridge.store.Trial
import ua.touchbridge.store.TrialClock
import ua.touchbridge.store.TrialCloud
import ua.touchbridge.store.TrialRecord
import ua.touchbridge.store.TrialState
import ua.touchbridge.store.TrialStore
import java.io.File

/** Пробный Pro (1.7): начало, дни, конец, перевод часов, слои хранения, сборка github. */
class TrialTest {
    private val day = Trial.DAY
    private val hour = 60L * 60 * 1000

    /** 6 декабря 2026, 12:00 UTC. */
    private val t0 = 1_796_558_400_000L

    class Clock(var wall: Long, var since: Long = 5_000L, var bootN: Long? = 7L) : TrialClock {
        override fun now() = wall
        override fun sinceBoot() = since
        override fun boot() = bootN
        /** Идёт время: и часы, и время с загрузки. */
        fun pass(ms: Long) { wall += ms; since += ms }
        /** Телефон выключили на [offMs] и включили. */
        fun reboot(offMs: Long) { wall += offMs; since = 3_000L; bootN = bootN?.plus(1) }
    }

    class Mem(var v: String? = null) : TrialStore {
        var writes = 0
        override fun read() = v
        override fun write(value: String) { v = value; writes++ }
    }

    /** Облачный слой: отвечает сразу или по [answer]; fail — чтение не удалось. */
    class Cloud(var v: String? = null, private val fail: Boolean = false, private val instant: Boolean = true) : TrialCloud {
        val written = mutableListOf<String>()
        private var waiting: ((Boolean, String?) -> Unit)? = null
        override fun read(done: (ok: Boolean, value: String?) -> Unit) {
            if (instant) done(!fail, if (fail) null else v) else waiting = done
        }
        fun answer() { waiting?.invoke(!fail, if (fail) null else v); waiting = null }
        override fun write(value: String) { v = value; written += value }
    }

    private fun trial(c: Clock, local: Mem = Mem(), mark: Mem = Mem(), clouds: List<TrialCloud> = emptyList()) =
        Trial(c, local, mark, clouds)

    private fun rec(s: String?) = TrialRecord.decode(s)!!

    // ---- начало и дни

    @Test fun startsOnFirstRun() {
        val c = Clock(t0)
        val local = Mem()
        val s = trial(c, local).tick()
        assertTrue(s.started)
        assertTrue(s.active)
        assertFalse(s.ended)
        assertEquals(10, s.daysLeft)
        assertEquals(t0, rec(local.v).start)
    }

    @Test fun daysLeftRoundUpAndEnd() {
        val c = Clock(t0)
        val t = trial(c)
        t.tick()
        c.pass(hour); assertEquals(10, t.tick().daysLeft)
        c.pass(3 * day + 11 * hour); assertEquals(7, t.tick().daysLeft) // прошло 3,5 дня
        c.pass(5 * day + 12 * hour); assertEquals(1, t.tick().daysLeft) // 9 дней
        c.pass(day - 1); assertEquals(1, t.tick().daysLeft)
        c.pass(1)
        val end = t.tick()
        assertEquals(0, end.daysLeft)
        assertFalse(end.active)
        assertTrue(end.ended)
        c.pass(30 * day)
        assertTrue(t.tick().ended)
    }

    @Test fun newProcessContinuesFromFiles() {
        val c = Clock(t0)
        val local = Mem(); val mark = Mem()
        trial(c, local, mark).tick()
        c.pass(4 * day)
        // процесс убили и запустили заново — новая Trial читает файлы
        assertEquals(6, trial(c, local, mark).tick().daysLeft)
    }

    // ---- перевод часов

    @Test fun clockBackDuringTrialGivesNothing() {
        val c = Clock(t0)
        val t = trial(c)
        t.tick()
        c.pass(5 * day)
        assertEquals(5, t.tick().daysLeft)
        c.wall -= 30 * day // перевели на месяц назад
        assertEquals(5, t.tick().daysLeft)
        c.pass(2 * day) // живут с переведёнными часами — время с загрузки всё равно идёт
        assertEquals(3, t.tick().daysLeft)
    }

    @Test fun clockBackBetweenRunsStillCounted() {
        // закрыли приложение, перевели часы назад на 5 дней и прожили 5 дней — по часам «прошло 0», но телефон не
        // перезагружали: время с загрузки показывает правду
        val c = Clock(t0)
        val t = trial(c)
        t.tick()
        c.wall -= 5 * day
        c.pass(5 * day)
        assertEquals(5, t.tick().daysLeft)
    }

    @Test fun clockBackAfterEndDoesNotRevive() {
        val c = Clock(t0)
        val local = Mem(); val mark = Mem()
        val t = trial(c, local, mark)
        t.tick()
        c.pass(11 * day)
        assertTrue(t.tick().ended)
        c.wall -= 20 * day
        assertTrue(t.tick().ended)
        c.reboot(0); c.wall -= 5 * day // и после перезагрузки с часами ещё дальше в прошлом
        assertTrue(trial(c, local, mark).tick().ended)
    }

    @Test fun clockForwardAtStartThenBackGivesNothing() {
        // начали пробный с часами на 2099 год и вернули часы — пробный не «замерзает» до 2099-го
        val c = Clock(4_070_908_800_000L)
        val local = Mem(); val mark = Mem()
        val t = trial(c, local, mark)
        assertEquals(10, t.tick().daysLeft)
        c.wall = t0
        c.pass(day)
        assertEquals(9, t.tick().daysLeft)
        c.reboot(2 * day) // перезагрузка: по часам (уже верным) прошло 2 дня
        assertEquals(7, trial(c, local, mark).tick().daysLeft)
        c.pass(7 * day)
        assertTrue(trial(c, local, mark).tick().ended)
    }

    @Test fun rebootCountsClockForwardOnly() {
        val c = Clock(t0)
        val local = Mem(); val mark = Mem()
        trial(c, local, mark).tick()
        c.reboot(2 * day)
        assertEquals(8, trial(c, local, mark).tick().daysLeft)
        c.reboot(0); c.wall -= 3 * day // выключили и включили с часами на 3 дня назад
        assertEquals(8, trial(c, local, mark).tick().daysLeft)
    }

    @Test fun clockForwardOnlySpendsTrial() {
        val c = Clock(t0)
        val t = trial(c)
        t.tick()
        c.wall += 20 * day
        assertTrue(t.tick().ended)
        c.wall -= 20 * day
        assertTrue(t.tick().ended)
    }

    @Test fun androidSixWithoutBootNumber() {
        val c = Clock(t0, bootN = null)
        val local = Mem(); val mark = Mem()
        trial(c, local, mark).tick()
        c.pass(3 * day)
        assertEquals(7, trial(c, local, mark).tick().daysLeft)
        c.wall -= 10 * day
        assertEquals(7, trial(c, local, mark).tick().daysLeft)
    }

    @Test fun brokenClockDoesNotStartTrial() {
        val c = Clock(0L) // часы сбросились на 1970
        val local = Mem()
        val t = trial(c, local)
        val s = t.tick()
        assertFalse(s.started)
        assertTrue(s.active)
        assertEquals(10, s.daysLeft)
        assertNull(local.v)
        c.wall = t0
        assertEquals(10, t.tick().daysLeft)
        assertEquals(t0, rec(local.v).start)
    }

    // ---- слои: самое раннее начало побеждает

    @Test fun earlierStartInCloudWins() {
        val c = Clock(t0)
        val local = Mem()
        val cloud = Cloud(TrialRecord(t0 - 6 * day, t0 - 6 * day, 0).encode())
        val t = trial(c, local, clouds = listOf(cloud))
        assertEquals(10, t.tick().daysLeft) // облако ещё не спрашивали
        var changed = 0
        t.onChange = { changed++ }
        t.load()
        assertEquals(1, changed)
        assertEquals(4, t.state.daysLeft)
        assertEquals(t0 - 6 * day, rec(local.v).start) // записано в файл
        assertEquals(t0 - 6 * day, rec(cloud.v).start) // и в облако (с новым «виденным» временем)
        assertEquals(t0, rec(cloud.v).seen)
    }

    @Test fun earlierStartInFileWins() {
        val c = Clock(t0)
        val local = Mem(TrialRecord(t0 - 8 * day, t0 - 8 * day, 0).encode()) // файл вернула резервная копия
        val cloud = Cloud(TrialRecord(t0 - 2 * day, t0 - 2 * day, 0).encode())
        val t = trial(c, local, clouds = listOf(cloud))
        assertEquals(2, t.tick().daysLeft)
        t.load()
        assertEquals(2, t.state.daysLeft)
        assertEquals(t0 - 8 * day, rec(cloud.v).start) // облако получило более раннее начало
    }

    @Test fun reinstallRestoresFromCloud() {
        // удалили и поставили заново: файла нет, Block Store помнит начало 4 дня назад
        val c = Clock(t0)
        val local = Mem()
        val cloud = Cloud(TrialRecord(t0 - 4 * day, t0 - day, 3 * day).encode(), instant = false)
        val t = trial(c, local, clouds = listOf(cloud))
        assertEquals(10, t.tick().daysLeft)
        t.load()
        c.pass(2 * hour); t.tick()
        assertTrue("до ответа облака туда не пишем", cloud.written.isEmpty())
        cloud.answer()
        assertEquals(6, t.state.daysLeft)
        assertEquals(t0 - 4 * day, rec(local.v).start)
    }

    @Test fun reinstallAfterEndStaysEnded() {
        val c = Clock(t0)
        val cloud = Cloud(TrialRecord(t0 - 40 * day, t0 - 25 * day, 10 * day).encode())
        val t = trial(c, Mem(), clouds = listOf(cloud))
        t.tick(); t.load()
        assertTrue(t.state.ended)
        // и с часами, переведёнными назад до начала пробного
        val c2 = Clock(t0 - 60 * day)
        val t2 = trial(c2, Mem(), clouds = listOf(Cloud(cloud.v)))
        t2.tick(); t2.load()
        assertTrue(t2.state.ended)
    }

    @Test fun usedCounterSurvivesReinstall() {
        // по часам от начала прошло 2 дня, а по счёту приложения — 8 (часы переводили): после переустановки — 8
        val c = Clock(t0)
        val cloud = Cloud(TrialRecord(t0 - 2 * day, t0 - 2 * day, 8 * day).encode())
        val t = trial(c, Mem(), clouds = listOf(cloud))
        t.tick(); t.load()
        assertEquals(2, t.state.daysLeft)
        // начинали с часами на 2099 год и переустановили с верными часами — пробный закончен
        val c2 = Clock(t0)
        val t2 = trial(c2, Mem(), clouds = listOf(Cloud(TrialRecord(4_070_908_800_000L, 4_070_908_800_000L, day).encode())))
        t2.tick(); t2.load()
        assertTrue(t2.state.ended)
    }

    @Test fun backupFileWithoutMarkCountsGap() {
        // резервная копия вернула файл (переустановка через 5 дней после последнего запуска), отметки нет
        val c = Clock(t0)
        val local = Mem(TrialRecord(t0 - 7 * day, t0 - 5 * day, 2 * day).encode())
        assertEquals(3, trial(c, local).tick().daysLeft)
        assertEquals(7 * day, rec(local.v).used)
    }

    @Test fun failedCloudReadIsNeverOverwritten() {
        val c = Clock(t0)
        val cloud = Cloud(TrialRecord(t0 - 5 * day, t0 - 5 * day, 0).encode(), fail = true)
        val t = trial(c, Mem(), clouds = listOf(cloud))
        t.tick(); t.load()
        c.pass(3 * hour); t.tick()
        assertTrue(cloud.written.isEmpty())
        assertEquals(t0 - 5 * day, rec(cloud.v).start)
    }

    @Test fun emptyCloudGetsRecord() {
        val c = Clock(t0)
        val cloud = Cloud(null)
        val t = trial(c, Mem(), clouds = listOf(cloud))
        t.tick(); t.load()
        assertEquals(1, cloud.written.size)
        assertEquals(t0, rec(cloud.v).start)
    }

    @Test fun cloudWrittenRarely() {
        val c = Clock(t0)
        val cloud = Cloud(null)
        val t = trial(c, Mem(), clouds = listOf(cloud))
        t.tick(); t.load()
        c.pass(10 * 60 * 1000L); t.tick()
        c.pass(10 * 60 * 1000L); t.tick()
        assertEquals("отсчёт ушёл меньше чем на час — облако не трогаем", 1, cloud.written.size)
        c.pass(2 * hour); t.tick()
        assertEquals(2, cloud.written.size)
    }

    @Test fun corruptRecordsIgnored() {
        assertNull(TrialRecord.decode(null))
        assertNull(TrialRecord.decode(""))
        assertNull(TrialRecord.decode("garbage"))
        assertNull(TrialRecord.decode("tt1:1:2"))
        assertNull(TrialRecord.decode("tt1:a:b:c"))
        assertNull(TrialRecord.decode("tt1:0:0:0")) // 1970 — так пробный не начинается
        assertNull(TrialRecord.decode("tt1:$t0:${t0 - 1}:0")) // «видели» раньше начала
        assertNull(TrialRecord.decode("tt1:$t0:$t0:-5"))
        val r = TrialRecord(t0, t0 + day, 2 * day)
        assertEquals(r, TrialRecord.decode(r.encode()))
        // испорченный файл — как будто записи нет: пробный начинается, файл переписан
        val local = Mem("tt1:xx")
        assertEquals(10, trial(Clock(t0), local).tick().daysLeft)
        assertNotNull(TrialRecord.decode(local.v))
    }

    @Test fun mergeTakesEarliestStart() {
        val a = TrialRecord(t0, t0 + 2 * day, day)
        val b = TrialRecord(t0 - day, t0 + day, 3 * day)
        val m = a.merge(b)
        assertEquals(TrialRecord(t0 - day, t0 + 2 * day, 3 * day), m)
        assertEquals(m, b.merge(a))
        assertEquals(a, a.merge(null))
    }

    // ---- состояние Pro

    @Test fun proViewGithubBuild() {
        assertTrue(ua.touchbridge.store.Store.FREE) // тесты собираются со сборкой github
        val v = ProView.of(free = true, owned = false, trial = TrialState(true, 0), endSeen = false, purchasesKnown = true)
        assertTrue(v.owned)
        assertEquals(0, v.trialDaysLeft)
        assertFalse(v.trialEndedUnseen)
        assertTrue(v.unlocked)
    }

    @Test fun proViewTrialAndPurchase() {
        val active = TrialState(true, 3 * day + 1)
        val inTrial = ProView.of(false, owned = false, trial = active, endSeen = false, purchasesKnown = true)
        assertTrue(inTrial.unlocked)
        assertFalse(inTrial.owned)
        assertEquals(4, inTrial.trialDaysLeft)
        // купили во время пробного — owned, пробный больше не показываем
        val bought = ProView.of(false, owned = true, trial = active, endSeen = false, purchasesKnown = true)
        assertTrue(bought.owned)
        assertTrue(bought.unlocked)
        assertEquals(0, bought.trialDaysLeft)
        // куплено после конца пробного — сообщения о конце нет
        val boughtLate = ProView.of(false, owned = true, trial = TrialState(true, -day), endSeen = false, purchasesKnown = true)
        assertFalse(boughtLate.trialEndedUnseen)
        assertTrue(boughtLate.unlocked)
    }

    @Test fun proViewTrialEndAndSeenFlag() {
        val ended = TrialState(true, -1)
        val v = ProView.of(false, owned = false, trial = ended, endSeen = false, purchasesKnown = true)
        assertFalse(v.unlocked)
        assertEquals(0, v.trialDaysLeft)
        assertTrue(v.trialEndedUnseen)
        assertFalse(ProView.of(false, false, ended, endSeen = true, purchasesKnown = true).trialEndedUnseen)
        // Play ещё не ответил о покупках (после переустановки) — о конце пробного пока молчим
        assertFalse(ProView.of(false, false, ended, endSeen = false, purchasesKnown = false).trialEndedUnseen)
        // пробный не начат (часы неверны) — Pro открыт, сообщения нет
        val notStarted = ProView.of(false, false, TrialState(false, 10 * day), endSeen = false, purchasesKnown = true)
        assertTrue(notStarted.unlocked)
        assertFalse(notStarted.trialEndedUnseen)
    }

    // ---- резервная копия: только файл пробного

    @Test fun backupHoldsOnlyTrialFile() {
        assertEquals("trial", Trial.FILE)
        val xml = File(SrcTree.root, "app/src/main/res/xml")
        for (name in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val text = File(xml, name).readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            val includes = Regex("<include\\s+([^>]*)/>").findAll(text).map { it.groupValues[1] }.toList()
            assertTrue("$name: есть include", includes.isNotEmpty())
            for (inc in includes) {
                assertTrue("$name: $inc", inc.contains("domain=\"sharedpref\"") && inc.contains("path=\"${Trial.FILE}.xml\""))
            }
            assertFalse("$name: без exclude-логики", text.contains("<exclude"))
        }
        val dx = File(xml, "data_extraction_rules.xml").readText()
        assertTrue(dx.contains("<cloud-backup>") && dx.contains("<device-transfer>"))
        val manifest = File(SrcTree.root, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertFalse("свой агент копирования копировал бы всё подряд", manifest.contains("android:backupAgent"))
    }
}
