package ua.touchbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.pad.BtNamePlan
import ua.touchbridge.pad.CccStore
import ua.touchbridge.pad.ConnWatch
import ua.touchbridge.pad.Hid
import ua.touchbridge.pad.HidGatt
import ua.touchbridge.pad.HidPace
import ua.touchbridge.pad.LinkPace
import ua.touchbridge.pad.LeQueue

/** 1.3: Bluetooth LE-мышь (HID over GATT) и подключение к компьютеру — всё, что проверяется без телефона. */
class HidGattTest {

    /** Биты входных отчётов по номерам — из самого дескриптора (Report Size × Report Count у каждого Input). */
    private fun inputBits(d: ByteArray): Map<Int, Int> {
        val bits = LinkedHashMap<Int, Int>()
        var size = 0; var count = 0; var id = 0
        var i = 0
        while (i < d.size) {
            val b = d[i].toInt() and 0xFF
            val n = when (b and 3) { 3 -> 4; else -> b and 3 }
            var v = 0
            for (k in 0 until n) v = v or ((d[i + 1 + k].toInt() and 0xFF) shl (8 * k))
            when (b and 0xFC) {
                0x74 -> size = v
                0x94 -> count = v
                0x84 -> { id = v; bits.putIfAbsent(id, 0) }
                0x80 -> bits[id] = (bits[id] ?: 0) + size * count
            }
            i += 1 + n
        }
        return bits
    }

    @Test fun everyReportGetsItsOwnCharacteristic() {
        assertEquals(listOf(Hid.ID_MOUSE, Hid.ID_CONSUMER, Hid.ID_KEYBOARD), HidGatt.reportIds(Hid.DESCRIPTOR))
    }

    @Test fun reportLengthsMatchTheDescriptor() {
        val bits = inputBits(Hid.DESCRIPTOR)
        for (id in HidGatt.reportIds(Hid.DESCRIPTOR)) {
            assertEquals("отчёт $id: целое число байт", 0, bits.getValue(id) % 8)
            assertEquals("длина отчёта $id", bits.getValue(id) / 8, HidGatt.reportLength(id))
        }
    }

