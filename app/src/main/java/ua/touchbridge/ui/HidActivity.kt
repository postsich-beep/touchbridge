package ua.touchbridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Act
import ua.touchbridge.core.Bt
import ua.touchbridge.core.tr
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.Hid
import ua.touchbridge.pad.HidSink
import ua.touchbridge.pad.NoSink
import ua.touchbridge.pad.PadController
import ua.touchbridge.pad.Sched
import ua.touchbridge.pad.Speech
import ua.touchbridge.ui.Ui.add

/**
 * Лаборатория: «Мышь для компьютера и ТВ». Телефон становится Bluetooth-мышью с колесом,
 * мультимедиа-клавишами и клавиатурой (текст и голос печатаются на компьютере).
 */
@SuppressLint("MissingPermission")
class HidActivity : Base(), Hid.Listener {
    private val main = Handler(Looper.getMainLooper())
    private var hid: Hid? = null
    private lateinit var status: TextView
    private lateinit var hosts: LinearLayout
    private lateinit var touchpad: TouchpadView
    private lateinit var controller: PadController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
        val top = Ui.column(this, 16f)
        top.add(Ui.title(this, tr("Мышь для компьютера и ТВ", "Миша для комп'ютера й ТВ", "Mouse for PC and TV")).apply { textSize = 20f })
        status = Ui.caption(this, "")
        top.add(status, 4f)
        hosts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.add(HorizontalScrollView(this).apply { addView(hosts) }, 8f)
        root.addView(top)

        val keys = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dpi(6f), 0, dpi(6f), dpi(4f)) }
        fun key(icon: String, f: () -> Unit) = keys.addView(Ui.icon(this, icon, 24f).apply {
            setPadding(dpi(10f), dpi(10f), dpi(10f), dpi(10f))
            background = Ui.pressable(Ui.rounded(C.CARD, 14f, this@HidActivity, C.LINE, 1f))
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(0, dpi(46f), 1f).apply { setMargins(dpi(3f), 0, dpi(3f), 0) })
        key("back") { controller.run(Act.BACK) }
        key("home") { controller.run(Act.HOME) }
        key("vol_down") { controller.run(Act.VOL_DOWN) }
        key("vol_up") { controller.run(Act.VOL_UP) }
        key("play") { controller.run(Act.PLAY) }
        key("keyboard") { typeDialog() }
        key("mic") { dictate() }
        root.addView(keys)

        touchpad = TouchpadView(this)
        touchpad.hint = Help.gestures
        root.addView(touchpad, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        val sched = object : Sched {
            override fun post(delayMs: Long, r: () -> Unit): Any { val run = Runnable { r() }; main.postDelayed(run, delayMs); return run }
            override fun cancel(token: Any?) { (token as? Runnable)?.let { main.removeCallbacks(it) } }
        }
        // классы профиля HID есть только в Android 9+, на старых даже не создаём их
        val h = if (Build.VERSION.SDK_INT >= 28) Hid(this, this) else null
        hid = h
        controller = PadController(this, prefs, if (h != null) HidSink(h) else NoSink) {}
        // у мыши нет «живого» листания страниц — два пальца в стороны дают «назад/вперёд»
        touchpad.engine = GestureEngine(sched, controller).apply { tapToClick = true; panHorizontal = false }
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT < 28) {
            status.text = tr("Нужен Android 9 или новее", "Потрібен Android 9 або новіший", "Needs Android 9 or newer")
            return
        }
        if (!Bt.hasPermissions(this, forScan = false, forAdvertise = true)) {
            requestPermissions(Bt.permissions(forScan = false, forAdvertise = true), 1)
            return
        }
        hid?.start()
        render()
    }

    override fun onStop() {
        super.onStop()
        hid?.stop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) { hid?.start(); render() }
    }

    override fun onHidState(registered: Boolean, host: BluetoothDevice?, connecting: Boolean) = render()

    override fun onHidError(msg: String) {
        status.text = tr("Этот телефон не поддерживает режим Bluetooth-мыши ($msg)", "Цей телефон не підтримує режим Bluetooth-миші ($msg)", "This phone does not support Bluetooth mouse mode ($msg)")
    }

    private fun render() {
        val h = hid ?: return
        val host = h.host
        status.text = when {
            host != null -> tr("Подключено: ", "Підключено: ", "Connected: ") + Bt.deviceName(host)
            h.registered -> tr("Готово. На компьютере/ТВ откройте Bluetooth и подключите этот телефон — или выберите устройство ниже.",
                "Готово. На комп'ютері/ТВ відкрийте Bluetooth і підключіть цей телефон — або оберіть пристрій нижче.",
                "Ready. On the PC/TV open Bluetooth and connect this phone — or pick a device below.")
            else -> tr("Запускаю…", "Запускаю…", "Starting…")
        }
        touchpad.message = if (host == null) tr("Нет подключения", "Немає підключення", "Not connected") else null
        hosts.removeAllViews()
        hosts.addView(chipButton(tr("Сделать видимым", "Зробити видимим", "Make visible")) {
            try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)) } catch (_: Exception) {}
        })
        val bonded = try { Bt.adapter(this)?.bondedDevices?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
        for (d in bonded) {
            hosts.addView(chipButton((if (d == host) "✓ " else "") + Bt.deviceName(d)) { if (d == host) h.disconnect() else h.connect(d) })
        }
        hosts.addView(chipButton(tr("Раскладка: ", "Розкладка: ", "Layout: ") + prefs.hidLayout.uppercase()) {
            val opts = arrayOf("en", "ru", "uk")
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(tr("Раскладка на компьютере", "Розкладка на комп'ютері", "Keyboard layout on the PC"))
                .setItems(arrayOf("English", "Русская", "Українська")) { _, i -> prefs.hidLayout = opts[i]; render() }.show()
        })
    }

    private fun chipButton(label: String, f: () -> Unit) = Ui.text(this, label, 14f, C.TEXT, Ui.bold).apply {
        background = Ui.pressable(Ui.rounded(C.CARD, 16f, this@HidActivity, C.LINE, 1f))
        setPadding(dpi(14f), dpi(8f), dpi(14f), dpi(8f))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(8f) }
        setOnClickListener { f() }
    }

    private fun typeDialog() {
        val input = EditText(this).apply { setTextColor(C.TEXT); hint = tr("Текст для компьютера", "Текст для комп'ютера", "Text for the PC") }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setView(FrameLayout(this).apply { setPadding(dpi(20f), dpi(12f), dpi(20f), 0); addView(input) })
            .setPositiveButton(tr("Напечатать", "Надрукувати", "Type")) { _, _ -> hid?.type(input.text.toString(), prefs.hidLayout) }
            .setNeutralButton("↵") { _, _ -> hid?.type(input.text.toString() + "\n", prefs.hidLayout) }
            .setNegativeButton(tr("Отмена", "Скасувати", "Cancel"), null).show()
    }

    private var speech: Speech? = null

    private fun dictate() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        Ui.toast(this, tr("Говорите…", "Говоріть…", "Speak…"))
        speech?.stop()
        speech = Speech(this, object : Speech.Callback {
            override fun onListening() {}
            override fun onLevel(rms: Float) {}
            override fun onPartial(text: String) {}
            override fun onFinal(text: String) { hid?.type(text + " ", prefs.hidLayout) }
            override fun onError(msg: String) { Ui.toast(this@HidActivity, msg) }
        }).also { it.start(prefs.voiceLang) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (hid?.host != null && prefs.volumeKeys) when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { controller.run(Act.VOL_UP); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { controller.run(Act.VOL_DOWN); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        speech?.stop()
        super.onDestroy()
    }
}
