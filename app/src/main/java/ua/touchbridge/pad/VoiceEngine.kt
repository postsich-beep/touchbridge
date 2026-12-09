package ua.touchbridge.pad

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import ua.touchbridge.core.Events
import ua.touchbridge.core.L
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.voice.Matcher
import ua.touchbridge.voice.Augment
import ua.touchbridge.voice.Mfcc
import ua.touchbridge.voice.OwnVoice
import ua.touchbridge.voice.Pitch
import ua.touchbridge.voice.Sensitivity
import ua.touchbridge.voice.StdWords
import ua.touchbridge.voice.Template
import ua.touchbridge.voice.Vad
import ua.touchbridge.voice.VoiceCmd
import ua.touchbridge.voice.VoiceCmds
import ua.touchbridge.voice.VoiceGate
import java.io.File

/**
 * Команды вкладки ④ «Голос» и образцы голоса (1.9). Список — в настройках (VoiceCmds), образцы — файлами
 * в noBackupFilesDir/voice: только на этом телефоне, в резервную копию Google не попадают.
 */
class VoiceStore(ctx: Context, private val prefs: Prefs) {
    private val dir = File(ctx.noBackupFilesDir, "voice")
    private val cache = HashMap<String, List<Array<FloatArray>>>()

    var cmds: List<VoiceCmd>
        get() = VoiceCmds.complete(VoiceCmds.parse(prefs.voiceCmds), ::defaultWord)
        set(v) { prefs.voiceCmds = VoiceCmds.format(v) }

    fun cmd(id: String): VoiceCmd? = cmds.firstOrNull { it.id == id }

    fun put(c: VoiceCmd) {
        val l = cmds.toMutableList()
        val i = l.indexOfFirst { it.id == c.id }
        if (i >= 0) l[i] = c else l.add(c)
        cmds = l
    }

    /** Убрать свою команду (стандартную — вернуть как было: своё слово и образцы стираются). */
    fun remove(id: String) {
        setSamples(id, emptyList(), "", Float.NaN)
        cmds = if (id in StdWords.IDS) cmds.map { if (it.id == id) VoiceCmd(id, defaultWord(id), VoiceCmds.defaultAct(id)) else it }
        else cmds.filter { it.id != id }
    }

    private fun file(id: String) = File(dir, "$id.bin")

    fun samples(id: String): List<Array<FloatArray>> = cache.getOrPut(id) {
        val f = file(id)
        if (!f.exists()) emptyList() else VoiceCmds.decode(try { f.readBytes() } catch (_: Exception) { ByteArray(0) }) ?: emptyList()
    }

    /**
     * mic — каким микрофоном записано (MicReader.kind): другим микрофоном образцы узнаются хуже;
     * db — громкость голоса при записи (VoiceGate.level), NaN — неизвестна.
     */
    fun setSamples(id: String, s: List<Array<FloatArray>>, mic: String, db: Float, aug: List<Array<FloatArray>> = emptyList()) {
        cache[id] = s
        augCache[id] = aug
        try {
            // записали заново — выученное в работе больше не про этот голос
            learnFile(id).delete(); learnLvlFile(id).delete()
            if (s.isEmpty()) { file(id).delete(); micFile(id).delete(); lvlFile(id).delete(); augFile(id).delete(); verFile(id).delete() }
            else {
                dir.mkdirs(); file(id).writeBytes(VoiceCmds.encode(s))
                verFile(id).writeText("2")
                if (aug.isNotEmpty()) augFile(id).writeBytes(VoiceCmds.encode(aug)) else augFile(id).delete()
                if (mic.isNotEmpty()) micFile(id).writeText(mic) else micFile(id).delete()
                if (!db.isNaN()) lvlFile(id).writeText(String.format(java.util.Locale.US, "%.1f", db)) else lvlFile(id).delete()
            }
        } catch (_: Exception) {}
    }

    private fun micFile(id: String) = File(dir, "$id.mic")
    private fun lvlFile(id: String) = File(dir, "$id.lvl")
    private fun augFile(id: String) = File(dir, "$id.aug")
    /** Метка: образцы записаны этой версией (с громкостью и примеркой) — не просить записать заново. */
    private fun verFile(id: String) = File(dir, "$id.v2")
    private fun learnFile(id: String) = File(dir, "$id.learn")
    private fun learnLvlFile(id: String) = File(dir, "$id.learn.lvl")
    private val augCache = HashMap<String, List<Array<FloatArray>>>()

