package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ua.touchbridge.core.Act
import ua.touchbridge.core.Field
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.Cmd
import ua.touchbridge.pad.Pad
import ua.touchbridge.pad.PadController
import ua.touchbridge.pad.Speech
import ua.touchbridge.pad.VoiceCommands
import ua.touchbridge.ui.Ui.add

/** Пульсирующий микрофон: кольцо растёт с громкостью голоса. */
private class MicView(ctx: Context) : View(ctx) {
    var level = 0f
        set(v) { field = v; invalidate() }
    var listening = false
        set(v) { field = v; invalidate() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = C.ACCENT }
    private val icon = IconDrawable(ctx, "mic", C.BG)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        val k = ((level + 2f) / 12f).coerceIn(0f, 1f)
        if (listening) {
            ring.alpha = 60
            c.drawCircle(cx, cy, r * (0.62f + 0.38f * k), ring)
        }
        ring.alpha = 255
        ring.color = if (listening) C.ACCENT else C.TEXT
        c.drawCircle(cx, cy, r * 0.55f, ring)
        val s = (r * 0.6f).toInt()
        icon.background = ring.color
        icon.strokeWidth = 2f
        icon.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
        icon.draw(c)
    }
}

private fun chip(ctx: Context, label: String, on: Boolean, click: () -> Unit) = Ui.text(ctx, label, 14f, if (on) C.BG else C.TEXT, Ui.bold).apply {
    gravity = Gravity.CENTER
    background = Ui.buttonBg(ctx, on)
    minHeight = ctx.dpi(48f)
    setPadding(ctx.dpi(16f), ctx.dpi(8f), ctx.dpi(16f), ctx.dpi(8f))
    setOnClickListener { click() }
}

/**
 * Голос: говорите в телефон-пульт — текст появляется в поле на экране.
 * Режим «Команда»: «назад», «громче», «следующее», «открой тикток», «напиши …».
 */
class VoicePanel(private val act: Activity, private val prefs: Prefs, private val controller: PadController, private val onClose: (View) -> Unit) : Speech.Callback {
    val view: LinearLayout
    private val mic: MicView
    private val text: TextView
    private val info: TextView
    private val modes: LinearLayout
    private val buttons: LinearLayout
    private val speech = Speech(act, this)
    private val main = Handler(Looper.getMainLooper())
    private var mode = "text"
    private var lastText = ""
    var isOpen = false
        private set

