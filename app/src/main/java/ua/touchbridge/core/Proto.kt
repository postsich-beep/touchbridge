package ua.touchbridge.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayInputStream

/**
 * Протокол TouchBridge. Кадр: [u8 тип][данные]. До рукопожатия кадры идут открыто, после — каждый
 * кадр шифруется (см. Crypto). Числа — big-endian, строки — UTF-8 с длиной u32.
 */
object P {
    const val MAGIC = 0x54425231 // "TBR1"
    const val VERSION = 1
    const val ROLE_PAD = 1
    const val ROLE_SCREEN = 2

    // рукопожатие (открыто)
    const val HELLO = 0x01

    // тач-панель → экран
    const val AUTH = 0x02
    const val PAIR_REQ = 0x03
    const val PAIR_CODE = 0x04
    /** Сопряжение 1.2 (SPEKE): bytes — число пульта g^x. */
    const val PAIR_SPEKE_A = 0x05
    /** Сопряжение 1.2: bytes — подтверждение пульта (знает K). */
    const val PAIR_SPEKE_C = 0x06
    const val MOVE = 0x10
    const val CLICK = 0x11
    const val LONG_PRESS = 0x12
    const val DRAG = 0x13
    const val SCROLL = 0x14
    const val PINCH = 0x15
    const val ACTION = 0x16
    const val TAP_AT = 0x17
    const val TOUCH_ABS = 0x18
    /** Поставить курсор в точку экрана (доли 0..1), ничего не нажимая. */
    const val POINT = 0x19
    /**
     * Мазок двумя пальцами (1.1+): u8 ось (0 — вертикаль, 1 — горизонталь), f32 путь в dp экрана со знаком
     * движения пальцев, u16 длительность мс, [f32 nx, f32 ny — где пальцы, если прокрутка «под пальцами»].
     */
    const val FLICK = 0x1A
    const val TEXT_INSERT = 0x20
    const val FIELD_SET = 0x21
    const val FIELD_GET = 0x22
    const val FIELD_WATCH = 0x23
    const val TEXT_DELETE = 0x24
    const val TEXT_UNDO = 0x25
    const val IME_ENTER = 0x26
    /** Пульт сменил режим (1.1+): str значок режима — экран показывает его на секунду. */
    const val BADGE = 0x27
    const val APPS_GET = 0x30
    const val APP_LAUNCH = 0x31
    const val APP_OPEN_NAME = 0x32
    const val PREVIEW_CTL = 0x40
    const val PING = 0x50
    const val PONG = 0x51
    const val BYE = 0x5F
    /** Причина BYE (1.1.10; пустой BYE — старая версия, как «перезапуск»): отключили на экране — не возвращаться. */
    const val BYE_USER = 0
    /** К экрану подключился другой пульт — не отбивать его обратно. */
    const val BYE_REPLACED = 1
    /** Служба экрана перезапускается — переподключиться. */
    const val BYE_RESTART = 2

    // экран → тач-панель
    const val WELCOME = 0x81
    const val PAIR_SHOWN = 0x82
    const val PAIR_RESULT = 0x83
    const val AUTH_RESULT = 0x84
    const val STATUS = 0x85
    const val FIELD_STATE = 0x86
    const val APPS = 0x87
    const val APP_ICON = 0x88
    const val PREVIEW_FRAME = 0x89
    const val CURSOR = 0x8A
    const val TOAST = 0x8B
    /** Сопряжение 1.2: bytes — число экрана g^y. */
    const val PAIR_SPEKE_B = 0x8C

    // служебный: части большого кадра
    const val CHUNK = 0x7E

    // фазы потоков (DRAG, SCROLL, TOUCH_ABS)
    const val PH_DOWN = 0
    const val PH_MOVE = 1
    const val PH_UP = 2
    /** Касание отменено (не нажатие): приложение на экране получает «отмену», а не «отпустили». */
    const val PH_CANCEL = 3

    // флаги возможностей экрана (WELCOME.caps)
    const val CAP_GESTURES = 1        // Android 7+: тапы и свайпы
    const val CAP_STREAM = 2          // Android 8+: прокрутка вслед за пальцами
    const val CAP_LOCK = 4            // Android 9+: выключение экрана
    const val CAP_SCREENSHOT = 8      // Android 11+: мини-экран
    const val CAP_IME_ENTER = 16      // Android 11+: Enter в поле ввода
    const val CAP_POINT = 32          // версия 1.0.5+: режим «Палец» (POINT, «призрак пальца»)
    const val CAP_FLICK = 64          // версия 1.1+: мазок двумя пальцами (FLICK), время движения в потоках
}