    /** Копии образцов в шуме и «в комнате» (Augment), сделанные при записи. */
    fun augOf(id: String): List<Array<FloatArray>> = augCache.getOrPut(id) {
        val f = augFile(id)
        if (!f.exists()) emptyList() else VoiceCmds.decode(try { f.readBytes() } catch (_: Exception) { ByteArray(0) }) ?: emptyList()
    }

    /** Выученное в работе (OwnVoice): признаки и громкость. */
    fun learnedOf(id: String): List<OwnVoice.Learned> = try {
        val f = learnFile(id)
        val fs = if (!f.exists()) null else VoiceCmds.decode(f.readBytes())
        if (fs.isNullOrEmpty()) emptyList() else {
            val dbs = learnLvlFile(id).takeIf { it.exists() }?.readText()?.split(',')?.map { it.trim().toFloatOrNull() ?: Float.NaN } ?: emptyList()
            fs.mapIndexed { i, x -> OwnVoice.Learned(x, dbs.getOrElse(i) { Float.NaN }) }
        }
    } catch (_: Exception) { emptyList() }

    /** Сохранить выученное (вызывается с потока микрофона: только файлы). */
    fun setLearned(id: String, l: List<OwnVoice.Learned>) {
        try {
            if (l.isEmpty()) { learnFile(id).delete(); learnLvlFile(id).delete(); return }
            dir.mkdirs()
            learnFile(id).writeBytes(VoiceCmds.encode(l.map { it.f }))
            learnLvlFile(id).writeText(l.joinToString(",") { String.format(java.util.Locale.US, "%.1f", it.db) })
        } catch (_: Exception) {}
    }

    /** Громкость голоса при записи образцов команды, дБ (NaN — образцы записаны до 08.12 или без неё). */
    fun levelOf(id: String): Float = try { lvlFile(id).takeIf { it.exists() }?.readText()?.trim()?.toFloatOrNull() ?: Float.NaN } catch (_: Exception) { Float.NaN }

    /** Голос записан прежней версией (без громкости и примерки к шуму, нет метки .v2) — лучше записать заново. */
    fun oldSamples(id: String): Boolean = samples(id).isNotEmpty() && !verFile(id).exists()

    /** Каким микрофоном записаны образцы команды (пусто — неизвестно). */
    fun micOf(id: String): String = try { micFile(id).takeIf { it.exists() }?.readText()?.trim() ?: "" } catch (_: Exception) { "" }

    /** Записан ли голос хоть для одной команды — тогда слушает своё распознавание (только записанные слова). */
    fun hasSamples(): Boolean = cmds.any { samples(it.id).isNotEmpty() }

    fun templates(): List<Template> = cmds.mapNotNull { c -> samples(c.id).takeIf { it.isNotEmpty() }?.let { Template(c.id, it, levelOf(c.id), augOf(c.id)) } }

    companion object {
        /** Слово стандартной команды на языке приложения (у StdWords — все 17 языков). */
        fun defaultWord(id: String): String = StdWords.word(id, L.lang)
    }
}

/**
 * Микрофон 16 кГц на своём потоке (1.9): куски по 40 мс отдаются в onChunk (на этом же потоке).
 * Источник VOICE_RECOGNITION — без «улучшений» звонка, которые портят слова.
 */
class MicReader(private val ctx: Context?, private val onChunk: (ShortArray, Int) -> Unit, private val onFail: () -> Unit) {
    @Volatile private var running = false
    private var thread: Thread? = null
    val active: Boolean get() = running
    /** Каким микрофоном слушаем: MIC_HEADSET, MIC_BUILTIN, MIC_BT или пусто (неизвестно). */
    @Volatile var kind: String = ""
        private set

