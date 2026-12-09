package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.app.AlertDialog
import ua.touchbridge.core.Act
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.Where
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.pad.MicReader
import ua.touchbridge.pad.VoiceStore
import ua.touchbridge.ui.Ui.add
import ua.touchbridge.voice.Matcher
import ua.touchbridge.voice.Augment
import ua.touchbridge.voice.Mfcc
import ua.touchbridge.voice.OwnVoice
import ua.touchbridge.voice.Pitch
import ua.touchbridge.voice.Sensitivity
import ua.touchbridge.voice.Template
import ua.touchbridge.voice.Vad
import ua.touchbridge.voice.VoiceCmd
import ua.touchbridge.voice.VoiceCmds
import ua.touchbridge.voice.VoiceGate

/**
 * ④ «Голос» → «Голосовые команды» (1.9): список команд (6 стандартных и до 8 своих), у каждой — слово,
 * действие и свой голос. Запись: сказать слово 3 раза (непохожий образец не берётся), потом ещё раз —
 * проверка. Не голос (стук, щелчок) не берётся; запоминается и громкость голоса — тише неё команда не считается
 * (далёкий разговор). Слово, похожее на другую команду, — подсказка выбрать другое. Пока панель открыта, вкладка
 * не слушает команды (микрофон один).
 *
 * ensureMic — спросить разрешение на микрофон и потом выполнить; onChanged — команды или образцы поменялись.
 */
