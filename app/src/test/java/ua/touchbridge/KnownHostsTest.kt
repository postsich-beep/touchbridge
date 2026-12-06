package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.HostPolicy
import ua.touchbridge.pad.HostPolicy.Act
import ua.touchbridge.pad.HostPolicy.State
import ua.touchbridge.pad.KnownHosts
import java.util.TimeZone

/** 1.7: «Ваши компьютеры» — список, бесплатный компьютер и Pro, решение «кем стать» для компьютера на связи. */
class KnownHostsTest {
    private val pc = "AA:BB:CC:DD:EE:01"
    private val mac = "AA:BB:CC:DD:EE:02"
    private val tv = "AA:BB:CC:DD:EE:03"
    private val le = KnownHosts.LE

    private fun two(): KnownHosts = KnownHosts().apply {
        touch(mac, "MacBook", le, 1_000)
        touch(pc, "DESKTOP-J0NNR8F", le, 2_000)   // последний — первым
    }

    @Test fun lastUsedFirstAndSurvivesSaving() {
        val k = two()
        assertEquals(listOf(pc, mac), k.all().map { it.addr })
        k.touch(mac.lowercase(), "MacBook Air", le, 3_000)
        assertEquals(listOf(mac, pc), k.all().map { it.addr })
        assertEquals("MacBook Air", k.get(mac)!!.name)
        assertEquals(3_000L, k.get(mac)!!.last)
        val back = KnownHosts(k.format())
        assertEquals(k.all(), back.all())
    }

    @Test fun oddNamesAreStoredSafely() {
        val k = KnownHosts()
        k.touch(pc, "Ноутбук\tАлексея\\2", le, 5)
        k.touch(tv, "", KnownHosts.CLASSIC, 6)          // имени нет — адрес
        k.remove(mac)                                    // не было в списке — не прячется
        val back = KnownHosts(k.format())
        assertEquals("Ноутбук Алексея\\2", back.get(pc)!!.name)
        assertEquals(tv, back.get(tv)!!.name)
        assertEquals(KnownHosts.CLASSIC, back.get(tv)!!.link)
        assertFalse(back.isHidden(mac))
        // мусор в сохранённой строке не ломает разбор
        val junk = KnownHosts("v1\nA\t\tle\t1\tx\nZZZ\nA\t$pc\tle\tnot-a-number\tPC\nA\t$pc\tle\t9\tdup\nH\t")
        assertEquals(1, junk.all().size)
        assertEquals(0L, junk.get(pc)!!.last)
        assertEquals("PC", junk.get(pc)!!.name)
    }

    @Test fun listIsCapped() {
        val k = KnownHosts()
        for (i in 0 until KnownHosts.MAX + 3) k.touch("00:00:00:00:00:%02X".format(i), "PC $i", le, i.toLong() + 1)
        assertEquals(KnownHosts.MAX, k.all().size)
        assertEquals("PC ${KnownHosts.MAX + 2}", k.all().first().name)
    }

    @Test fun removeHidesUntilUsedAgain() {
        val k = two()
        assertTrue(k.remove(pc))
        assertNull(k.get(pc))
        assertTrue(k.isHidden(pc))
        // сам подключился — не добавляется молча
        assertFalse(k.note(pc, "DESKTOP", le))
        // выбрали снова (или сопрягли заново) — в списке и не спрятан
        k.touch(pc, "DESKTOP-J0NNR8F", le, 9_000)
        assertFalse(k.isHidden(pc))
        assertEquals(pc, k.all().first().addr)
        // сопряжение стёрто — забыть совсем
        k.remove(mac)
        assertTrue(k.forget(mac))
        assertFalse(k.isHidden(mac))
        assertTrue(KnownHosts(k.format()).all().map { it.addr } == listOf(pc))
    }

    @Test fun temporaryAddressEntryIsReplaced() {
        // Mac впервые подключился под временным адресом, потом — под постоянным
        val rpa = "5A:11:22:33:44:55"
        val k = KnownHosts()
        k.touch(rpa, "MacBook", le, 1_000)
        k.touch(pc, "DESKTOP", le, 2_000)
        k.touch(mac, "MacBook", le, 3_000, bonded = setOf(pc, mac))
        assertEquals(listOf(mac, pc), k.all().map { it.addr })
        // без сведений о сопряжении — ничего не удаляем
        val k2 = KnownHosts().apply { touch(rpa, "MacBook", le, 1_000); touch(mac, "MacBook", le, 2_000) }
        assertEquals(2, k2.all().size)
    }