    /** Начать; false — микрофон не открылся (занят другим приложением, нет разрешения). */
    @SuppressLint("MissingPermission") // разрешение проверяет пульт перед запуском
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(Mfcc.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Mfcc.SR, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, Mfcc.SR))
        } catch (_: Exception) { return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        // гарнитура вставлена — слушать её микрофон (он у рта), а не телефона
        if (Build.VERSION.SDK_INT >= 23) headsetInput(ctx)?.let { try { rec.preferredDevice = it } catch (_: Exception) {} }
        try { rec.startRecording() } catch (_: Exception) { rec.release(); return false }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); return false }
        kind = if (Build.VERSION.SDK_INT >= 24) kindOf(rec.routedDevice?.type) else if (headsetInput(ctx) != null) MIC_HEADSET else ""
        Events.log("voice", "mic", "kind" to kind.ifEmpty { "?" })
        running = true
        thread = Thread({
            val buf = ShortArray(CHUNK)
            var failed = false
            while (running) {
                val n = try { rec.read(buf, 0, buf.size) } catch (_: Exception) { -1 }
                if (n < 0) { failed = true; break }
                // ошибка в разборе звука не должна ронять приложение: кусок пропускается
                if (n > 0) try { onChunk(buf, n) } catch (e: Exception) { Events.log("voice", "chunk error", "e" to e.javaClass.simpleName) }
            }
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            if (failed && running) { running = false; onFail() }
        }, "tb-mic").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.let { try { it.join(400) } catch (_: Exception) {} }
        thread = null
    }

    companion object {
        /** 40 мс. */
        const val CHUNK = 640
        const val MIC_HEADSET = "headset"
        const val MIC_BUILTIN = "builtin"
        const val MIC_BT = "bt"

        fun kindOf(type: Int?): String = when (type) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_WIRED_HEADSET -> MIC_HEADSET
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> MIC_BUILTIN
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> MIC_BT
            null -> ""
            else -> "other"
        }

        /** Микрофон проводной или USB-C гарнитуры, если вставлена. */
        fun headsetInput(ctx: Context?): AudioDeviceInfo? {
            if (ctx == null || Build.VERSION.SDK_INT < 23) return null
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
            return try {
                am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { kindOf(it.type) == MIC_HEADSET }
            } catch (_: Exception) { null }
        }
    }
}

/**
 * Голосовое управление вкладки ④ (1.9). Два способа слушать, по одному за раз (микрофон на Android 10+
 * отдаётся одному приложению — второе получает тишину):
 *  - свои образцы (записан голос хоть одной команды) — микрофон напрямую, без интернета и без щелчков;
 *    узнаёт только записанные слова, голос хозяина — как фильтр от разговоров рядом;
 *  - иначе — распознавание речи телефона (Google) по кругу: стандартные слова и свои слова, набранные текстом.
 *    Щелчок при каждом перезапуске глушится (звук медиа на время прослушивания выключен).
 * Слушает, только пока вкладка открыта и экран пульта включён (в том числе скрытый 👁), — без службы
 * на переднем плане. Пока палец на панели, услышанное не выполняется.
 */
class VoiceEngine(private val ctx: Context, private val prefs: Prefs, val store: VoiceStore, private val cb: Callback) {
    interface Callback {
        fun onVoiceState(state: Int, note: String)
        /** 0..1 — громкость для кольца вокруг микрофона. */
        fun onVoiceLevel(level: Float)
        fun onVoiceCommand(cmd: VoiceCmd)
        /** Слово услышано, но это не команда (text — что распознано, если распознавание текстом). */
        fun onVoiceMiss(text: String?)
    }

    private val main = Handler(Looper.getMainLooper())
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    var running = false
        private set
    /** Своё распознавание по образцам (true) или распознавание телефона (false). */
    var ownWords = false
        private set

    // ---- свои образцы
    private var mic: MicReader? = null
    /**
     * Всё, чем слушает один запуск своего голоса: поток микрофона прошлого запуска (если не успел остановиться)
     * не трогает Vad, Mfcc и OwnVoice нового.
     */
    private class OwnSession(val vad: Vad) {
        val mfcc = Mfcc()
        @Volatile var own: OwnVoice? = null
    }
    /** Решение по словам своего голоса (создаётся при запуске, живёт на потоке микрофона). */
    /** Команды, чьи образцы записаны другим микрофоном: их громкость не сравнивается (у микрофонов она разная). */
    @Volatile private var otherMic: Set<String> = emptySet()
    /** Каким микрофоном слушаем (своё распознавание) — для строки «Слушаю (гарнитура)». */
    val micKind: String get() = mic?.kind ?: if (MicReader.headsetInput(ctx) != null) MicReader.MIC_HEADSET else ""
    @Volatile private var templates: List<Template> = emptyList()
    @Volatile private var deafReq = 0
    private var levelAt = 0L

    // ---- распознавание телефона
    private var rec: SpeechRecognizer? = null
    private var fired = 0
    /** Во фразе прозвучало не только команды — это разговор: до конца фразы ничего не выполнять. */
    private var talk = false
    private var pendingIds: List<String> = emptyList()
    /** Для каких команд уже ждём STABLE_MS — повтор той же части результата ожидание не продлевает. */
    private var waitingFor: List<String>? = null
    private val stable = Runnable { waitingFor = null; firePending() }
    private var fails = 0
    private var restartPending: Runnable? = null