    @Test fun fixedValues() {
        assertArrayEquals(byteArrayOf(0x11, 0x01, 0x00, 0x02), HidGatt.HID_INFO_VALUE)
        assertEquals(7, HidGatt.PNP_ID_VALUE.size)
        assertArrayEquals(byteArrayOf(3, 1), HidGatt.reportRef(3))
        assertEquals("00001812-0000-1000-8000-00805f9b34fb", HidGatt.HID_SERVICE.toString())
        assertEquals("00002a4d-0000-1000-8000-00805f9b34fb", HidGatt.REPORT.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", HidGatt.CCCD.toString())
    }

    /** Report Map длиннее одного пакета: компьютер читает его кусками с отступом. */
    @Test fun longReadsBySlices() {
        val map = Hid.DESCRIPTOR
        val got = ArrayList<Byte>()
        var off = 0
        while (true) {
            val part = HidGatt.slice(map, off)!!.take(22)
            if (part.isEmpty()) break
            got.addAll(part); off += part.size
        }
        assertArrayEquals(map, got.toByteArray())
        assertEquals(0, HidGatt.slice(map, map.size)!!.size)
        assertNull(HidGatt.slice(map, map.size + 1))
        assertNull(HidGatt.slice(map, -1))
    }

    @Test fun subscriptionValue() {
        assertTrue(HidGatt.notifyOn(byteArrayOf(1, 0)))
        assertFalse(HidGatt.notifyOn(byteArrayOf(0, 0)))
        assertFalse("индикации мышь не шлёт", HidGatt.notifyOn(byteArrayOf(2, 0)))
        assertFalse(HidGatt.notifyOn(null))
        assertFalse(HidGatt.notifyOn(ByteArray(0)))
        assertArrayEquals(byteArrayOf(1, 0), HidGatt.cccValue(true))
    }

    @Test fun queueWaitsForSentAndKeepsOrder() {
        val q = LeQueue(watchdogMs = 500)
        assertTrue(q.idle(0))
        q.push(1, byteArrayOf(1)); q.push(1, byteArrayOf(0))
        assertFalse("в очереди есть кнопки — движение ждёт", q.idle(0))
        val first = q.poll()!!
        q.sent(first, 10)
        assertFalse("одно уведомление в пути — следующее ждёт", q.free(20))
        assertFalse(q.done(true))
        assertTrue(q.free(20))
        val second = q.poll()!!
        q.sent(second, 30)
        // стек сообщил, что не ушло (перегрузка) — тот же отчёт снова первым: отпускание кнопки не теряется
        assertFalse(q.done(false))
        assertArrayEquals(byteArrayOf(0), q.poll()!!.data)
        assertArrayEquals(byteArrayOf(1), first.data)
        assertTrue(q.isEmpty)
    }

    @Test fun queueDoesNotWaitForeverForSent() {
        val q = LeQueue(watchdogMs = 500)
        q.sent(LeQueue.Item(1, byteArrayOf(7)), 100)
        assertFalse("перегрузка: Android задерживает ответ — ждём", q.free(400))
        assertTrue("ответа нет полсекунды — канал свободен", q.free(600))
        assertEquals("а сам отчёт — снова первым (повтор состояния не страшен)", 1, q.size)
        val again = q.poll()!!
        q.sent(again, 610)
        // пришёл запоздалый ответ на брошенное сторожем — его не засчитываем за отчёт, который сейчас в пути
        assertFalse(q.done(false))
        assertTrue(q.isEmpty)
        assertFalse("в пути по-прежнему повтор", q.free(620))
        assertFalse(q.done(true))
        assertTrue(q.free(620))
        assertTrue(q.isEmpty)
    }

    @Test fun queueGivesUpAfterManyFailures() {
        val q = LeQueue()
        repeat(LeQueue.MAX_FAILS) { assertFalse(q.failed()) }
        assertTrue(q.failed())
        val r = LeQueue()
        val item = LeQueue.Item(1, byteArrayOf(1))
        repeat(LeQueue.MAX_FAILS) { r.sent(r.poll() ?: item, 0); assertFalse(r.done(false)) }
        r.sent(r.poll()!!, 0)
        assertTrue("плохие статусы подряд — сдаться", r.done(false))
        r.clear()
        r.sent(item, 0); r.done(false); r.sent(r.poll()!!, 0)
        assertFalse(r.done(true))
        r.sent(item, 0)
        assertFalse("удачная отправка сбрасывает счёт", r.done(false))
    }

    /** Длинный текст — сотни отчётов клавиатуры: ни один не выбрасывается (иначе пропадало бы начало текста). */
    @Test fun queueKeepsEveryKeystroke() {
        val q = LeQueue()
        repeat(1000) { q.push(Hid.ID_KEYBOARD, byteArrayOf(it.toByte())) }
        assertEquals(1000, q.size)
        assertArrayEquals(byteArrayOf(0), q.poll()!!.data)
    }

    @Test fun subscriptionsFollowTheHostToItsPermanentAddress() {
        val c = CccStore()
        c.set("7A:11:22:33:44:55", Hid.ID_MOUSE, true)
        c.set("7A:11:22:33:44:55", Hid.ID_KEYBOARD, true)
        assertTrue(c.move("7a:11:22:33:44:55", "AC:DE:48:00:11:22"))
        assertTrue(c.enabled("AC:DE:48:00:11:22", Hid.ID_MOUSE) && c.enabled("AC:DE:48:00:11:22", Hid.ID_KEYBOARD))
        assertFalse(c.any("7A:11:22:33:44:55"))
        assertFalse(c.move("00:00:00:00:00:00", "AC:DE:48:00:11:22"))
        assertEquals(listOf("AC:DE:48:00:11:22"), c.addresses())
    }

    @Test fun subscriptionsSurviveRestart() {
        val c = CccStore()
        assertTrue(c.set("aa:bb:cc:dd:ee:01", Hid.ID_MOUSE, true))
        assertFalse("уже подписан", c.set("AA:BB:CC:DD:EE:01", Hid.ID_MOUSE, true))
        assertTrue(c.set("AA:BB:CC:DD:EE:01", HidGatt.BATTERY_ID, true))
        val again = CccStore(c.format())
        assertTrue(again.enabled("AA:BB:CC:DD:EE:01", Hid.ID_MOUSE))
        assertTrue(again.enabled("aa:bb:cc:dd:ee:01", HidGatt.BATTERY_ID))
        assertFalse(again.enabled("AA:BB:CC:DD:EE:01", Hid.ID_KEYBOARD))
        assertTrue(again.set("AA:BB:CC:DD:EE:01", Hid.ID_MOUSE, false))
        assertFalse(again.enabled("AA:BB:CC:DD:EE:01", Hid.ID_MOUSE))
        assertTrue(again.forget("AA:BB:CC:DD:EE:01"))
        assertFalse(again.any("AA:BB:CC:DD:EE:01"))
        assertEquals("", again.format())
    }

    @Test fun subscriptionsIgnoreGarbageAndStayBounded() {
        val c = CccStore("junk;=5;AA=x;BB=0;CC=2")
        assertTrue(c.enabled("cc", 1))
        assertFalse(c.any("BB"))
        for (i in 0 until 20) c.set("D$i", 1, true)
        assertTrue(c.format().split(';').size <= CccStore.MAX_HOSTS)
        assertTrue("последний компьютер остаётся", c.enabled("D19", 1))
        assertTrue(c.setAll("E", listOf(0, 1, 2, 3)))
        assertTrue(c.enabled("E", 3) && c.enabled("E", 0))
    }

    @Test fun phoneNameDuringComputerMode() {
        // вход: запомнить настоящее имя и назваться Too-Touch
        assertEquals("Redmi Note 12" to BtNamePlan.NAME, BtNamePlan.enter("Redmi Note 12", ""))
        // второй вход (имя уже сменено) не затирает сохранённое
        assertEquals("Redmi Note 12" to null, BtNamePlan.enter(BtNamePlan.NAME, "Redmi Note 12"))
        // Bluetooth выключен — имени не узнать, ничего не трогаем
        assertEquals("Redmi Note 12" to null, BtNamePlan.enter(null, "Redmi Note 12"))
        // выход: вернуть настоящее имя
        assertEquals("" to "Redmi Note 12", BtNamePlan.leave(BtNamePlan.NAME, "Redmi Note 12"))
        // человек сам переименовал телефон, пока экран был открыт — не трогаем
        assertEquals("" to null, BtNamePlan.leave("Мой телефон", "Redmi Note 12"))
        // ничего не меняли
        assertEquals("" to null, BtNamePlan.leave("Redmi Note 12", ""))
        // Bluetooth выключен — вернём в другой раз
        assertEquals("Redmi Note 12" to null, BtNamePlan.leave(null, "Redmi Note 12"))
    }

    /** Android меняет имя с задержкой: быстрый выход сразу после входа и вход сразу после выхода. */
    @Test fun phoneNameRacesWithSlowRename() {
        // вышли, пока смена на Too-Touch ещё не применилась: поставить настоящее имя ещё раз
        assertEquals("" to "Redmi Note 12", BtNamePlan.leave("Redmi Note 12", "Redmi Note 12"))
        // вошли снова, пока возврат имени ещё не применился: Android отдаёт «Too-Touch», сохранённого нет
        assertEquals("Redmi Note 12" to BtNamePlan.NAME, BtNamePlan.enter(BtNamePlan.NAME, "", recent = "Redmi Note 12"))
        // без недавнего возврата «Too-Touch» — это и есть имя телефона
        assertEquals("" to null, BtNamePlan.enter(BtNamePlan.NAME, ""))
    }

    /** Переименование приложения: телефон, оставшийся под старым именем «TouchBridge», получает имя назад. */
    @Test fun phoneNameFromTheOldAppName() {
        assertEquals("Too-Touch", BtNamePlan.NAME)
        // старую версию закрыли посреди экрана компьютера: телефон называется «TouchBridge», настоящее имя сохранено
        assertEquals("" to "Redmi Note 12", BtNamePlan.leave("TouchBridge", "Redmi Note 12"))
        // а если сразу открыли экран компьютера — сменить на новое имя, сохранённое не терять
        assertEquals("Redmi Note 12" to BtNamePlan.NAME, BtNamePlan.enter("TouchBridge", "Redmi Note 12"))
    }

    /** Шаг отчётов движения равен интервалу связи LE: в каждый обмен с компьютером — ровно один отчёт. */
    @Test fun motionPaceFollowsTheLinkInterval() {
        assertEquals(8.0, LinkPace.period(le = false, intervalMs = 0f), 0.0)
        assertEquals("классического способа интервал LE не касается", 8.0, LinkPace.period(le = false, intervalMs = 45f), 0.0)
        assertEquals("интервал неизвестен", 12.5, LinkPace.period(le = true, intervalMs = 0f), 0.0)
        assertEquals(11.25, LinkPace.period(le = true, intervalMs = 11.25f), 0.0)
        assertEquals(15.0, LinkPace.period(le = true, intervalMs = 15f), 0.0)
        assertEquals("быстрее 125 раз в секунду не шлём", 8.0, LinkPace.period(le = true, intervalMs = 7.5f), 0.0)
        assertEquals(50.0, LinkPace.period(le = true, intervalMs = 100f), 0.0)
        // плановые моменты идут ровно через шаг и не уплывают, хотя поток опаздывает на 0–2 мс
        var due = 1000.0
        var now = 1000L
        val times = ArrayList<Long>()
        repeat(8) { due = LinkPace.next(due, now, 11.25); times.add(Math.round(due)); now = Math.round(due) + (it % 3) }
        assertEquals(listOf(1011L, 1023L, 1034L, 1045L, 1056L, 1068L, 1079L, 1090L), times)
        // отстали больше чем на шаг (телефон подвис) — не догоняем пачкой, начинаем от «сейчас»
        assertEquals(2011.25, LinkPace.next(1090.0, 2000, 11.25), 0.0)
    }

    /** Редкие отчёты и быстрый взмах: что не влезло в ±127, уходит сразу следом, ничего не теряется. */
    @Test fun fastSwipeAtSlowLinkIsNotLost() {
        val p = HidPace(tickMs = 8, delayMs = 20)
        p.add(0, 45, 400f, 0f)
        val first = p.take(100)!!
        assertEquals(127, first[0])
        assertTrue(p.saturated)
        var sum = first[0]
        while (p.saturated) sum += p.take(100)!![0]
        assertFalse(p.saturated)
        p.drain(100).forEach { sum += it[0] }
        assertEquals(400, sum)
    }

    /** Swift Pair: имя должно быть в том же пакете объявления, что и маяк, — проверяем, что «Too-Touch» влезает. */
    @Test fun swiftPairBeaconLeavesRoomForTheName() {
        assertEquals(0x0006, HidGatt.MS_COMPANY)
        assertArrayEquals(byteArrayOf(0x03, 0x00, 0x80.toByte()), HidGatt.SWIFT_PAIR)
        assertTrue(HidGatt.nameFitsAdv(BtNamePlan.NAME, swiftPair = true))
        assertTrue("15 байт — предел с маяком", HidGatt.nameFitsAdv("x".repeat(15), swiftPair = true))
        assertFalse(HidGatt.nameFitsAdv("x".repeat(16), swiftPair = true))
        assertTrue("без маяка — до 22 байт", HidGatt.nameFitsAdv("x".repeat(22), swiftPair = false))
        assertFalse(HidGatt.nameFitsAdv("x".repeat(23), swiftPair = false))
        assertFalse("кириллица — по 2 байта на букву", HidGatt.nameFitsAdv("Телефон Алексея", swiftPair = true))
        assertFalse(HidGatt.nameFitsAdv("", swiftPair = true))
        // маяк — только пока ни один компьютер не подписывался
        val c = CccStore()
        assertTrue(c.isEmpty())
        c.set("AA:BB:CC:DD:EE:01", Hid.ID_MOUSE, true)
        assertFalse(c.isEmpty())
    }

    /** В «Тач-панели» компьютер ведёт в роль «Тачпад для компьютера»; планшеты и телефоны остаются экранами. */
    @Test fun desktopsAndLaptopsAreComputersTabletsAreNot() {
        assertTrue("настольный", ua.touchbridge.pad.Computer.isPcClass(0x0104))
        assertTrue("сервер", ua.touchbridge.pad.Computer.isPcClass(0x0108))
        assertTrue("ноутбук", ua.touchbridge.pad.Computer.isPcClass(0x010C))
        assertFalse("карманный компьютер / планшет Android", ua.touchbridge.pad.Computer.isPcClass(0x0110))
        assertFalse("планшет", ua.touchbridge.pad.Computer.isPcClass(0x011C))
        assertFalse("компьютер без уточнения", ua.touchbridge.pad.Computer.isPcClass(0x0100))
        assertFalse("смартфон", ua.touchbridge.pad.Computer.isPcClass(0x020C))
        assertFalse("наушники", ua.touchbridge.pad.Computer.isPcClass(0x0404))
    }

    /** Текст сбоя: версия, вся цепочка причин, свои строки стека; не длиннее предела. */
    @Test fun crashTextNamesTheCauseAndStaysShort() {
        val cause = IllegalStateException("The specified child already has a parent")
        val t = ua.touchbridge.core.CrashText.of(RuntimeException("Unable to start activity", cause), "1.3.20")
        assertTrue(t.startsWith("TouchBridge 1.3.20\n"))
        assertTrue(t.contains("java.lang.RuntimeException: Unable to start activity"))
        assertTrue(t.contains("← java.lang.IllegalStateException: The specified child already has a parent"))
        assertTrue("строка этого теста в стеке", t.contains("HidGattTest.crashTextNamesTheCauseAndStaysShort"))
        val loop = RuntimeException("a"); val b = RuntimeException("b", loop); loop.initCause(b)
        assertTrue(ua.touchbridge.core.CrashText.of(loop, "x").length <= ua.touchbridge.core.CrashText.MAX)
        val long = ua.touchbridge.core.CrashText.of(RuntimeException("x".repeat(5000)), "x")
        assertEquals(ua.touchbridge.core.CrashText.MAX, long.length)
    }

    @Test fun refusalOnlyForOurOwnFreshAttempt() {
        val w = ConnWatch(windowMs = 15_000)
        assertFalse("не подключались — не отказ", w.failed("AA", 0))
        w.begin("aa", 1_000)
        assertFalse("другой компьютер", w.failed("BB", 2_000))
        assertTrue(w.failed("AA", 3_000))
        assertFalse("отказ сообщаем один раз", w.failed("AA", 3_500))
        w.begin("AA", 10_000)
        w.connected()
        assertFalse("подключился — не отказ", w.failed("AA", 11_000))
        w.begin("AA", 20_000)
        assertFalse(w.timedOut("AA", 30_000))
        assertTrue(w.timedOut("AA", 35_000))
        w.begin("AA", 40_000)
        assertFalse("давнее подключение оборвалось — это не отказ", w.failed("AA", 60_000))
    }

    /** Канал LE медленнее 125 Гц: такты пропускаются, но движение не теряется и не отстаёт — уходит крупнее. */
    @Test fun busyChannelKeepsAllMotion() {
        val p = HidPace(tickMs = 8, delayMs = 20)
        var sum = 0
        var t = 0L
        repeat(100) { p.add(t, t + 8, 3f, 0f); t += 8 }
        var now = 0L
        var reports = 0
        while (now < 2_000) {
            now += 8
            // канал свободен только на каждом втором такте
            if ((now / 8) % 2 == 0L) p.take(now)?.let { sum += it[0]; reports++ }
        }
        p.drain(now).forEach { sum += it[0] }
        assertEquals(300, sum)
        assertTrue("отчётов ≈ вдвое меньше тактов", reports in 40..60)
    }
}
