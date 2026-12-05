package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import ua.touchbridge.core.Bt
import ua.touchbridge.core.Prefs
import java.util.IdentityHashMap

/**
 * Телефон — Bluetooth LE-мышь и клавиатура (HID over GATT, 1.3), основной способ режима «Компьютер».
 *
 * Как подключается: телефон объявляет себя устройством с службой HID под именем «TouchBridge». На компьютере
 * «Добавить устройство → Bluetooth» показывает его в списке; компьютер подключается, просит сопряжение
 * (подтвердить на обоих экранах), читает описание отчётов и подписывается на них — с этого момента это мышь.
 * Дальше Windows, macOS и Android TV сами переподключают сопряжённую BLE-мышь, как только она снова
 * объявляется, — то есть как только на телефоне открыт экран компьютера. Нажимать ничего не нужно.
 *
 * Защита: описание отчётов и сами отчёты читаются только по зашифрованному каналу, поэтому компьютер обязан
 * сначала сопрячься (так же ведёт себя любая BLE-мышь).
 */
@SuppressLint("MissingPermission")
@TargetApi(28)
class HidLe(private val ctx: Context, private val prefs: Prefs, private val out: Handler, private val ev: HidPort.Events) : HidPort {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var server: BluetoothGattServer? = null
    private val toAdd = ArrayDeque<BluetoothGattService>()
    /** Отчёт → его характеристика «Report». */
    private val reports = HashMap<Int, BluetoothGattCharacteristic>()
    /** Неизменные значения характеристик и дескрипторов. */
    private val values = IdentityHashMap<Any, ByteArray>()
    /** Дескриптор подписки → номер отчёта (0 — заряд). */
    private val cccOf = IdentityHashMap<BluetoothGattDescriptor, Int>()
    private val ccc = CccStore(prefs.leCcc)
    private val connected = LinkedHashMap<String, BluetoothDevice>()
    private val q = LeQueue()

    @Volatile override var host: BluetoothDevice? = null
        private set
    @Volatile override var registered = false
        private set
    @Volatile override var visible = false
        private set
    @Volatile override var connecting: BluetoothDevice? = null
        private set
    @Volatile private var stopped = true
    @Volatile private var advertising = false
    private var nameWait = 0

    // ------------------------------------------------------------------ запуск и остановка

    override fun start() {
        // Bluetooth включили сразу после запуска — второй сервер с теми же службами не нужен
        if (server != null) stop()
        stopped = false
        nameWait = 0
        advRetries = 0
        withName = true
        out.post { retryPosted = false; q.clear() }
        val a = Bt.adapter(ctx) ?: run { ev.error("Bluetooth"); return }
        if (!a.isEnabled) { ev.error(OFF); return }
        if (a.bluetoothLeAdvertiser == null) { ev.error(NO_LE); return }
        val bm = ctx.getSystemService(BluetoothManager::class.java)
        val s = try { bm?.openGattServer(ctx, gattCb) } catch (_: Exception) { null } ?: run { ev.error("gatt"); return }
        synchronized(lock) {
            server = s
            reports.clear(); values.clear(); cccOf.clear(); connected.clear()
            toAdd.clear()
            toAdd.addAll(listOf(deviceInfo(), battery(), hidService()))
        }
        addNext()
    }