    @Test fun freeSlotIsTheLastUsedStillPaired() {
        val k = two()
        assertEquals(pc, k.slot()!!.addr)
        assertTrue(k.usable(pc, pro = false))
        assertFalse(k.usable(mac, pro = false))
        assertTrue(k.usable(mac, pro = true))
        // сопряжение с последним стёрли на телефоне — бесплатный компьютер следующий
        assertEquals(mac, k.slot(bonded = setOf(mac))!!.addr)
        assertTrue(k.usable(mac, pro = false, bonded = setOf(mac)))
        // пустой список — любой
        assertTrue(KnownHosts().usable(tv, pro = false))
    }

    @Test fun seedAndNote() {
        val k = KnownHosts()
        assertTrue(k.seed(pc, "DESKTOP", le))
        assertFalse(k.seed(pc, "DESKTOP", le))
        assertTrue(k.note(mac, null, le))
        assertEquals(listOf(pc, mac), k.all().map { it.addr })
        assertEquals(0L, k.get(mac)!!.last)
        assertEquals(mac, k.get(mac)!!.name)
    }

    // ------------------------------------------------------------ кем стать для компьютера на связи

    @Test fun decideFree() {
        val k = two()
        // свой компьютер: подписан — сразу мышь; подписка потерялась — подписать самим сразу
        assertEquals(Act.HOST, HostPolicy.decide(pc, subscribed = true, fresh = false, hosts = k, pro = false, target = null))
        assertEquals(Act.ADOPT_NOW, HostPolicy.decide(pc, subscribed = false, fresh = false, hosts = k, pro = false, target = null))
        // второй компьютер бесплатно — только «рядом» (Pro)
        assertEquals(Act.STANDBY, HostPolicy.decide(mac, subscribed = true, fresh = false, hosts = k, pro = false, target = null))
        // незнакомый подписанный (из прошлых версий) при своём компьютере — тоже рядом
        assertEquals(Act.STANDBY, HostPolicy.decide(tv, subscribed = true, fresh = false, hosts = k, pro = false, target = null))
        // список пуст — любой (как раньше)
        assertEquals(Act.HOST, HostPolicy.decide(tv, subscribed = true, fresh = false, hosts = KnownHosts(), pro = false, target = null))
        assertEquals(Act.ADOPT_LATER, HostPolicy.decide(tv, subscribed = false, fresh = false, hosts = KnownHosts(), pro = false, target = null))
        // человек только что добавил новый компьютер — принимаем и бесплатно
        assertEquals(Act.HOST, HostPolicy.decide(tv, subscribed = true, fresh = true, hosts = k, pro = false, target = null))
        assertEquals(Act.ADOPT_LATER, HostPolicy.decide(tv, subscribed = false, fresh = true, hosts = k, pro = false, target = null))
    }

    @Test fun decidePro() {
        val k = two()
        assertEquals(Act.HOST, HostPolicy.decide(mac, subscribed = true, fresh = false, hosts = k, pro = true, target = null))
        assertEquals(Act.HOST, HostPolicy.decide(tv, subscribed = true, fresh = false, hosts = k, pro = true, target = null))
        assertEquals(Act.ADOPT_LATER, HostPolicy.decide(tv, subscribed = false, fresh = false, hosts = k, pro = true, target = null))
        // выбрали в списке Mac — компьютер ждёт «рядом», Mac — мышь, даже без подписки
        assertEquals(Act.STANDBY, HostPolicy.decide(pc, subscribed = true, fresh = false, hosts = k, pro = true, target = mac))
        assertEquals(Act.HOST, HostPolicy.decide(mac, subscribed = true, fresh = false, hosts = k, pro = true, target = mac.lowercase()))
        assertEquals(Act.ADOPT_NOW, HostPolicy.decide(mac, subscribed = false, fresh = false, hosts = k, pro = true, target = mac))
        // убранный сам не становится мышью; выбранный — становится
        k.remove(pc)
        assertEquals(Act.STANDBY, HostPolicy.decide(pc, subscribed = true, fresh = false, hosts = k, pro = true, target = null))
        assertEquals(Act.HOST, HostPolicy.decide(pc, subscribed = true, fresh = false, hosts = k, pro = true, target = pc))
    }