    init {
        view = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = Ui.rounded(C.CARD2, 24f, act)
            setPadding(act.dpi(18f), act.dpi(16f), act.dpi(18f), act.dpi(22f))
            isClickable = true
        }
        modes = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        view.addView(modes)
        mic = MicView(act)
        mic.setOnClickListener { listen() }
        view.addView(mic, LinearLayout.LayoutParams(act.dpi(110f), act.dpi(110f)).apply { topMargin = act.dpi(10f) })
        text = Ui.text(act, "", 20f, C.TEXT, Ui.bold).apply { gravity = Gravity.CENTER; minHeight = act.dpi(30f) }
        view.add(text, 6f)
        info = Ui.text(act, "", 14f, C.DIM).apply { gravity = Gravity.CENTER }
        view.add(info, 4f)
        buttons = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        view.add(buttons, 14f)
    }

    fun open(m: String) {
        isOpen = true
        mode = if (m == "command") "command" else "text"
        renderModes()
        listen()
    }

    private fun renderModes() {
        modes.removeAllViews()
        fun add(id: String, label: String) {
            modes.addView(chip(act, label, mode == id) {
                mode = id
                prefs.voiceMode = id
                renderModes()
                listen()
            }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(act.dpi(4f), 0, act.dpi(4f), 0) })
        }
        add("text", tr("Текст", "Текст", "Text"))
        add("command", tr("Команда", "Команда", "Command"))
    }

    private fun listen() {
        text.text = ""
        info.text = if (mode == "text") tr("Сначала нажмите на поле ввода на экране", "Спершу натисніть на поле введення на екрані", "First tap a text field on the screen")
        else if (ua.touchbridge.core.L.lang in setOf("ru", "uk", "en")) tr("Например: «назад», «громче», «следующее», «открой камеру»", "Наприклад: «назад», «гучніше», «наступне», «відкрий камеру»", "E.g. “back”, “louder”, “next video”, “open camera”")
        else tr("Команды понимаются по-английски, по-русски и по-украински: «back», «louder», «next video», «open camera»",
            "Команди розуміються англійською, російською та українською: «back», «louder», «next video», «open camera»",
            "Commands work in English, Russian and Ukrainian: “back”, “louder”, “next video”, “open camera”")
        setButtons(listOf(tr("Закрыть", "Закрити", "Close") to { close() }))
        mic.listening = true
        speech.start(prefs.voiceLang)
    }

    private fun setButtons(list: List<Pair<String, () -> Unit>>) {
        buttons.removeAllViews()
        for ((label, f) in list) {
            buttons.addView(chip(act, label, false, f), LinearLayout.LayoutParams(-2, -2).apply { setMargins(act.dpi(4f), 0, act.dpi(4f), 0) })
        }
    }

    override fun onListening() { mic.listening = true }
    override fun onLevel(rms: Float) { mic.level = rms }
    override fun onPartial(text: String) { this.text.text = text }

    override fun onFinal(text: String) {
        mic.listening = false
        mic.level = 0f
        lastText = text
        this.text.text = text
        val again = tr("Ещё раз", "Ще раз", "Listen again") to { listen() }
        val closeB = tr("Закрыть", "Закрити", "Close") to { close() }
        if (mode == "text") {
            if (prefs.voiceAutoInsert) {
                insert(text, false)
                info.text = tr("Вставлено в поле на экране", "Вставлено в поле на екрані", "Inserted into the field on the screen")
                setButtons(listOf(
                    tr("Отменить", "Скасувати", "Undo") to { Pad.send(P.TEXT_UNDO); info.text = tr("Отменено", "Скасовано", "Undone") },
                    "↵ " + tr("Отправить", "Надіслати", "Send") to { Pad.send(P.IME_ENTER); close() },
                    again, closeB,
                ))
            } else {
                info.text = ""
                setButtons(listOf(
                    tr("Вставить", "Вставити", "Insert") to { insert(text, false); close() },
                    "↵ " + tr("Отправить", "Надіслати", "Send") to { insert(text, true); close() },
                    again,
                ))
            }
            return
        }
        when (val cmd = VoiceCommands.parse(text)) {
            is Cmd.Do -> {
                repeat(cmd.times) { i -> main.postDelayed({ controller.run(cmd.act) }, i * 180L) }
                info.text = "✓ " + cmd.act.title + (if (cmd.times > 1) " ×${cmd.times}" else "")
                setButtons(listOf(again, closeB))
                if (cmd.act.where == ua.touchbridge.core.Where.PAD) close()
            }
            is Cmd.Open -> {
                Pad.send(P.APP_OPEN_NAME, Out().str(cmd.app).done())
                info.text = trf("Открываю «{0}»", "Відкриваю «{0}»", "Opening “{0}”", cmd.app)
                setButtons(listOf(again, closeB))
            }
            is Cmd.Type -> {
                insert(cmd.text, false)
                info.text = tr("Вставлено", "Вставлено", "Inserted")
                setButtons(listOf(again, closeB))
            }
            null -> {
                info.text = tr("Не понял команду", "Не зрозумів команду", "Command not recognized")
                setButtons(listOf(tr("Вставить как текст", "Вставити як текст", "Insert as text") to { insert(text, false); close() }, again, closeB))
            }
        }
    }

    private fun insert(t: String, enter: Boolean) = Pad.send(P.TEXT_INSERT, Out().str(t).bool(enter).done())

    override fun onError(msg: String) {
        mic.listening = false
        mic.level = 0f
        info.text = msg
        setButtons(listOf(tr("Ещё раз", "Ще раз", "Try again") to { listen() }, tr("Закрыть", "Закрити", "Close") to { close() }))
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        speech.stop()
        main.removeCallbacksAndMessages(null)
        onClose(view)
    }
}

/** EditText, который сообщает о перемещении курсора. */
private class MirrorEdit(ctx: Context) : EditText(ctx) {
    var onSelection: ((Int, Int) -> Unit)? = null
    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelection?.invoke(selStart, selEnd)
    }
}