    override fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopAdvertising()
        val s: BluetoothGattServer?
        val devs: List<BluetoothDevice>
        synchronized(lock) {
            s = server
            server = null
            devs = connected.values.toList()
            connected.clear()
            toAdd.clear()
        }
        // компьютер сразу видит, что мышь ушла, а не ждёт таймаута; вернётся сам, когда экран снова откроют
        for (d in devs) try { s?.cancelConnection(d) } catch (_: Exception) {}
        try { s?.close() } catch (_: Exception) {}
        out.post { q.clear() }
        host = null
        connecting = null
        registered = false
        visible = false
    }

    /** Службы добавляются по одной: следующую — только после onServiceAdded предыдущей. */
    private fun addNext() {
        val s: BluetoothGattServer
        val next: BluetoothGattService?
        synchronized(lock) {
            s = server ?: return
            next = toAdd.removeFirstOrNull()
        }
        if (next == null) { onReady(); return }
        val ok = try { s.addService(next) } catch (_: Exception) { false }
        if (!ok) ev.error("gatt")
    }

    /** Службы добавлены (поток Binder) — объявление включаем из главного потока, как и выключаем. */
    private fun onReady() = main.post {
        if (stopped) return@post
        registered = true
        ev.state()
        advertise()
    }

    // ------------------------------------------------------------------ объявление «я мышь»

    private val advCb = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            visible = true
            ev.state()
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            when (errorCode) {
                ADVERTISE_FAILED_ALREADY_STARTED -> { advertising = true; visible = true; ev.state() }
                // имя не влезло в ответ на запрос (длинное настоящее имя, если сменить его не дали) — без имени:
                // компьютер прочитает его после подключения
                ADVERTISE_FAILED_DATA_TOO_LARGE -> if (withName) { withName = false; advertise() } else ev.error("adv $errorCode")
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> ev.error("adv $errorCode")
                // занято другими объявлениями или сбой стека — обычно проходит: ещё три попытки
                else -> if (advRetries++ < 3) main.postDelayed({ advertise() }, 1_500) else ev.error("adv $errorCode")
            }
        }
    }
    @Volatile private var withName = true
    private var advRetries = 0

    private fun advertise() {
        if (stopped || !registered || host != null || advertising) return
        val a = Bt.adapter(ctx) ?: return
        // имя «TouchBridge» Android ставит не мгновенно: объявление берёт текущее имя, подождём до 2 с
        if (withName && a.name != BtNamePlan.NAME && nameWait < 10) {
            nameWait++
            main.postDelayed({ advertise() }, 200)
            return
        }
        val adv = a.bluetoothLeAdvertiser ?: run { ev.error(NO_LE); return }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(HidGatt.HID_SERVICE))
            .build()
        // имя — в ответе на активный поиск (его делает окно «Добавить устройство»)
        val scan = AdvertiseData.Builder().setIncludeDeviceName(withName).build()
        advertising = true
        try { adv.startAdvertising(settings, data, scan, advCb) } catch (_: Exception) { advertising = false; ev.error("adv") }
    }

    private fun stopAdvertising() {
        advertising = false
        visible = false
        try { Bt.adapter(ctx)?.bluetoothLeAdvertiser?.stopAdvertising(advCb) } catch (_: Exception) {}
    }

    /** Объявление заново (контроллер мог сам остановить его при подключении). */
    private fun readvertise() = main.post {
        if (stopped) return@post
        stopAdvertising()
        main.postDelayed({ advertise() }, 300)
    }

    // ------------------------------------------------------------------ службы

    private fun chr(uuid: java.util.UUID, props: Int, perms: Int, value: ByteArray? = null) =
        BluetoothGattCharacteristic(uuid, props, perms).also { if (value != null) values[it] = value }

    private fun cccd(reportId: Int) = BluetoothGattDescriptor(HidGatt.CCCD,
        BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED).also { cccOf[it] = reportId }

    private fun deviceInfo() = BluetoothGattService(HidGatt.DEVICE_INFO, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(chr(HidGatt.MANUFACTURER, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ,
            BtNamePlan.NAME.toByteArray(Charsets.UTF_8)))
        addCharacteristic(chr(HidGatt.PNP_ID, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ, HidGatt.PNP_ID_VALUE))
    }

    private fun battery() = BluetoothGattService(HidGatt.BATTERY, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        val level = chr(HidGatt.BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ)
        level.addDescriptor(cccd(HidGatt.BATTERY_ID))
        addCharacteristic(level)
    }

    private fun hidService() = BluetoothGattService(HidGatt.HID_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(chr(HidGatt.HID_INFO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            HidGatt.HID_INFO_VALUE))
        addCharacteristic(chr(HidGatt.REPORT_MAP, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            Hid.DESCRIPTOR))
        addCharacteristic(chr(HidGatt.CONTROL_POINT, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED))
        for (id in HidGatt.reportIds(Hid.DESCRIPTOR)) {
            val r = chr(HidGatt.REPORT, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, ByteArray(HidGatt.reportLength(id)))
            r.addDescriptor(cccd(id))
            r.addDescriptor(BluetoothGattDescriptor(HidGatt.REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ).also { values[it] = HidGatt.reportRef(id) })
            reports[id] = r
            addCharacteristic(r)
        }
    }

    // ------------------------------------------------------------------ события GATT (потоки Binder)

    private val gattCb = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (stopped) return
            if (status == BluetoothGatt.GATT_SUCCESS) addNext() else ev.error("gatt $status")
        }

        override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
            device ?: return
            if (stopped) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    synchronized(lock) { connected[device.address] = device }
                    // Android сообщает сюда о каждом LE-подключении телефона (часы, наушники) — «подключается»
                    // показываем, только когда устройство начнёт сопряжение или обращаться к службе мыши
                    if (isBonded(device) && ccc.enabled(device.address, Hid.ID_MOUSE)) becomeHost(device)
                    else {
                        if (!isBonded(device)) nudgePairingDialog()
                        // знакомый компьютер, а подписка потерялась (стёрли данные приложения): Windows не
                        // подпишется заново — он считает, что уже подписан. Через 3 с считаем, что подписан.
                        if (isBonded(device) && isLastHost(device)) main.postDelayed({
                            if (!stopped && host == null && isConnected(device) && !ccc.any(device.address)) {
                                if (ccc.setAll(device.address, HidGatt.reportIds(Hid.DESCRIPTOR) + HidGatt.BATTERY_ID)) saveCcc()
                                becomeHost(device)
                            }
                        }, 3_000)
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    synchronized(lock) { connected.remove(device.address) }
                    if (host?.address == device.address) { host = null; out.post { q.clear() } }
                    if (connecting?.address == device.address) connecting = null
                    if (host == null) readvertise()
                }
            }
            ev.state()
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice?, requestId: Int, offset: Int, c: BluetoothGattCharacteristic?) {
            if (c?.service?.uuid == HidGatt.HID_SERVICE) joining(device)
            val v: ByteArray = when {
                c == null -> ByteArray(0)
                c.uuid == HidGatt.BATTERY_LEVEL -> byteArrayOf(batteryPercent().toByte())
                else -> synchronized(lock) { values[c] } ?: ByteArray(0)
            }
            respond(device, requestId, offset, v)
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice?, requestId: Int, offset: Int, d: BluetoothGattDescriptor?) {
            val id = synchronized(lock) { d?.let { cccOf[it] } }
            val v = when {
                d == null -> ByteArray(0)
                id != null -> HidGatt.cccValue(device != null && ccc.enabled(device.address, id))
                else -> synchronized(lock) { values[d] } ?: ByteArray(0)
            }
            respond(device, requestId, offset, v)
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice?, requestId: Int, d: BluetoothGattDescriptor?, preparedWrite: Boolean,
                                              responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            val id = synchronized(lock) { d?.let { cccOf[it] } }
            if (device == null || id == null) {
                if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null)
                return
            }
            val on = HidGatt.notifyOn(value)
            joining(device)
            if (ccc.set(device.address, id, on)) saveCcc()
            if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            // компьютер подписался на мышь — значит, сопряжение прошло и он готов принимать курсор
            if (id == Hid.ID_MOUSE && on && host == null) becomeHost(device)
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice?, requestId: Int, c: BluetoothGattCharacteristic?, preparedWrite: Boolean,
                                                  responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            // HID Control Point (сон / пробуждение компьютера) — принять и ничего не делать
            if (responseNeeded) reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onExecuteWrite(device: BluetoothDevice?, requestId: Int, execute: Boolean) {
            reply(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }

        override fun onNotificationSent(device: BluetoothDevice?, status: Int) {
            out.post { q.done(); pump() }
        }
    }

    private fun respond(device: BluetoothDevice?, requestId: Int, offset: Int, v: ByteArray) {
        val part = HidGatt.slice(v, offset)
        if (part == null) reply(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
        else reply(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part)
    }

    private fun reply(device: BluetoothDevice?, requestId: Int, status: Int, offset: Int, v: ByteArray?) {
        device ?: return
        try { server?.sendResponse(device, requestId, status, offset, v) } catch (_: Exception) {}
    }

    private fun becomeHost(d: BluetoothDevice) {
        host = d
        connecting = null
        prefs.compLastHost = PREFIX + d.address
        out.post { q.clear() }
        // один компьютер за раз: пока он подключён, другим телефон не виден
        main.post { if (host != null) stopAdvertising() }
        ev.state()
    }

    /** Устройство взялось за мышь (сопряжение, чтение службы HID) — показать «подключается». */
    private fun joining(d: BluetoothDevice?) {
        if (d == null || host != null || connecting?.address == d.address) return
        connecting = d
        ev.state()
    }

    /**
     * Чтобы запрос сопряжения появился на телефоне окном, а не уведомлением. Android (AOSP) показывает его
     * окном, только если открыты настройки Bluetooth или телефон недавно искал устройства (60 с). Компьютер
     * начал подключаться — запускаем поиск на 2 с. На Android 12+ с разрешением «Устройства поблизости»;
     * ниже нужен доступ к местоположению — его не просим, там останется уведомление (подсказка на экране).
     */
    private fun nudgePairingDialog() {
        if (Build.VERSION.SDK_INT < 31) return
        if (ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val a = Bt.adapter(ctx) ?: return
        try { if (!a.isDiscovering) a.startDiscovery() } catch (_: Exception) { return }
        main.postDelayed({ try { a.cancelDiscovery() } catch (_: Exception) {} }, 2_000)
    }

    private fun saveCcc() { prefs.leCcc = ccc.format() }

    private fun isBonded(d: BluetoothDevice) = try { d.bondState == BluetoothDevice.BOND_BONDED } catch (_: Exception) { false }
    private fun isConnected(d: BluetoothDevice) = synchronized(lock) { connected.containsKey(d.address) }
    private fun isLastHost(d: BluetoothDevice) = prefs.compLastHost.equals(PREFIX + d.address, ignoreCase = true)

    private fun batteryPercent(): Int = try {
        (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    } catch (_: Exception) { 100 }

    // ------------------------------------------------------------------ отчёты (поток отправки)

    override fun connect(d: BluetoothDevice) {}

    override fun disconnect() { host?.let { try { server?.cancelConnection(it) } catch (_: Exception) {} } }

    override fun send(id: Int, data: ByteArray) {
        if (host == null) return
        q.push(id, data)
        pump()
    }

    override fun idle(): Boolean = host != null && q.idle(SystemClock.uptimeMillis())

    /** Отдать Android следующее уведомление из очереди, если канал свободен. */
    private fun pump() {
        val now = SystemClock.uptimeMillis()
        if (!q.free(now)) return
        val item = q.poll() ?: return
        val h = host
        val s = server
        val c = synchronized(lock) { reports[item.id] }
        if (h == null || s == null) { q.clear(); return }
        // компьютер не подписан на этот отчёт — не шлём (по правилам GATT и чтобы не тратить канал)
        if (c == null || !ccc.enabled(h.address, item.id)) { pump(); return }
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) s.notifyCharacteristicChanged(h, c, false, item.data) == BluetoothStatusCodes.SUCCESS
            else {
                @Suppress("DEPRECATION")
                c.value = item.data
                @Suppress("DEPRECATION")
                s.notifyCharacteristicChanged(h, c, false)
            }
        } catch (_: Exception) { false }
        if (ok) { q.sent(now); return }
        // Android занят — повторить чуть позже тот же отчёт (порядок важен: нажатие перед отпусканием)
        if (!q.failed()) q.pushFront(item)
        if (!retryPosted) { retryPosted = true; out.postDelayed({ retryPosted = false; pump() }, RETRY_MS) }
    }

    /** Повтор уже стоит в очереди потока отправки (поток отправки). */
    private var retryPosted = false

    override fun bond(d: BluetoothDevice, state: Int, prev: Int) {
        if (state == BluetoothDevice.BOND_BONDING && !stopped && isConnected(d)) { joining(d); return }
        if (state != BluetoothDevice.BOND_NONE) return
        // компьютер забыт — забыть и его подписки (при новом сопряжении он подпишется заново)
        if (ccc.forget(d.address)) saveCcc()
        if (!stopped && prev == BluetoothDevice.BOND_BONDING && connecting?.address == d.address) ev.refused(d)
    }

    companion object {
        const val PREFIX = "le:"
        const val OFF = "off"
        const val NO_LE = "le"
        private const val RETRY_MS = 4L
    }
}