    fun start() {
        if (running) return
        running = true
        ownWords = store.hasSamples()
        if (ownWords) startOwn() else startPhone()
    }

    fun stop() {
        if (!running) return
        running = false
        mic?.stop(); mic = null
        restartPending?.let { main.removeCallbacks(it) }; restartPending = null
        main.removeCallbacks(stable)
        rec?.let { try { it.cancel() } catch (_: Exception) {}; try { it.destroy() } catch (_: Exception) {} }
        rec = null
        unmute()
        cb.onVoiceState(STATE_OFF, "")
    }

    /** Команды или образцы поменялись — слушать заново. */
    fun reload() { if (running) { stop(); start() } }

    /** Не слышать ms миллисекунд (своя вибрация после команды). */
    fun deaf(ms: Int) { deafReq = ms }

    private fun fire(id: String, how: String) {
        val c = store.cmd(id) ?: return
        Events.log("voice", "cmd", "id" to id, "how" to how)
        cb.onVoiceCommand(c)
    }

    // ------------------------------------------------------------------ свои образцы

    private fun startOwn() {
        val ts = store.templates()
        templates = ts
        // MicReader сам выберет микрофон гарнитуры, если она вставлена: он тише — слово выделяется чувствительнее
        val ses = OwnSession(Sensitivity.vad(prefs.voiceSens, headset = MicReader.headsetInput(ctx) != null))
        val m = MicReader(ctx, { buf, n -> onPcm(ses, buf, n) }, { main.post { if (running) { stop(); cb.onVoiceState(STATE_ERROR, micError()) } } })
        mic = m
        if (!m.start()) {
            mic = null
            running = false
            cb.onVoiceState(STATE_ERROR, micError())
            return
        }
        // образцы записаны другим микрофоном (телефона, а сейчас гарнитура, или наоборот) — узнаются хуже
        otherMic = if (m.kind.isEmpty()) emptySet() else ts.filter { store.micOf(it.id).let { k -> k.isNotEmpty() && k != m.kind } }.map { it.id }.toSet()
        val learned = ts.associate { it.id to store.learnedOf(it.id) }
        ses.own = OwnVoice(ts, prefs.voiceSens, otherMic, learned)
        val old = ts.count { store.oldSamples(it.id) }
        Events.log("voice", "own", "cmds" to ts.size, "sens" to prefs.voiceSens, "old" to old, "learned" to learned.values.sumOf { it.size },
            "aug" to ts.sumOf { it.learned.size })
        when {
            otherMic.isNotEmpty() -> cb.onVoiceState(STATE_WARN, tr("Образцы записаны другим микрофоном — запишите заново этим",
                "Зразки записано іншим мікрофоном — запишіть заново цим", "Samples were recorded with another mic — record them again with this one"))
            old > 0 -> cb.onVoiceState(STATE_WARN, tr("Запишите голос заново — пульт примерит его к шуму и будет узнавать лучше",
                "Запишіть голос заново — пульт приміряє його до шуму й упізнаватиме краще", "Record your voice again — the remote will fit it to noise and recognize it better"))
            else -> cb.onVoiceState(STATE_LISTEN, tr("Слушаю", "Слухаю", "Listening"))
        }
    }

    /** Поток микрофона. */
    private fun onPcm(ses: OwnSession, buf: ShortArray, n: Int) {
        val vad = ses.vad
        val d = deafReq
        if (d > 0) { deafReq = 0; vad.deaf(d) }
        vad.feed(buf, n) { w -> onWord(ses, w) }
        val now = SystemClock.uptimeMillis()
        if (now - levelAt >= 60) {
            levelAt = now
            val k = ((vad.levelDb - vad.noiseDb) / 30f).coerceIn(0f, 1f)
            main.post { if (running) cb.onVoiceLevel(k) }
        }
    }

