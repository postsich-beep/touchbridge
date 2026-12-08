package ua.touchbridge.voice

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Голосовая команда вкладки ④ (1.9): id (стандартная — из [StdWords.IDS], своя — «c1»…«c8»), слово, как его
 * показывать и (для своей без записи) узнавать по распознанному тексту, и действие — id из списка действий
 * пульта (Act.id: «swipe_up», «back»…).
 */
class VoiceCmd(val id: String, val word: String, val act: String) {
    val std: Boolean get() = id in StdWords.IDS
    fun with(word: String = this.word, act: String = this.act) = VoiceCmd(id, word, act)
    override fun equals(other: Any?) = other is VoiceCmd && other.id == id && other.word == word && other.act == act
    override fun hashCode() = (id.hashCode() * 31 + word.hashCode()) * 31 + act.hashCode()
    override fun toString() = "$id:$word→$act"
}

/** Список команд и образцы голоса: хранение. Чистая логика без Android — проверяется тестами. */
object VoiceCmds {
    /** Своих команд — не больше. */
    const val MAX_CUSTOM = 8
    /** Длина своего слова. */
    const val MAX_WORD = 32

    /** Действие стандартной команды по умолчанию: «вниз» — следующее видео (лента едет вверх), «ввод» — тап в центр (пауза). */
    fun defaultAct(id: String): String = when (id) {
        StdWords.DOWN -> "swipe_up"
        StdWords.UP -> "swipe_down"
        StdWords.LEFT -> "swipe_left"
        StdWords.RIGHT -> "swipe_right"
        StdWords.OK -> "tap_center"
        StdWords.BACK -> "back"
        else -> "none"
    }

    /** Слово без переводов строк и табуляций, обрезанное. */
    fun cleanWord(w: String): String = w.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(MAX_WORD)

    /** Строки «id<TAB>слово<TAB>действие». Битые строки и лишние свои команды пропускаются. */
    fun parse(s: String): List<VoiceCmd> {
        val out = ArrayList<VoiceCmd>()
        val seen = HashSet<String>()
        var custom = 0
        for (line in s.split('\n')) {
            val p = line.split('\t')
            if (p.size < 3) continue
            val id = p[0].trim()
            if (id.isEmpty() || !seen.add(id)) continue
            val std = id in StdWords.IDS
            if (!std && !Regex("c[1-9][0-9]?").matches(id)) continue
            if (!std && ++custom > MAX_CUSTOM) continue
            out.add(VoiceCmd(id, cleanWord(p[1]), p[2].trim().ifEmpty { defaultAct(id) }))
        }
        return out
    }

    fun format(list: List<VoiceCmd>): String = list.joinToString("\n") { "${it.id}\t${cleanWord(it.word)}\t${it.act}" }

    /**
     * Полный список: сначала все стандартные по порядку (действие — сохранённое или по умолчанию, слово — из
     * defaultWord), потом свои.
     */
    fun complete(saved: List<VoiceCmd>, defaultWord: (String) -> String): List<VoiceCmd> {
        val byId = saved.associateBy { it.id }
        // слово стандартной команды — всегда на текущем языке приложения (сменили язык — сменилось и слово)
        val std = StdWords.IDS.map { id -> VoiceCmd(id, defaultWord(id), byId[id]?.act ?: defaultAct(id)) }
        return std + saved.filter { !it.std }.take(MAX_CUSTOM)
    }

    /** id новой своей команды; null — уже [MAX_CUSTOM]. */
    fun newId(list: List<VoiceCmd>): String? {
        if (list.count { !it.std } >= MAX_CUSTOM) return null
        val used = list.map { it.id }.toSet()
        for (n in 1..MAX_CUSTOM * 2) if ("c$n" !in used) return "c$n"
        return null
    }

    private const val MAGIC = 0x54425631 // "TBV1"

    /** Образцы голоса одной команды → байты (с версией признаков). */
    fun encode(samples: List<Array<FloatArray>>, version: Int = Mfcc.VERSION): ByteArray {
        val bo = ByteArrayOutputStream()
        DataOutputStream(bo).use { o ->
            o.writeInt(MAGIC)
            o.writeInt(version)
            o.writeInt(samples.size)
            for (s in samples) {
                o.writeInt(s.size)
                o.writeInt(if (s.isEmpty()) 0 else s[0].size)
                for (f in s) for (v in f) o.writeFloat(v)
            }
        }
        return bo.toByteArray()
    }

    /** Байты → образцы; null — файл битый или записан старой версией признаков (тогда записать заново). */
    fun decode(b: ByteArray, version: Int = Mfcc.VERSION): List<Array<FloatArray>>? = try {
        DataInputStream(ByteArrayInputStream(b)).use { i ->
            if (i.readInt() != MAGIC || i.readInt() != version) return null
            val n = i.readInt()
            if (n !in 0..16) return null
            List(n) {
                val frames = i.readInt()
                val dim = i.readInt()
                if (frames !in 1..1000 || dim != Mfcc.DIM) return null
                Array(frames) { FloatArray(dim) { i.readFloat() } }
            }
        }
    } catch (_: Exception) { null }
}