/**
 * Клавиатура: поле на этом телефоне — зеркало поля ввода на экране. Печатайте своей клавиатурой
 * (с подсказками и свайп-набором), текст сразу появляется на экране.
 */
class KeyboardPanel(private val act: Activity, private val onClose: (View) -> Unit) {
    val view: LinearLayout
    private val edit: MirrorEdit
    private val note: TextView
    private val main = Handler(Looper.getMainLooper())
    private var applying = false
    private var lastLocalEdit = 0L
    private val push = Runnable { pushNow() }

    private fun pushNow() {
        Pad.send(P.FIELD_SET, Out().str(edit.text.toString()).i32(edit.selectionStart).i32(edit.selectionEnd).done())
    }

    init {
        view = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(C.CARD2, 24f, act)
            setPadding(act.dpi(14f), act.dpi(12f), act.dpi(14f), act.dpi(12f))
            isClickable = true
        }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(act, tr("Текст на экране", "Текст на екрані", "Text on the screen"), 15f, C.TEXT, Ui.bold), Ui.lp(0, -2, 1f))
        head.addView(Ui.icon(act, "close", 22f, C.DIM).apply {
            setPadding(act.dpi(13f), act.dpi(13f), act.dpi(13f), act.dpi(13f))
            background = Ui.pressable(Ui.rounded(0, 24f, act))
            contentDescription = tr("Закрыть", "Закрити", "Close")
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(act.dpi(48f), act.dpi(48f)))
        view.addView(head)
        note = Ui.text(act, "", 13f, C.WARN)
        view.add(note, 4f)
        edit = MirrorEdit(act).apply {
            setTextColor(C.TEXT)
            setHintTextColor(C.FAINT)
            textSize = 17f
            minLines = 2
            maxLines = 5
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = Ui.rounded(C.CARD2, 14f, act)
            setPadding(act.dpi(12f), act.dpi(10f), act.dpi(12f), act.dpi(10f))
            hint = tr("Печатайте здесь — текст появится на экране", "Друкуйте тут — текст з'явиться на екрані", "Type here — the text appears on the screen")
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (applying) return
                lastLocalEdit = System.currentTimeMillis()
                main.removeCallbacks(push)
                main.postDelayed(push, 120)
            }
        })
        edit.onSelection = { _, _ ->
            if (!applying) {
                lastLocalEdit = System.currentTimeMillis()
                main.removeCallbacks(push)
                main.postDelayed(push, 200)
            }
        }
        view.add(edit, 8f)
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(chip(act, "⌫ " + tr("слово", "слово", "word"), false) { Pad.send(P.TEXT_DELETE, Out().bool(true).done()) },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = act.dpi(8f) })
        row.addView(chip(act, tr("Очистить", "Очистити", "Clear"), false) { edit.setText("") },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = act.dpi(8f) })
        row.addView(chip(act, "↵ " + tr("Отправить", "Надіслати", "Send"), true) {
            main.removeCallbacks(push); push.run()
            main.postDelayed({ Pad.send(P.IME_ENTER) }, 150)
        })
        view.add(row, 10f)
    }

    fun open() {
        note.text = ""
        Pad.send(P.FIELD_WATCH, Out().bool(true).done())
        Pad.send(P.FIELD_GET)
        edit.requestFocus()
        main.postDelayed({
            (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    fun onField(f: Field) {
        note.text = if (f.present) "" else tr("Нажмите на поле ввода на экране (двойной тап)", "Натисніть на поле введення на екрані (подвійний тап)", "Double-tap a text field on the screen")
        if (f.present && f.hint.isNotEmpty()) edit.hint = f.hint
        if (!f.present || System.currentTimeMillis() - lastLocalEdit < 900) return
        if (edit.text.toString() == f.text) return
        applying = true
        edit.setText(f.text)
        edit.setSelection(f.selStart.coerceIn(0, f.text.length), f.selEnd.coerceIn(0, f.text.length))
        applying = false
    }

    fun close() {
        Pad.send(P.FIELD_WATCH, Out().bool(false).done())
        main.removeCallbacksAndMessages(null)
        (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(edit.windowToken, 0)
        onClose(view)
    }
}

/** Приложения на экране: список со значками и поиском, нажатие — открыть на экране. */
class AppsPanel(private val act: Activity, private val onClose: (View) -> Unit) {
    val view: FrameLayout = FrameLayout(act).apply { setBackgroundColor(0xF50B0D10.toInt()); isClickable = true } // фон приложения C.BG, почти непрозрачный
    private val grid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val search: EditText
    private val status: TextView
    private val iconViews = HashMap<String, ImageView>()

    init {
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dpi(16f), act.dpi(14f), act.dpi(16f), 0) }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(act, tr("Приложения на экране", "Застосунки на екрані", "Apps on the screen"), 18f, C.TEXT, Ui.bold), Ui.lp(0, -2, 1f))
        head.addView(Ui.icon(act, "close", 24f, C.DIM).apply {
            setPadding(act.dpi(12f), act.dpi(12f), act.dpi(12f), act.dpi(12f))
            background = Ui.pressable(Ui.rounded(0, 24f, act))
            contentDescription = tr("Закрыть", "Закрити", "Close")
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(act.dpi(48f), act.dpi(48f)))
        col.addView(head)
        search = EditText(act).apply {
            setTextColor(C.TEXT); setHintTextColor(C.FAINT)
            hint = tr("Поиск", "Пошук", "Search")
            isSingleLine = true
            background = Ui.rounded(C.CARD2, 14f, act)
            setPadding(act.dpi(12f), act.dpi(10f), act.dpi(12f), act.dpi(10f))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = rebuild()
            })
        }
        col.add(search, 10f)
        status = Ui.caption(act, "")
        col.add(status, 8f)
        val sv = ScrollView(act)
        sv.addView(grid)
        col.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(col, FrameLayout.LayoutParams(-1, -1))
    }

    fun open() {
        if (Pad.apps.isEmpty()) Pad.send(P.APPS_GET)
        rebuild()
    }

    /** Список пришёл — перестроить; пришли значки — подставить. */
    fun refresh() {
        if (iconViews.isEmpty() || grid.childCount == 0) { rebuild(); return }
        for ((pkg, iv) in iconViews) Pad.icons[pkg]?.let { if (iv.tag != "set") { iv.setImageBitmap(it); iv.tag = "set" } }
        if (Pad.apps.size != countShown) rebuild()
    }

    private var countShown = -1

    @SuppressLint("SetTextI18n")
    private fun rebuild() {
        grid.removeAllViews()
        iconViews.clear()
        val q = ua.touchbridge.core.L.fold(search.text.toString().trim())
        val apps = Pad.apps
        countShown = apps.size
        status.text = if (apps.isEmpty()) tr("Загружаю список…", "Завантажую список…", "Loading…") else ""
        val list = if (q.isEmpty()) apps else apps.filter { ua.touchbridge.core.L.fold(it.second).contains(q) }
        if (apps.isNotEmpty() && list.isEmpty()) status.text = tr("Ничего не найдено", "Нічого не знайдено", "Nothing found")
        val cols = 4
        var row: LinearLayout? = null
        list.forEachIndexed { i, (pkg, label) ->
            if (i % cols == 0) {
                row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row)
            }
            val cell = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, act.dpi(10f), 0, act.dpi(10f))
                background = Ui.pressable(Ui.rounded(0, 14f, act))
                setOnClickListener {
                    Pad.send(P.APP_LAUNCH, Out().str(pkg).done())
                    close()
                }
            }
            val iv = ImageView(act)
            val bmp = Pad.icons[pkg]
            if (bmp != null) { iv.setImageBitmap(bmp); iv.tag = "set" }
            else iv.setImageDrawable(Ui.rounded(C.CARD2, 14f, act))
            iconViews[pkg] = iv
            cell.addView(iv, LinearLayout.LayoutParams(act.dpi(48f), act.dpi(48f)))
            cell.addView(Ui.text(act, label, 12f, C.TEXT).apply { gravity = Gravity.CENTER; maxLines = 2 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dpi(6f) })
            row!!.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val rest = list.size % cols
        if (rest != 0) repeat(cols - rest) { row?.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) }
    }

    fun close() = onClose(view)
}
