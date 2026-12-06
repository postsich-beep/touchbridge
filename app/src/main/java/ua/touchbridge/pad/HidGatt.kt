package ua.touchbridge.pad

import java.util.UUID

/**
 * Bluetooth LE-мышь (HID over GATT, 1.3) — всё, что не зависит от Android: номера служб, байты
 * характеристик, очередь уведомлений, подписки компьютера. Проверяется тестами (HidGattTest).
 *
 * Состав как у обычной BLE-мыши (образец — Zephyr peripheral_hids): служба HID с описанием отчётов
 * (Report Map, тот же дескриптор, что у классического режима), «HID Information», «HID Control Point» и
 * по характеристике «Report» на каждый отчёт (мышь, мультимедиа, клавиатура) с подпиской и «Report
 * Reference»; плюс «Device Information» и «Battery» — их требует профиль HOGP.
 */
object HidGatt {
    private fun u16(n: Int): UUID = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", n))

    val HID_SERVICE: UUID = u16(0x1812)
    val HID_INFO: UUID = u16(0x2A4A)
    val REPORT_MAP: UUID = u16(0x2A4B)
    val CONTROL_POINT: UUID = u16(0x2A4C)
    val REPORT: UUID = u16(0x2A4D)
    val REPORT_REF: UUID = u16(0x2908)
    val CCCD: UUID = u16(0x2902)

    val DEVICE_INFO: UUID = u16(0x180A)
    val MANUFACTURER: UUID = u16(0x2A29)
    val PNP_ID: UUID = u16(0x2A50)

    val BATTERY: UUID = u16(0x180F)
    val BATTERY_LEVEL: UUID = u16(0x2A19)

    /**
     * Swift Pair (Windows 10 1803+): устройство, которое объявляет себя рядом с таким блоком данных производителя,
     * Windows сам предлагает подключить уведомлением — в настройки заходить не нужно. Блок Microsoft (0x0006):
     * маяк 0x03, сценарий 0x00 «только Bluetooth LE», байт уровня сигнала 0x80. Имя Windows берёт только из
     * того же пакета объявления (ответ на запрос он не читает). Маяк — только пока телефон ни с кем не сопряжён
     * как мышь: Microsoft просит не слать его постоянно.
     */
    const val MS_COMPANY = 0x0006
    val SWIFT_PAIR = byteArrayOf(0x03, 0x00, 0x80.toByte())

    /**
     * Помещается ли имя в основной пакет объявления (31 байт): флаги 3, служба HID 4, Swift Pair 7, имя 2 + длина.
     * «TouchBridge» помещается всегда; длинное настоящее имя (если сменить его не дали) уходит в ответ на запрос.
     */
    fun nameFitsAdv(name: String, swiftPair: Boolean): Boolean =
        name.toByteArray(Charsets.UTF_8).size in 1..(31 - 3 - 4 - (if (swiftPair) 7 else 0) - 2)

    /** Подписка на уровень заряда хранится как «отчёт» с этим номером. */
    const val BATTERY_ID = 0

    /** HID 1.11, страна не указана, «обычно подключаемое» устройство (бит 1). */
    val HID_INFO_VALUE = byteArrayOf(0x11, 0x01, 0x00, 0x02)

    /**
     * PnP ID: источник 0x02 (USB-IF), VID 0x1209 (pid.codes — общий номер открытых проектов), PID 0x0001
     * (тестовый), версия 1.0. Чужой номер производителя не берём.
     */
    val PNP_ID_VALUE = byteArrayOf(0x02, 0x09, 0x12, 0x01, 0x00, 0x00, 0x01)

    /** Report Reference: номер отчёта и тип 1 — входной (от устройства к компьютеру). */
    fun reportRef(id: Int) = byteArrayOf(id.toByte(), 0x01)

    /** Длина входного отчёта без номера: мышь 5, мультимедиа 2, клавиатура 8. */
    fun reportLength(id: Int): Int = when (id) {
        Hid.ID_KEYBOARD -> 8
        Hid.ID_CONSUMER -> 2
        else -> 5
    }

    /** Ответ на чтение с отступом (длинные значения — Report Map — компьютер читает кусками). null — отступ за концом. */
    fun slice(value: ByteArray, offset: Int): ByteArray? =
        if (offset < 0 || offset > value.size) null else value.copyOfRange(offset, value.size)

    /** Значение подписки (CCCD): бит 0 — уведомления. Индикации (бит 1) мышь не шлёт. */
    fun notifyOn(value: ByteArray?): Boolean = value != null && value.isNotEmpty() && (value[0].toInt() and 1) != 0

    fun cccValue(on: Boolean) = byteArrayOf(if (on) 1 else 0, 0)

