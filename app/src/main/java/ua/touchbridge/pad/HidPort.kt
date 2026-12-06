package ua.touchbridge.pad

import android.bluetooth.BluetoothDevice
import android.content.Context
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Prefs

/**
 * Канал «телефон → компьютер» режима «Компьютер» (1.3). Способов два:
 *  - [HidLe] — Bluetooth LE (HID over GATT): телефон объявляет себя мышью «Too-Touch», компьютер находит его
 *    в «Добавить устройство» как обычную беспроводную мышь, а потом подключается сам, как только экран открыт.
 *    Основной способ.
 *  - [HidClassic] — классический Bluetooth HID: для компьютеров и ТВ без Bluetooth LE.
 * send и idle вызываются только из потока отправки [Hid]; события приходят из любого потока.
 */
interface HidPort {
    interface Events {
        /** Сменилось что-то из: зарегистрирован, видим, кто подключается, кто подключён. */
        fun state()
        fun error(msg: String)
        /** Компьютер не принял телефон (сопряжение не прошло или осталось старое). */
        fun refused(d: BluetoothDevice)
        /** Подключение продвинулось (1.7): этап на экране и строка журнала с временем от открытия экрана. */
        fun stage(ev: ConnectFlow.Ev, d: BluetoothDevice?) {}
    }

    /** Компьютер подключён и принимает отчёты. */
    val host: BluetoothDevice?
    /** Профиль готов (классический — зарегистрирован, LE — службы добавлены). */
    val registered: Boolean
    /** Телефон сейчас виден компьютерам: LE — идёт объявление, классический — включена видимость. */
    val visible: Boolean
    /** Компьютер подключился, но ещё не готов: идёт сопряжение или настройка. */
    val connecting: BluetoothDevice?

    fun start()
    fun stop()
    /** Подключиться к уже знакомому компьютеру (классический способ; LE подключает сам компьютер). */
    fun connect(d: BluetoothDevice)
    fun disconnect()
    /** Отправить отчёт (поток отправки). */
    fun send(id: Int, data: ByteArray)
    /** Можно слать движение: канал свободен и очередь пуста (поток отправки). */
    fun idle(): Boolean
    /**
     * Интервал связи Bluetooth LE с компьютером, мс (0 — неизвестен или способ классический). Чаще, чем раз в
     * интервал, отчёты до компьютера не доходят — они приходят пачкой, и курсор идёт рывками.
     */
    val intervalMs: Float get() = 0f
    /** Просили ли у компьютера быструю связь и ещё не знаем ответа (LE). */
    val fastAsked: Boolean get() = false
    /** Диагностика (LE): среднее время от отправки отчёта до ответа Android, мс (−1 — нет данных), и число повторов. */
    val ackMs: Int get() = -1
    val retries: Int get() = 0
    /** Сопряжение с устройством сменилось (BluetoothDevice.BOND_*), из главного потока. */
    fun bond(d: BluetoothDevice, state: Int, prev: Int) {}
    /**
     * Человек выбрал компьютер в списке «Ваши компьютеры» (1.7, главный поток): стать его мышью — сразу, если он
     * на связи; иначе LE ждёт его (остальные знакомые — «рядом»), классический зовёт сам.
     */
    fun pick(addr: String) {}
    /** Кого ждём по выбору человека (адрес заглавными; null — любой знакомый). */
    val target: String? get() = null
    /** Знакомые компьютеры на связи, мышью которых телефон сейчас не является (адреса заглавными). */
    fun nearby(): Map<String, String> = emptyMap()
}

/** Выбор способа подключения (без классов Android 9+, можно звать на любом Android). */
object HidLink {
    const val LE = "le"
    const val CLASSIC = "classic"

    /** Телефон умеет объявлять себя устройством Bluetooth LE («периферия»). */
    fun leSupported(ctx: Context): Boolean = try { Bt.adapter(ctx)?.isMultipleAdvertisementSupported == true } catch (_: Exception) { false }

    /**
     * Каким способом подключаться: выбор в настройках компьютера; по умолчанию — Bluetooth LE, если телефон
     * умеет (при выключенном Bluetooth этого не узнать — тогда тоже LE; не выйдет — экран предложит другой).
     */
    fun useLe(ctx: Context, prefs: Prefs): Boolean = when (prefs.compLink) {
        CLASSIC -> false
        LE -> true
        else -> !Bt.isOn(ctx) || leSupported(ctx)
    }
}