/** Запись данных кадра. */
class Out {
    private val bytes = ByteArrayOutputStream(64)
    private val d = DataOutputStream(bytes)
    fun u8(v: Int) = apply { d.writeByte(v) }
    fun u16(v: Int) = apply { d.writeShort(v) }
    fun i32(v: Int) = apply { d.writeInt(v) }
    fun i64(v: Long) = apply { d.writeLong(v) }
    fun f32(v: Float) = apply { d.writeFloat(v) }
    fun bool(v: Boolean) = apply { d.writeByte(if (v) 1 else 0) }
    fun bytes(v: ByteArray) = apply { d.writeInt(v.size); d.write(v) }
    fun raw(v: ByteArray) = apply { d.write(v) }
    fun str(v: String) = bytes(v.toByteArray(Charsets.UTF_8))
    fun done(): ByteArray { d.flush(); return bytes.toByteArray() }
}

/** Чтение данных кадра. Ошибка формата — исключение, соединение закрывается. */
class In(data: ByteArray) {
    private val d = DataInputStream(ByteArrayInputStream(data))
    fun u8(): Int = d.readUnsignedByte()
    fun u16(): Int = d.readUnsignedShort()
    fun i32(): Int = d.readInt()
    fun i64(): Long = d.readLong()
    fun f32(): Float = d.readFloat()
    fun bool(): Boolean = d.readUnsignedByte() != 0
    fun bytes(max: Int = 8 shl 20): ByteArray {
        val n = d.readInt()
        if (n < 0 || n > max) throw java.io.IOException("bad length $n")
        val b = ByteArray(n)
        d.readFully(b)
        return b
    }
    fun raw(n: Int): ByteArray { val b = ByteArray(n); d.readFully(b); return b }
    fun str(max: Int = 1 shl 20): String = String(bytes(max), Charsets.UTF_8)
    fun has(): Boolean = d.available() > 0
}

/** Первое сообщение обеих сторон: кто я, версия, одноразовый открытый ключ. */
class Hello(
    val role: Int,
    val id: ByteArray,
    val name: String,
    val appVersion: Int,
    val sdk: Int,
    val pubKey: ByteArray,
    val version: Int = P.VERSION,
) {
    fun encode(): ByteArray = Out().i32(P.MAGIC).u8(version).u8(role).raw(id).str(name)
        .i32(appVersion).i32(sdk).bytes(pubKey).done()

    companion object {
        fun decode(b: ByteArray): Hello {
            val r = In(b)
            if (r.i32() != P.MAGIC) throw java.io.IOException("not TouchBridge")
            val ver = r.u8()
            val role = r.u8()
            val id = r.raw(16)
            val name = r.str(256)
            val app = r.i32()
            val sdk = r.i32()
            val pub = r.bytes(512)
            return Hello(role, id, name, app, sdk, pub, ver)
        }
    }
}

/** Сведения об экране после входа. */
class Welcome(val width: Int, val height: Int, val density: Float, val sdk: Int, val caps: Int, val name: String) {
    fun encode(): ByteArray = Out().i32(width).i32(height).f32(density).i32(sdk).i32(caps).str(name).done()

    companion object {
        fun decode(b: ByteArray): Welcome {
            val r = In(b)
            return Welcome(r.i32(), r.i32(), r.f32(), r.i32(), r.i32(), r.str(256))
        }
    }
}

/** Состояние экрана: батарея, экран, звук. */
/** hold — включено «×2»: виртуальный палец держится у края экрана (версия 1.0.6+). */
/** dim (1.1.11) — экран сделан максимально тусклым кнопкой с пульта; старые версии поле не шлют/не читают. */
class Status(val battery: Int, val charging: Boolean, val screenOn: Boolean, val muted: Boolean, val volume: Int, val hold: Boolean = false, val dim: Boolean = false) {
    fun encode(): ByteArray = Out().u8(battery).bool(charging).bool(screenOn).bool(muted).u8(volume).bool(hold).bool(dim).done()

    companion object {
        fun decode(b: ByteArray): Status {
            val r = In(b)
            return Status(r.u8(), r.bool(), r.bool(), r.bool(), r.u8(), r.has() && r.bool(), r.has() && r.bool())
        }
    }
}

/** Поле ввода на экране: есть ли оно, текст, выделение, подсказка. */
class Field(val present: Boolean, val text: String, val selStart: Int, val selEnd: Int, val hint: String) {
    fun encode(): ByteArray = Out().bool(present).str(text).i32(selStart).i32(selEnd).str(hint).done()

    companion object {
        val NONE = Field(false, "", 0, 0, "")
        fun decode(b: ByteArray): Field {
            val r = In(b)
            return Field(r.bool(), r.str(), r.i32(), r.i32(), r.str())
        }
    }
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun String.unhex(): ByteArray {
    val s = trim()
    if (s.length % 2 != 0) return ByteArray(0)
    return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

/** Флаги TOUCH_ABS (байт после координат): «призрак пальца» и (1.8.1) касание «Ленты» — пауза, ×2. Старые экраны читают только бит GHOST. */
object TouchFlag {
    const val GHOST = 1
    const val FEED = 2
}