    /** Номера отчётов (тег 0x85) в дескрипторе HID — каждому нужна своя характеристика «Report». */
    fun reportIds(descriptor: ByteArray): List<Int> {
        val ids = ArrayList<Int>()
        var i = 0
        while (i < descriptor.size) {
            val b = descriptor[i].toInt() and 0xFF
            if (b == 0xFE) { // длинный элемент: 0xFE, длина, тег, данные
                val len = if (i + 1 < descriptor.size) descriptor[i + 1].toInt() and 0xFF else 0
                i += 3 + len
                continue
            }
            val size = when (b and 0x03) { 3 -> 4; else -> b and 0x03 }
            if ((b and 0xFC) == 0x84 && size == 1 && i + 1 < descriptor.size) ids.add(descriptor[i + 1].toInt() and 0xFF)
            i += 1 + size
        }
        return ids
    }
}

/**
 * Очередь уведомлений BLE. Android принимает следующее уведомление, только когда ушло предыдущее
 * (onNotificationSent), а при перегрузке канала задерживает этот ответ — слать поверх нельзя, иначе стек
 * отбрасывает отчёты, и потерянное «отпускание кнопки» оставило бы кнопку зажатой. Поэтому: одно уведомление
 * «в пути»; не ушло (плохой статус) — снова первым в очередь; очередь без ограничения (длинный текст —
 * сотни отчётов, ни один не теряется). Движение курсора в очередь не копится — оно ждёт в HidPace и уходит,
 * когда канал свободен (курсор не отстаёт, даже если канал медленнее 125 Гц).
 * Обращения — из одного потока (поток отправки Hid).
 */
class LeQueue(private val watchdogMs: Long = 500L) {
    class Item(val id: Int, val data: ByteArray)

    private val q = ArrayDeque<Item>()
    private var inflight: Item? = null
    private var since = 0L
    private var fails = 0
    /** Ответов onNotificationSent, которые придут за уведомления, брошенные сторожем (их не засчитывать). */
    private var staleAcks = 0

    val size: Int get() = q.size
    val isEmpty: Boolean get() = q.isEmpty()

    /**
     * Канал свободен: прошлое уведомление ушло. Ответа нет дольше [watchdogMs] — отчёт снова первым в очередь
     * (отчёты — это состояние кнопок, а не события: повтор не страшен, а вечное ожидание остановило бы мышь);
     * запоздалый ответ на него потом не засчитываем — иначе все ответы сдвинулись бы на один отчёт.
     */
    fun free(now: Long): Boolean {
        val it = inflight
        if (it != null && now - since >= watchdogMs) { q.addFirst(it); inflight = null; staleAcks++ }
        return inflight == null
    }

    /** Канал свободен и очередь пуста — можно слать движение. */
    fun idle(now: Long): Boolean = free(now) && q.isEmpty()

    fun push(id: Int, data: ByteArray) = q.addLast(Item(id, data))
    fun pushFront(item: Item) = q.addFirst(item)
    fun poll(): Item? = q.removeFirstOrNull()

    /** Уведомление передано Android и ждёт onNotificationSent. */
    fun sent(item: Item, now: Long) { inflight = item; since = now }

    /** onNotificationSent: [ok] — ушло; иначе отчёт снова первым. true — неудачи подряд, пора сдаться. */
    fun done(ok: Boolean): Boolean {
        if (staleAcks > 0) { staleAcks--; return false }
        val it = inflight ?: return false
        inflight = null
        if (ok) { fails = 0; return false }
        q.addFirst(it)
        return ++fails > MAX_FAILS
    }

    /** Android сразу не принял уведомление; true — неудачи подряд, пора сдаться. */
    fun failed(): Boolean = ++fails > MAX_FAILS

    fun clear() { q.clear(); inflight = null; fails = 0; staleAcks = 0 }

    companion object { const val MAX_FAILS = 25 }
}

/**
 * На какие отчёты подписан каждый компьютер (CCCD). По правилам Bluetooth подписка сопряжённого устройства
 * сохраняется между подключениями: Windows после переподключения её заново не пишет и ждёт уведомлений сразу.
 * Строка для настроек: «адрес=маска;адрес=маска», бит маски — номер отчёта (0 — заряд).
 */
class CccStore(text: String = "") {
    private val map = LinkedHashMap<String, Int>()

    init {
        for (part in text.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val mask = part.substring(eq + 1).toIntOrNull() ?: continue
            if (mask != 0) map[part.substring(0, eq).uppercase()] = mask
        }
    }

    @Synchronized fun enabled(addr: String, id: Int): Boolean = ((map[addr.uppercase()] ?: 0) shr id) and 1 == 1
    @Synchronized fun any(addr: String): Boolean = (map[addr.uppercase()] ?: 0) != 0