class VoiceCmdsPanel(
    private val act: Activity,
    private val prefs: Prefs,
    private val store: VoiceStore,
    private val ensureMic: (then: () -> Unit) -> Unit,
    private val vibrate: (Long) -> Unit,
    private val onClose: (View) -> Unit,
    private val onChanged: () -> Unit,
) {
    val view: FrameLayout = FrameLayout(act).apply { setBackgroundColor(0xF50B0D10.toInt()); isClickable = true }
    private val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dpi(16f), act.dpi(14f), act.dpi(16f), act.dpi(16f)) }
    private val main = Handler(Looper.getMainLooper())
    var isOpen = false
        private set

    // запись
    private var mic: MicReader? = null
    private var vad = Vad()
    /** Каким микрофоном записаны новые образцы (гарнитура / телефон). */
    private var recMic = ""
    private val mfcc = Mfcc()
    private val pending = ArrayList<Array<FloatArray>>()
    /** Громкость каждого образца из pending (дБ); короче pending — громкость старых образцов неизвестна. */
    private val pendingDb = ArrayList<Float>()
    /** Копии образцов в шуме и «в комнате» (Augment) — для сохранения и проверки. */
    private val pendingAug = ArrayList<Array<FloatArray>>()
    /** Образцы менялись в этом окне (иначе «Готово» не трогает записанное и выученное в работе). */
    private var dirty = false
    /** Проверка — как во вкладке: с примеркой к шуму, «почти» и повтором (без учёбы). */
    @Volatile private var testOwn: OwnVoice? = null
    private var editId: String? = null
    private var word = ""
    private var actId = ""
    @Volatile private var stage = IDLE
    private var status: TextView? = null
    private var dots: LinearLayout? = null
    private var micBtn: View? = null
    /** «Не слушать» для потока микрофона (Vad живёт на нём). */
    @Volatile private var deafReq = 0

    init {
        view.addView(ScrollView(act).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
    }

    fun open() {
        isOpen = true
        showList()
    }

    /** Закрыть (✕, «Назад» телефона): правка слова и действия не теряется, пустая своя команда убирается. */
    fun close() {
        stopMic()
        if (editId != null) keepEdit()
        editId = null
        isOpen = false
        onClose(view)
    }

    /** Пульт ушёл с экрана: микрофон панели выключить, сама панель остаётся (вернутся — продолжат). */
    fun pause() {
        stopMic()
        if (stage != IDLE) say("")
    }

    // ------------------------------------------------------------------ список

    private fun head(title: String, back: (() -> Unit)?) {
        val h = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (back != null) h.addView(iconBtn("back", tr("Назад", "Назад", "Back"), back), LinearLayout.LayoutParams(act.dpi(48f), act.dpi(48f)))
        h.addView(Ui.text(act, title, 18f, C.TEXT, Ui.bold).apply { maxLines = 2 }, Ui.lp(0, -2, 1f))
        h.addView(iconBtn("close", tr("Закрыть", "Закрити", "Close")) { close() }, LinearLayout.LayoutParams(act.dpi(48f), act.dpi(48f)))
        col.addView(h)
    }

    private fun iconBtn(icon: String, desc: String, click: () -> Unit) = Ui.icon(act, icon, 24f, C.DIM).apply {
        setPadding(act.dpi(12f), act.dpi(12f), act.dpi(12f), act.dpi(12f))
        background = Ui.pressable(Ui.rounded(0, 24f, act))
        contentDescription = desc
        setOnClickListener { click() }
    }

    private fun actOf(id: String): Act = Act.values().firstOrNull { it.id == id } ?: Act.NONE

    private fun showList() {
        stopMic()
        editId = null
        col.removeAllViews()
        head(tr("Голосовые команды", "Голосові команди", "Voice commands"), null)
        val own = store.hasSamples()
        col.add(Ui.caption(act, if (own) tr("Записан свой голос — пульт слышит только записанные слова, без интернета",
            "Записано свій голос — пульт чує лише записані слова, без інтернету",
            "Your voice is recorded — the remote hears only recorded words, no internet needed")
        else tr("Стандартные слова понимает распознавание речи телефона. Запишите свой голос — пульт будет слышать только вас, без интернета",
            "Стандартні слова розуміє розпізнавання мовлення телефона. Запишіть свій голос — пульт чутиме лише вас, без інтернету",
            "Standard words are understood by the phone's speech recognition. Record your voice — the remote will hear only you, no internet needed")), 2f)
        // чувствительность микрофона (08.12: гарнитура Type-C тише встроенного микрофона)
        col.add(Ui.row(act, "mic", tr("Чувствительность микрофона", "Чутливість мікрофона", "Microphone sensitivity"), sensName(prefs.voiceSens),
            Ui.icon(act, "chevron", 20f, C.DIM)) { chooseSens() }, 6f)
        val cmds = store.cmds
        for (c in cmds) {
            val n = store.samples(c.id).size
            val a = actOf(c.act)
            val sub = a.title + " · " + when {
                // записан до строгого режима (08.12): громкость голоса неизвестна — лучше записать заново
                store.oldSamples(c.id) -> tr("запишите голос заново", "запишіть голос заново", "record your voice again")
                n > 0 -> "●".repeat(minOf(n, 3)) + " " + tr("голос записан", "голос записано", "voice recorded")
                else -> tr("голос не записан", "голос не записано", "voice not recorded")
            }
            col.add(Ui.row(act, a.icon, "«${c.word}»", sub) { edit(c.id) }, 4f)
        }
        val next = VoiceCmds.newId(cmds)
        if (next != null) col.add(Ui.button(act, tr("Своя команда", "Своя команда", "Custom command"), "add") {
            store.put(VoiceCmd(next, "", "like"))
            edit(next)
        }, 12f)
        col.add(Ui.caption(act, tr("Образцы голоса хранятся только на этом телефоне", "Зразки голосу зберігаються лише на цьому телефоні",
            "Voice samples stay on this phone only")), 14f)
    }

    private fun sensName(l: Int) = when (Sensitivity.clamp(l)) {
        Sensitivity.LOW -> tr("Низкая — для громкого цеха", "Низька — для гучного цеху", "Low — for loud places")
        Sensitivity.NORMAL -> tr("Обычная", "Звичайна", "Normal")
        Sensitivity.HIGH -> tr("Высокая", "Висока", "High")
        else -> tr("Максимальная — тихий микрофон, гарнитура", "Максимальна — тихий мікрофон, гарнітура", "Maximum — quiet mic, headset")
    }

    private fun chooseSens() {
        val levels = listOf(Sensitivity.LOW, Sensitivity.NORMAL, Sensitivity.HIGH, Sensitivity.MAX)
        AlertDialog.Builder(act, ua.touchbridge.R.style.Theme_TB_Dialog)
            .setTitle(tr("Чувствительность микрофона", "Чутливість мікрофона", "Microphone sensitivity"))
            .setSingleChoiceItems(levels.map { sensName(it) }.toTypedArray(), levels.indexOf(Sensitivity.clamp(prefs.voiceSens))) { d, i ->
                prefs.voiceSens = levels[i]
                d.dismiss()
                onChanged()
                showList()
            }.show()
    }

    // ------------------------------------------------------------------ одна команда

    @SuppressLint("SetTextI18n")
    /** reload = false — вернуться к окну команды, не трогая несохранённое (слово, действие, новые образцы). */
    private fun edit(id: String, reload: Boolean = true) {
        stopMic()
        val c = store.cmd(id) ?: return showList()
        editId = id
        if (reload) load(id, c)
        stage = IDLE
        renderEdit(id, c)
    }

    private fun load(id: String, c: VoiceCmd) {
        word = c.word
        actId = c.act
        pending.clear()
        pending.addAll(store.samples(id))
        pendingDb.clear()
        store.levelOf(id).takeIf { !it.isNaN() }?.let { db -> repeat(pending.size) { pendingDb.add(db) } }
        pendingAug.clear()
        pendingAug.addAll(store.augOf(id))
        dirty = false
        testOwn = null
        // «Готово» без новой записи — микрофон и громкость прежних образцов остаются
        recMic = store.micOf(id)
    }

    private fun renderEdit(id: String, c: VoiceCmd) {
        col.removeAllViews()
        head(if (c.word.isNotEmpty()) "«${c.word}»" else tr("Своя команда", "Своя команда", "Custom command")) { leave() }

        if (!c.std) {
            col.add(EditText(act).apply {
                setTextColor(C.TEXT); setHintTextColor(C.FAINT)
                hint = tr("Слово, например «лайк»", "Слово, наприклад «лайк»", "A word, e.g. “like”")
                setText(word)
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT
                background = Ui.rounded(C.CARD2, 14f, act)
                setPadding(act.dpi(12f), act.dpi(12f), act.dpi(12f), act.dpi(12f))
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { word = VoiceCmds.cleanWord(s?.toString() ?: "") }
                })
            }, 6f)
        }
        val a = actOf(actId)
        col.add(Ui.row(act, a.icon, a.title, tr("Что сделать на экране", "Що зробити на екрані", "What to do on the screen"),
            Ui.icon(act, "chevron", 20f, C.DIM)) { chooseAct() }, 8f)

        col.add(Ui.text(act, tr("Записать свой голос", "Записати свій голос", "Record your voice"), 16f, C.TEXT, Ui.bold), 18f)
        col.add(Ui.caption(act, tr("Скажите команду 3 раза. Записывайте там, где будете командовать, — в том же шуме",
            "Скажіть команду 3 рази. Записуйте там, де будете командувати, — у тому ж шумі",
            "Say the command 3 times. Record where you'll use it — in the same noise")), 4f)
        // гарнитура вставлена — образцы запишутся её микрофоном; команды потом тоже слушаются ею
        if (MicReader.headsetInput(act) != null) col.add(Ui.caption(act, tr("Вставлена гарнитура — записываю её микрофоном. Командуйте потом тоже с ней",
            "Вставлено гарнітуру — записую її мікрофоном. Командуйте потім теж із нею",
            "A headset is plugged in — recording with its mic. Use it for commands too")).apply { setTextColor(C.ACCENT) }, 4f)
        if (store.oldSamples(id)) col.add(Ui.caption(act, tr("Голос записан прежней версией — нажмите «Повторить» и запишите заново: пульт примерит его к шуму и расстоянию и будет узнавать лучше",
            "Голос записано попередньою версією — натисніть «Повторити» і запишіть заново: пульт приміряє його до шуму й відстані та впізнаватиме краще",
            "This voice was recorded by an older version — tap Redo and record again: the remote will fit it to noise and distance and recognize it better")).apply { setTextColor(C.WARN) }, 4f)
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val m = Ui.icon(act, "mic", 28f, C.BG).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = Ui.pressable(Ui.rounded(C.ACCENT, 32f, act))
            contentDescription = tr("Записать свой голос", "Записати свій голос", "Record your voice")
            setOnClickListener { ensureMic { toggleRec() } }
        }
        micBtn = m
        row.addView(m, LinearLayout.LayoutParams(act.dpi(64f), act.dpi(64f)))
        val d = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dots = d
        row.addView(d, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dpi(16f) })
        col.add(row, 10f)
        val st = Ui.text(act, "", 15f, C.TEXT).apply { minHeight = act.dpi(44f) }
        status = st
        col.add(st, 8f)
        renderDots()

        val btns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(Ui.button(act, tr("Повторить", "Повторити", "Redo"), "refresh") { redo() }, Ui.lp(0, -2, 1f))
        btns.addView(View(act), LinearLayout.LayoutParams(act.dpi(10f), 1))
        btns.addView(Ui.button(act, tr("Готово", "Готово", "Done"), "check", primary = true) { save() }, Ui.lp(0, -2, 1f))
        col.add(btns, 16f)
        col.add(Ui.button(act, if (c.std) tr("Как было по умолчанию", "Як було за замовчуванням", "Reset to default")
            else tr("Удалить", "Видалити", "Delete"), if (c.std) "undo" else "close") {
            store.remove(id)
            onChanged()
            showList()
        }, 10f)
    }

    private fun renderDots() {
        val d = dots ?: return
        d.removeAllViews()
        for (i in 0 until 3) d.addView(View(act).apply {
            background = Ui.rounded(if (i < pending.size) C.OK else C.LINE, 7f, act)
        }, LinearLayout.LayoutParams(act.dpi(14f), act.dpi(14f)).apply { rightMargin = act.dpi(8f) })
    }

    private fun say(s: String, color: Int = C.TEXT) { status?.let { it.text = s; it.setTextColor(color) } }

    private fun chooseAct() {
        stopMic()
        val id = editId ?: return
        col.removeAllViews()
        head(tr("Что сделать на экране", "Що зробити на екрані", "What to do on the screen")) { saveFields(); edit(id, reload = false) }
        for (a in Act.values().filter { it.where == Where.SCREEN }) {
            col.add(Ui.row(act, a.icon, a.title, null, if (a.id == actId) Ui.icon(act, "check", 20f, C.ACCENT) else null) {
                actId = a.id
                saveFields()
                // записанные, но ещё не сохранённые образцы не терять
                edit(id, reload = false)
            }, 2f)
        }
    }

    /** Слово и действие — сразу в список (образцы — только по «Готово»). */
    private fun saveFields() {
        val id = editId ?: return
        val c = store.cmd(id) ?: return
        store.put(c.with(word = if (c.std) c.word else word, act = actId))
    }

    private fun leave() {
        keepEdit()
        showList()
    }

    private fun keepEdit() {
        val id = editId ?: return
        saveFields()
        // своя команда без слова и без голоса — не нужна
        store.cmd(id)?.let { if (!it.std && it.word.isBlank() && store.samples(id).isEmpty()) store.remove(id) }
        onChanged()
    }

    private fun save() {
        val id = editId ?: return
        stopMic()
        // что записано сейчас — то и образцы (после «Повторить» без записи голос стирается)
        val db = if (pendingDb.size == pending.size) VoiceGate.level(pendingDb) else Float.NaN
        if (dirty) store.setSamples(id, ArrayList(pending), recMic, db, ArrayList(pendingAug))
        val c = store.cmd(id)
        if (c != null && !c.std && word.isBlank()) word = actOf(actId).title
        saveFields()
        onChanged()
        showList()
    }

    private fun redo() {
        if (!isOpen) return
        pending.clear()
        pendingDb.clear()
        pendingAug.clear()
        dirty = true
        testOwn = null
        // микрофон может уже слушать (проверка) — новые образцы пишутся им
        recMic = mic?.kind ?: ""
        renderDots()
        stage = REC
        if (mic == null) ensureMic { startMic() }
        say(tr("Говорите…", "Говоріть…", "Speak…"))
    }

    // ------------------------------------------------------------------ микрофон

    private fun toggleRec() {
        if (!isOpen || editId == null) return
        if (mic != null) { stopMic(); say(""); return }
        stage = if (pending.size >= 3) TEST else REC
        if (stage == TEST) ensureTest()
        startMic()
        say(if (stage == TEST) tr("Скажите ещё раз — проверка", "Скажіть ще раз — перевірка", "Say it once more — test")
            else tr("Говорите…", "Говоріть…", "Speak…"))
    }

    private fun startMic() {
        if (mic != null || !isOpen) return
        headsetNow = MicReader.headsetInput(act) != null
        vad = Sensitivity.vad(prefs.voiceSens, headset = headsetNow)
        val r = MicReader(act, { buf, n ->
            val d = deafReq
            if (d > 0) { deafReq = 0; vad.deaf(d) }
            vad.feed(buf, n) { w ->
                val (a, b) = mfcc.trim(w.pcm)
                val p = Pitch.analyze(w.pcm, a, b)
                val f = mfcc.features(w.pcm, noise = w.noise)
                // запись образца: сразу примерить его к шуму и расстоянию (тот же Vad, что во вкладке)
                val st = stage
                val aug = if (st == REC && VoiceGate.voice(p)) Augment.features(mfcc, w.pcm, augSeed++) { Sensitivity.vad(prefs.voiceSens, headsetNow) }
                    else emptyList()
                // проверка — сравнение со всеми командами (до сотен сравнений): здесь, не в окне
                val o = testOwn
                val r = if (st == TEST && o != null) o.hear(f, p, android.os.SystemClock.uptimeMillis()) else null
                main.post { if (mic != null) heard(f, p, aug, r) }
            }
        }, { main.post { stopMic(); say(tr("Микрофон занят или недоступен", "Мікрофон зайнятий або недоступний", "The microphone is busy or unavailable"), C.BAD) } })
        if (!r.start()) { say(tr("Микрофон занят или недоступен", "Мікрофон зайнятий або недоступний", "The microphone is busy or unavailable"), C.BAD); return }
        mic = r
        if (stage == REC) {
            // начатое другим микрофоном (гарнитуру вставили или вынули) не смешивать: громкость и звук другие
            if (pending.isNotEmpty() && recMic.isNotEmpty() && r.kind.isNotEmpty() && r.kind != recMic) {
                pending.clear(); pendingDb.clear(); pendingAug.clear(); dirty = true; testOwn = null; renderDots()
            }
            recMic = r.kind
        }
        micBtn?.background = Ui.pressable(Ui.rounded(C.OK, 32f, act))
    }

    private fun stopMic() {
        mic?.stop()
        mic = null
        micBtn?.background = Ui.pressable(Ui.rounded(C.ACCENT, 32f, act))
    }

    private fun others(): List<Template> = store.templates().filter { it.id != editId }

    @Volatile private var headsetNow = false
    private var augSeed = 1

    /** Проверка — как во вкладке (OwnVoice без учёбы), по образцам, которые сейчас в окне. */
    private fun ensureTest(): OwnVoice {
        testOwn?.let { return it }
        val id = editId ?: ""
        val db = if (pendingDb.size == pending.size) VoiceGate.level(pendingDb) else Float.NaN
        return OwnVoice(others() + Template(id, ArrayList(pending), db, ArrayList(pendingAug)), prefs.voiceSens,
            tune = OwnVoice.Tune(learn = false)).also { testOwn = it }
    }

    private fun heard(f: Array<FloatArray>, p: Pitch.Info, aug: List<Array<FloatArray>>, tested: OwnVoice.Result?) {
        val id = editId ?: return
        if (f.isEmpty()) return
        // стук, щелчок, шипение — не образец и не проверка
        if (!VoiceGate.voice(p)) {
            vibrate(60)
            say(tr("Не похоже на голос — скажите слово ещё раз", "Не схоже на голос — скажіть слово ще раз", "That didn't sound like a voice — say the word again"), C.WARN)
            return
        }
        when (stage) {
            REC -> {
                if (!Matcher.sampleFits(f, pending)) {
                    vibrate(60)
                    say(tr("Не похоже на прежние — скажите ещё раз", "Не схоже на попередні — скажіть ще раз", "Doesn't match the others — say it again"), C.WARN)
                    return
                }
                pending.add(f)
                pendingAug.addAll(aug)
                dirty = true
                testOwn = null
                // громкость старых образцов неизвестна — новая не смешивается с ними
                if (pendingDb.size == pending.size - 1) pendingDb.add(p.db)
                vibrate(15)
                renderDots()
                deafReq = 150
                if (pending.size < 3) { say(tr("Говорите…", "Говоріть…", "Speak…")); return }
                stage = TEST
                ensureTest()
                val clash = Matcher.clash(Template(id, ArrayList(pending)), others())
                val w = clash?.let { store.cmd(it)?.word }
                if (w != null) say(trf("Похоже на «{0}» — лучше другое слово", "Схоже на «{0}» — краще інше слово", "Sounds like “{0}” — better pick another word", w), C.WARN)
                else say(tr("Скажите ещё раз — проверка", "Скажіть ще раз — перевірка", "Say it once more — test"))
            }
            TEST -> {
                val r = tested ?: ensureTest().hear(f, p, android.os.SystemClock.uptimeMillis())
                val got = r.id
                when {
                    got == id && r.why == OwnVoice.Why.REPEAT -> { vibrate(15); say("✓ " + tr("Узнал со второго раза — так будет и во вкладке",
                        "Впізнав з другого разу — так буде й у вкладці", "Recognized on the second try — the tab works the same way"), C.OK) }
                    got == id -> { vibrate(15); say("✓ " + tr("Узнал", "Впізнав", "Recognized"), C.OK) }
                    got != null -> { vibrate(60); say(trf("Похоже на «{0}» — лучше другое слово", "Схоже на «{0}» — краще інше слово", "Sounds like “{0}” — better pick another word", store.cmd(got)?.word ?: ""), C.WARN) }
                    r.why == OwnVoice.Why.QUIET -> {
                        vibrate(60)
                        say(tr("Узнал, но тихо — говорите так же громко, как при записи", "Впізнав, але тихо — говоріть так само голосно, як під час запису",
                            "Recognized, but too quiet — speak as loudly as when recording"), C.WARN)
                    }
                    r.why == OwnVoice.Why.NEAR -> { vibrate(30); say(tr("Почти — скажите ещё раз", "Майже — скажіть ще раз", "Almost — say it again"), C.WARN) }
                    r.why == OwnVoice.Why.CLOSE_SECOND -> { vibrate(60); say(tr("Не уверен — похоже и на другую команду", "Не впевнений — схоже й на іншу команду",
                        "Not sure — it also sounds like another command"), C.WARN) }
                    else -> { vibrate(60); say(tr("Не узнал — нажмите «Повторить» и запишите заново", "Не впізнав — натисніть «Повторити» і запишіть заново", "Not recognized — tap Redo and record again"), C.WARN) }
                }
                deafReq = 150
            }
        }
    }

    companion object {
        private const val IDLE = 0
        private const val REC = 1
        private const val TEST = 2
    }
}