    /** Поток микрофона: решение — OwnVoice (голос ли, похоже ли, «почти» + повтор, учится в работе). */
    private fun onWord(ses: OwnSession, w: Vad.Word) {
        val o = ses.own ?: return
        val mfcc = ses.mfcc
        val (a, b) = mfcc.trim(w.pcm)
        val p = Pitch.analyze(w.pcm, a, b)
        val f = if (VoiceGate.voice(p)) mfcc.features(w.pcm, noise = w.noise) else emptyArray()
        val r = o.hear(f, p, SystemClock.uptimeMillis())
        main.post {
            if (!running) return@post
            val id = r.id
            if (id != null) { fire(id, if (r.why == OwnVoice.Why.REPEAT) "own_repeat" else "own"); return@post }
            Events.log("voice", "miss", "why" to r.why.name, "ms" to w.ms, "p" to p.toString(), "hit" to (r.hit?.toString() ?: ""))
            // «почти» и «не похоже» — показать «?», пусть повторит; стук, далёкий голос — молча
            if (r.why == OwnVoice.Why.NEAR || r.why == OwnVoice.Why.FAR || r.why == OwnVoice.Why.CLOSE_SECOND) cb.onVoiceMiss(null)
        }
        // выученное — в файлы после команды (несколько килобайт), чтобы пульт помнил и после перезапуска
        for (id in r.learnedIds) store.setLearned(id, o.learned(id))
    }

    private fun micError() = tr("Микрофон занят или недоступен", "Мікрофон зайнятий або недоступний", "The microphone is busy or unavailable")

    // ------------------------------------------------------------------ распознавание телефона