    /** Изменить подписку; true — что-то поменялось (надо сохранить). */
    @Synchronized fun set(addr: String, id: Int, on: Boolean): Boolean {
        val k = addr.uppercase()
        val old = map[k] ?: 0
        val new = if (on) old or (1 shl id) else old and (1 shl id).inv()
        if (new == old) return false
        if (new == 0) map.remove(k) else map[k] = new
        // не копить старые компьютеры бесконечно
        while (map.size > MAX_HOSTS) map.remove(map.keys.first())
        return true
    }

    /** Все отчёты сразу (компьютер подписался когда-то, но сохранённое потерялось). */
    @Synchronized fun setAll(addr: String, ids: List<Int>): Boolean {
        var ch = false
        for (id in ids) ch = set(addr, id, true) || ch
        return ch
    }

    @Synchronized fun forget(addr: String): Boolean = map.remove(addr.uppercase()) != null

    @Synchronized fun addresses(): List<String> = map.keys.toList()

    /** Ни один компьютер ещё не подписывался — телефон как мышь ни с кем не сопряжён. */
    @Synchronized fun isEmpty(): Boolean = map.isEmpty()

    /**
     * Перенести подписки на новый адрес. Mac, iPad и ТВ подключаются со сменяемым адресом: в первый раз
     * подписка записана под временным, а после сопряжения Android называет компьютер постоянным адресом.
     */
    @Synchronized fun move(from: String, to: String): Boolean {
        val m = map.remove(from.uppercase()) ?: return false
        map[to.uppercase()] = (map[to.uppercase()] ?: 0) or m
        return true
    }

    @Synchronized fun format(): String = map.entries.joinToString(";") { "${it.key}=${it.value}" }

    companion object { const val MAX_HOSTS = 8 }
}

/**
 * Имя телефона в Bluetooth на время режима «Компьютер» (1.3): компьютер видит его как «Too-Touch», как
 * приложение. Настоящее имя сохраняется и возвращается, когда экран компьютера закрыт.
 */
object BtNamePlan {
    const val NAME = "Too-Touch"

    /**
     * Прежние имена приложения (до переименования — «TouchBridge»). Если старую версию закрыли посреди экрана
     * компьютера, телефон так и остался с этим именем, а настоящее — в сохранённом: такое имя тоже наше,
     * его меняют на новое и возвращают настоящее так же, как [NAME].
     */
    val OLD = setOf("TouchBridge")

    /**
     * Что сделать при входе: (новое сохранённое имя, какое имя поставить или null). [recent] — имя, которое
     * мы только что вернули: Android меняет имя не мгновенно, и сразу после возврата ещё отдаёт «Too-Touch».
     */
    fun enter(current: String?, backup: String, recent: String? = null): Pair<String, String?> = when {
        current.isNullOrBlank() -> backup to null                                    // Bluetooth выключен — имени не узнать
        current == NAME && backup.isEmpty() && !recent.isNullOrBlank() && recent != NAME ->
            recent to NAME                                                           // вернули только что — снова сменить
        current == NAME -> backup to null                                            // уже так (или настоящее имя и есть Too-Touch)
        current in OLD && backup.isNotEmpty() -> backup to NAME                      // осталось старое имя приложения — сменить на новое
        else -> current to NAME                                                      // запомнить настоящее имя и сменить
    }

    /** Что сделать при выходе: (новое сохранённое имя, какое имя вернуть или null). */
    fun leave(current: String?, backup: String): Pair<String, String?> = when {
        backup.isEmpty() -> "" to null                         // ничего не меняли
        current.isNullOrBlank() -> backup to null              // Bluetooth выключен — вернём в другой раз
        current == NAME || current in OLD -> "" to backup      // вернуть настоящее имя
        // смену на Too-Touch Android ещё не применил — поставить настоящее имя ещё раз, чтобы она не «доехала»
        current == backup -> "" to backup
        else -> "" to null                                     // имя уже сменили вручную — не трогаем
    }
}

/**
 * Подключение, которое начал телефон (классический способ): если компьютер не довёл его до конца, значит,
 * он не принял телефон как мышь — обычно потому, что сопряжение осталось со старых времён. Тогда экран
 * подсказывает удалить телефон на компьютере и добавить заново.
 */
class ConnWatch(private val windowMs: Long = 15_000L) {
    private var addr: String? = null
    private var since = 0L

    /** Начали подключаться сами (по кнопке или сразу после сопряжения). */
    fun begin(address: String, now: Long) { addr = address.uppercase(); since = now }

    fun connected() { addr = null }

    /** Связь с [address] оборвалась или не установилась: true — это отказ на наше подключение. */
    fun failed(address: String, now: Long): Boolean {
        val a = addr ?: return false
        if (a != address.uppercase()) return false
        addr = null
        return now - since <= windowMs
    }

    /** Ждём ответа слишком долго: true — считать отказом. */
    fun timedOut(address: String, now: Long): Boolean {
        val a = addr ?: return false
        if (a != address.uppercase() || now - since < windowMs) return false
        addr = null
        return true
    }
}
