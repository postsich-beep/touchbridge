package ua.touchbridge.core

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class BtConn(private val s: BluetoothSocket) : Conn {
    override val input: InputStream = s.inputStream
    override val output: OutputStream = s.outputStream
    override val kind = "bt"
    override val address: String = s.remoteDevice.address
    override fun close() { try { s.close() } catch (_: Exception) {} }
}

/**
 * Bluetooth Classic RFCOMM без системного сопряжения (insecure-сокет). Свою защиту даёт рукопожатие
 * TouchBridge: шифрование и код. Экран слушает сокет, тач-панель подключается к нему по MAC.
 */
@SuppressLint("MissingPermission")
object Bt {
    val SERVICE: UUID = UUID.fromString("5f1c9c62-6c7e-4b8e-9d1a-7b2e3c4d5e6f")
    const val SERVICE_NAME = "TouchBridge"

    fun adapter(ctx: Context): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isOn(ctx: Context): Boolean = try { adapter(ctx)?.isEnabled == true } catch (_: Exception) { false }

    /** Разрешения Bluetooth для текущей версии Android. */
    fun permissions(forScan: Boolean, forAdvertise: Boolean): Array<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (forScan) list.add(Manifest.permission.BLUETOOTH_SCAN)
            if (forAdvertise) list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        } else if (forScan && Build.VERSION.SDK_INT >= 23) {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return list.toTypedArray()
    }

    fun hasPermissions(ctx: Context, forScan: Boolean, forAdvertise: Boolean): Boolean =
        permissions(forScan, forAdvertise).all {
            ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    /** Android 6–11 отдаёт результаты поиска только при включённой геолокации. */
    fun needsLocationOn(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31 || Build.VERSION.SDK_INT < 23) return false
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        val on = if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        return !on
    }

    fun myName(ctx: Context): String = try { adapter(ctx)?.name } catch (_: Exception) { null }
        ?.takeIf { it.isNotBlank() } ?: (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL)

    fun listen(ctx: Context): BluetoothServerSocket? =
        adapter(ctx)?.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, SERVICE)

    /** Блокирующее подключение к экрану по MAC. Отменить можно через close() возвращённого сокета из другого потока. */
    fun connect(ctx: Context, mac: String, holder: (BluetoothSocket) -> Unit = {}): BtConn {
        val a = adapter(ctx) ?: throw java.io.IOException("no bluetooth")
        try { a.cancelDiscovery() } catch (_: Exception) {}
        val dev = a.getRemoteDevice(mac)
        val s = dev.createInsecureRfcommSocketToServiceRecord(SERVICE)
        holder(s)
        s.connect()
        return BtConn(s)
    }

    /** Телефоны, планшеты и компьютеры — среди них может быть экран TouchBridge. Наушники и часы отсеиваем. */
    fun looksLikeScreen(d: BluetoothDevice): Boolean {
        val c = try { d.bluetoothClass?.majorDeviceClass } catch (_: Exception) { null } ?: return true
        return c == BluetoothClass.Device.Major.PHONE || c == BluetoothClass.Device.Major.COMPUTER ||
            c == BluetoothClass.Device.Major.UNCATEGORIZED || c == BluetoothClass.Device.Major.MISC
    }

    /** Настольный компьютер или ноутбук (см. Computer.isPcClass). */
    fun isPc(d: BluetoothDevice): Boolean {
        val c = try { d.bluetoothClass?.deviceClass } catch (_: Exception) { null } ?: return false
        return ua.touchbridge.pad.Computer.isPcClass(c)
    }

    fun bonded(ctx: Context): List<BluetoothDevice> = try {
        adapter(ctx)?.bondedDevices?.filter { looksLikeScreen(it) } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    fun deviceName(d: BluetoothDevice): String = try { d.name } catch (_: Exception) { null } ?: d.address
}

/** Поиск устройств Bluetooth поблизости (Classic discovery, ~12 с). */
@SuppressLint("MissingPermission")
class BtScanner(private val ctx: Context, private val onFound: (BluetoothDevice) -> Unit, private val onDone: () -> Unit) {
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    @Suppress("DEPRECATION")
                    val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    if (d != null && Bt.looksLikeScreen(d)) onFound(d)
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> { stop(); onDone() }
            }
        }
    }

    fun start(): Boolean {
        val a = Bt.adapter(ctx) ?: return false
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(receiver, f)
            registered = true
        }
        return try {
            if (a.isDiscovering) a.cancelDiscovery()
            a.startDiscovery()
        } catch (_: Exception) { false }
    }

    fun stop() {
        try { Bt.adapter(ctx)?.cancelDiscovery() } catch (_: Exception) {}
        if (registered) { try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}; registered = false }
    }
}