    @Test fun waitForTheRightComputer() {
        val k = two()
        k.touch(tv, "BRAVIA", KnownHosts.CLASSIC, 500)   // самый свежий — классический ТВ
        val bonded = setOf(pc, mac, tv)
        // бесплатно: свой компьютер, только если он этого способа
        assertNull(HostPolicy.waitFor(k, le, pro = false, target = null, bonded = bonded))
        assertEquals(tv, HostPolicy.waitFor(k, KnownHosts.CLASSIC, pro = false, target = null, bonded = bonded)!!.addr)
        // Pro: последний этого способа
        assertEquals(pc, HostPolicy.waitFor(k, le, pro = true, target = null, bonded = bonded)!!.addr)
        assertEquals(mac, HostPolicy.waitFor(k, le, pro = true, target = null, bonded = setOf(mac))!!.addr)
        // выбранный — всегда он
        assertEquals(mac, HostPolicy.waitFor(k, le, pro = true, target = mac, bonded = bonded)!!.addr)
        assertNull(HostPolicy.waitFor(KnownHosts(), le, pro = true, target = null, bonded = null))
    }

    @Test fun rowsForTheScreen() {
        val k = two()
        k.touch(tv, "BRAVIA", KnownHosts.CLASSIC, 3_000)
        k.remove(mac)
        val bonded = setOf(pc, mac, tv)
        // бесплатно: свой (ТВ) — без замка; остальные — Pro; убранный Mac рядом — в конце, тоже Pro
        val free = HostPolicy.rows(k, pro = false, host = null, nearby = setOf(mac), bonded = bonded, names = mapOf(mac to "MacBook"))
        assertEquals(listOf(tv, pc, mac), free.map { it.addr })
        assertEquals(listOf(false, true, true), free.map { it.locked })
        assertEquals(State.NEARBY, free[2].state)
        assertEquals("MacBook", free[2].name)
        assertFalse(free[2].removable)
        // Pro, подключён компьютер: он не убирается и без замка
        val pro = HostPolicy.rows(k, pro = true, host = pc.lowercase(), nearby = emptySet(), bonded = bonded)
        assertEquals(listOf(tv, pc), pro.map { it.addr })
        assertEquals(State.CONNECTED, pro[1].state)
        assertFalse(pro[1].removable)
        assertTrue(pro[0].removable)
        assertTrue(pro.none { it.locked })
        // сопряжение с ТВ стёрто — его не показываем
        assertEquals(listOf(pc), HostPolicy.rows(k, pro = true, host = null, nearby = emptySet(), bonded = setOf(pc)).map { it.addr })
        // бесплатно подключённый «чужой» (только что добавленный) — без замка
        val k2 = two()
        val r2 = HostPolicy.rows(k2, pro = false, host = mac, nearby = setOf(pc), bonded = null)
        assertEquals(listOf(false, false), r2.map { it.locked })
        assertEquals(State.NEARBY, r2.first { it.addr == pc }.state)
    }

    @Test fun whenLabels() {
        val tz = TimeZone.getTimeZone("Europe/Kyiv")
        val noon = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 6, 12, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        assertEquals(KnownHosts.When.NEVER, KnownHosts.whenOf(0, noon, tz))
        assertEquals(KnownHosts.When.JUST_NOW, KnownHosts.whenOf(noon - 60_000, noon, tz))
        assertEquals(KnownHosts.When.TODAY, KnownHosts.whenOf(noon - 3 * 3600_000L, noon, tz))
        assertEquals(KnownHosts.When.YESTERDAY, KnownHosts.whenOf(noon - 13 * 3600_000L, noon, tz))
        assertEquals(KnownHosts.When.EARLIER, KnownHosts.whenOf(noon - 40 * 3600_000L, noon, tz))
        // 1 января — «вчера» 31 декабря прошлого года
        val jan1 = java.util.Calendar.getInstance(tz).apply { set(2027, 0, 1, 9, 0, 0) }.timeInMillis
        assertEquals(KnownHosts.When.YESTERDAY, KnownHosts.whenOf(jan1 - 12 * 3600_000L, jan1, tz))
    }
}