    private fun startPhone() {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            running = false
            cb.onVoiceState(STATE_ERROR, tr("Нет службы распознавания речи. Установите или включите приложение Google",
                "Немає служби розпізнавання мовлення. Встановіть або увімкніть застосунок Google",
                "No speech recognition service. Install or enable the Google app"))
            return
        }
        mute()
        fails = 0
        session()
        cb.onVoiceState(STATE_LISTEN, tr("Слушаю", "Слухаю", "Listening"))
    }

    private fun customWords(): List<Pair<String, String>> = store.cmds.filter { !it.std && it.word.isNotBlank() }.map { it.id to it.word } +
        // своё слово у стандартной команды тоже слушать
        store.cmds.filter { it.std && it.word.isNotBlank() && StdWords.find(it.word).firstOrNull() != it.id }.map { it.id to it.word }

    private fun session() {
        restartPending = null
        if (!running) return
        rec?.let { try { it.destroy() } catch (_: Exception) {} }
        val r = try { SpeechRecognizer.createSpeechRecognizer(ctx) } catch (_: Exception) { null }
        if (r == null) { restart(1500); return }
        rec = r
        fired = 0
        talk = false
        pendingIds = emptyList()
        waitingFor = null
        main.removeCallbacks(stable)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { cb.onVoiceLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard(it, false) }
            }
            override fun onResults(b: Bundle?) {
                heard(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: "", true)
                fails = 0
                restart(60)
            }
            override fun onError(error: Int) = failed(error)
        })
        val tag = prefs.voiceLang.let { if (it == "auto" || it.isEmpty()) L.speechTag() else it }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (Build.VERSION.SDK_INT >= 23) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            if (Build.VERSION.SDK_INT >= 33) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,
                ArrayList(StdWords.all + customWords().map { it.second }))
        }
        try { r.startListening(i) } catch (_: Exception) { restart(1000) }
    }

    /**
     * Части результата приходят по мере речи. Строго (08.12: «реагирует на любой звук»): во фразе должны быть
     * только команды — «вниз», «вниз вниз»; «пойдём вниз», «окей, дальше» из телевизора — разговор, ничего не
     * делается до конца фразы. Новая команда выполняется, когда часть результата постояла [STABLE_MS] без
     * лишних слов (или сразу в конце фразы), — разговор, начавшийся со слова-команды, успевает себя выдать.
     */
    private fun heard(text: String, final: Boolean) {
        if (!running) return
        val p = StdWords.parse(text, customWords())
        // разговор — когда в одном результате и команда, и другие слова; неверная первая догадка
        // распознавания («вне» → «вниз») — ещё не разговор. Итог фразы решает сам за себя
        val mixed = p.other > 0 && p.ids.isNotEmpty()
        if (mixed && !talk) Events.log("voice", "miss", "why" to "talk", "text" to text.take(40))
        if (final) {
            main.removeCallbacks(stable); waitingFor = null
            talk = p.other > 0
            // пустой итог (ошибка распознавания) не отменяет уже услышанную чистую команду
            if (p.ids.isNotEmpty() || p.other > 0) pendingIds = if (talk) emptyList() else p.ids
            firePending()
            if (p.ids.isEmpty() && text.isNotBlank()) {
                Events.log("voice", "miss", "text" to text.take(40))
                cb.onVoiceMiss(text)
            }
            return
        }
        if (mixed) talk = true
        if (talk) { main.removeCallbacks(stable); waitingFor = null; pendingIds = emptyList(); return }
        if (p.other > 0) return // одна догадка без команд — ждём следующую
        pendingIds = p.ids
        if (pendingIds.size > fired && pendingIds != waitingFor) {
            main.removeCallbacks(stable)
            waitingFor = pendingIds
            main.postDelayed(stable, STABLE_MS)
        }
    }

    private fun firePending() {
        if (!running || talk) return
        val ids = pendingIds
        while (fired < ids.size) fire(ids[fired++], "phone")
    }

    private fun failed(e: Int) {
        if (!running) return
        // распознавание оборвалось, а чистая команда уже услышана — выполнить, не терять
        main.removeCallbacks(stable); waitingFor = null
        firePending()
        when (e) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { fails = 0; restart(60) }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                stop()
                cb.onVoiceState(STATE_ERROR, tr("Нет доступа к микрофону", "Немає доступу до мікрофона", "No microphone permission"))
            }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                fails++
                cb.onVoiceState(STATE_ERROR, tr("Нет интернета для распознавания. Скачайте офлайн-язык в настройках Google или запишите свой голос",
                    "Немає інтернету для розпізнавання. Завантажте офлайн-мову в налаштуваннях Google або запишіть свій голос",
                    "No internet for recognition. Download the offline language in Google settings or record your own voice"))
                restart(minOf(8000L, 1500L * fails))
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> { fails++; restart(600L + 300L * minOf(fails, 10)) }
            else -> {
                fails++
                // ошибка не проходит (нет языка, микрофон, служба отвалилась) — сказать, а пробовать реже
                if (fails >= 3) cb.onVoiceState(STATE_ERROR, when (e) {
                    ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> tr("Нет интернета для распознавания. Скачайте офлайн-язык в настройках Google или запишите свой голос",
                        "Немає інтернету для розпізнавання. Завантажте офлайн-мову в налаштуваннях Google або запишіть свій голос",
                        "No internet for recognition. Download the offline language in Google settings or record your own voice")
                    SpeechRecognizer.ERROR_AUDIO -> tr("Ошибка микрофона", "Помилка мікрофона", "Microphone error")
                    else -> trf("Ошибка распознавания ({0})", "Помилка розпізнавання ({0})", "Recognition error ({0})", e)
                })
                restart(minOf(8000L, 250L * fails * fails))
            }
        }
    }

    private fun restart(ms: Long) {
        if (!running) return
        restartPending?.let { main.removeCallbacks(it) }
        val r = Runnable {
            if (running && fails == 0) cb.onVoiceState(STATE_LISTEN, tr("Слушаю", "Слухаю", "Listening"))
            session()
        }
        restartPending = r
        main.postDelayed(r, ms)
    }

    /** Звук медиа на пульте — выключить на время прослушивания: перезапуск распознавания щёлкает. */
    private fun mute() {
        val a = am ?: return
        if (prefs.voiceMutedMusic) return
        try {
            // уже выключен самим человеком — не трогать (и потом не включать)
            if (Build.VERSION.SDK_INT >= 23 && a.isStreamMute(AudioManager.STREAM_MUSIC)) return
            if (Build.VERSION.SDK_INT >= 23) a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            else @Suppress("DEPRECATION") a.setStreamMute(AudioManager.STREAM_MUSIC, true)
            prefs.voiceMutedMusic = true
        } catch (_: Exception) {}
    }

    private fun unmute() { unmute(am, prefs) }

    companion object {
        const val STATE_OFF = 0
        const val STATE_LISTEN = 1
        const val STATE_ERROR = 2
        /** Слушаю, но есть что сказать (образцы другим микрофоном). */
        const val STATE_WARN = 3
        /** Сколько часть результата должна простоять без лишних слов, чтобы команда выполнилась. */
        const val STABLE_MS = 250L
        /** SpeechRecognizer.ERROR_LANGUAGE_* (Android 12+): язык не поддерживается / не скачан. */
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13

        /** Вернуть звук медиа (и после падения приложения — при следующем открытии пульта). */
        fun unmute(am: AudioManager?, prefs: Prefs) {
            if (!prefs.voiceMutedMusic) return
            prefs.voiceMutedMusic = false
            val a = am ?: return
            try {
                if (Build.VERSION.SDK_INT >= 23) a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                else @Suppress("DEPRECATION") a.setStreamMute(AudioManager.STREAM_MUSIC, false)
            } catch (_: Exception) {}
        }
    }
}
