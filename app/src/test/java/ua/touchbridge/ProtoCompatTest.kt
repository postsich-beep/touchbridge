package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Field
import ua.touchbridge.core.Hello
import ua.touchbridge.core.In
import ua.touchbridge.core.Out
import ua.touchbridge.core.P
import ua.touchbridge.core.Status
import ua.touchbridge.core.Welcome
import ua.touchbridge.core.hex
import ua.touchbridge.core.unhex
import java.io.IOException

/**
 * Совместимость кадров между версиями: пульт и экран обновляются порознь (и из Play, и с GitHub),
 * поэтому новый код обязан читать старые кадры, а старый — новые. «Золотые» байты фиксируют формат:
 * если тест упал — формат кадра поменялся, и старые версии на той стороне его не поймут.
 */
class ProtoCompatTest {
    // ---- «замороженные» декодеры прошлых версий (по комментариям Proto.kt:176-177)
    /** 1.0.0–1.0.5: пять полей, хвост игнорируется. */
    private fun statusV105(b: ByteArray): List<Any> { val r = In(b); return listOf(r.u8(), r.bool(), r.bool(), r.bool(), r.u8()) }
    /** 1.0.6–1.1.10: + hold, если есть. */
    private fun statusV106(b: ByteArray): List<Any> { val r = In(b); return listOf(r.u8(), r.bool(), r.bool(), r.bool(), r.u8(), r.has() && r.bool()) }
    private fun Status.fields() = listOf(battery, charging, screenOn, muted, volume, hold, dim)

    @Test fun statusGoldenBytes() {
        assertEquals("4d01010028" + "00" + "00", Status(77, true, true, false, 40).encode().hex())
        assertEquals("64000101ff" + "01" + "01", Status(100, false, true, true, 255, hold = true, dim = true).encode().hex())
    }

    /** Старый экран (короткий кадр) → новый пульт: недостающие флаги = false, без исключений. */
    @Test fun statusOldFramesReadByNewCode() {
        val v105 = "4d01010028".unhex()                  // экран 1.0.5
        assertEquals(listOf(77, true, true, false, 40, false, false), Status.decode(v105).fields())
        val v106 = "4d0101002801".unhex()                // экран 1.0.6–1.1.10 с включённым ×2
        assertEquals(listOf(77, true, true, false, 40, true, false), Status.decode(v106).fields())
        // короче пяти полей — это уже не Status: ошибка формата (Link закроет связь), а не тихий мусор
        for (n in 0 until 5) {
            val cut = v105.copyOf(n)
            assertTrue("$n байт", runCatching { Status.decode(cut) }.exceptionOrNull() is IOException)
        }
    }

    /** Новый экран (полный кадр) → старые пульты: их декодеры читают свои поля и не спотыкаются о хвост. */
    @Test fun statusNewFramesReadByOldCode() {
        val now = Status(15, false, false, true, 3, hold = true, dim = true).encode()
        assertEquals(listOf(15, false, false, true, 3), statusV105(now))
        assertEquals(listOf(15, false, false, true, 3, true), statusV106(now))
        // и кадр из будущей версии с ещё одним полем — текущий код читает свои 7 полей
        val future = Out().raw(now).u8(42).i32(7).done()
        assertEquals(Status.decode(now).fields(), Status.decode(future).fields())
    }

    @Test fun welcomeGoldenBytes() {
        val w = Welcome(1080, 2400, 2.75f, 33, P.CAP_GESTURES or P.CAP_STREAM, "Redmi")
        assertEquals("00000438" + "00000960" + "40300000" + "00000021" + "00000003" + "00000005" + "5265646d69", w.encode().hex())
    }

    /**
     * Welcome пока без необязательных полей. Новое поле (например, длина кода сопряжения в 1.2)
     * можно добавить ТОЛЬКО в конец и читать через r.has() — тогда старый пульт просто не увидит его хвост.
     */
    @Test fun welcomeTailFromFutureIsIgnoredAndCutFrameFails() {
        val now = Welcome(720, 1600, 2f, 29, 0x7F, "Тест «экран»").encode()
        val future = Out().raw(now).u8(6).str("extra").done()
        val w = Welcome.decode(future)
        assertEquals(listOf(720, 1600, 2f, 29, 0x7F, "Тест «экран»"), listOf(w.width, w.height, w.density, w.sdk, w.caps, w.name))
        // обрезанный кадр — исключение (связь закроется), а не «ширина 0»
        for (n in listOf(0, 4, 20, now.size - 1)) assertTrue("$n", runCatching { Welcome.decode(now.copyOf(n)) }.isFailure)
        // имя длиннее 256 байт UTF-8 Welcome не принимает: Bluetooth-имя ≤ 248 байт, укладывается
        val longName = "Я".repeat(124) // 248 байт
        assertEquals(longName, Welcome.decode(Welcome(1, 1, 1f, 1, 0, longName).encode()).name)
        assertTrue(runCatching { Welcome.decode(Welcome(1, 1, 1f, 1, 0, "Я".repeat(129)).encode()) }.isFailure)
    }

    /** Каждый флаг возможностей — отдельный бит: пульт проверяет их через and. */
    @Test fun capsAreDistinctBits() {
        val caps = listOf(P.CAP_GESTURES, P.CAP_STREAM, P.CAP_LOCK, P.CAP_SCREENSHOT, P.CAP_IME_ENTER, P.CAP_POINT, P.CAP_FLICK)
        assertTrue(caps.all { Integer.bitCount(it) == 1 })
        assertEquals(caps.size, caps.fold(0) { a, c -> a or c }.let { Integer.bitCount(it) })
    }

    /** Типы кадров не пересекаются: два одинаковых кода — один из обработчиков никогда не сработает. */
    @Test fun frameTypesAreUnique() {
        val types = P::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .filter { f -> f.name.none { it.isLowerCase() } && !f.name.startsWith("CAP_") && !f.name.startsWith("PH_") &&
                !f.name.startsWith("ROLE_") && !f.name.startsWith("BYE_") && f.name !in setOf("MAGIC", "VERSION") }
            .associate { it.name to it.getInt(null) }
        assertTrue("мало типов: $types", types.size >= 40)
        val dup = types.entries.groupBy { it.value }.filter { it.value.size > 1 }
        assertTrue("одинаковые коды: $dup", dup.isEmpty())
        assertTrue(types.values.all { it in 1..0xFF })
    }

    @Test fun fieldGoldenAndRoundTrip() {
        assertEquals("01" + "00000006" + "d0b0d0b1d0b2" + "00000001" + "00000002" + "00000002" + "4869", Field(true, "абв", 1, 2, "Hi").encode().hex())
        val f = Field.decode(Field.NONE.encode())
        assertEquals(listOf(false, "", 0, 0, ""), listOf(f.present, f.text, f.selStart, f.selEnd, f.hint))
        // эмодзи и суррогатные пары не бьются
        val t = "Привет 👋🏽 ok"
        assertEquals(t, Field.decode(Field(true, t, 0, t.length, "").encode()).text)
    }

    /** HELLO читается до шифрования — его формат и MAGIC менять нельзя совсем (иначе VersionException у всех старых). */
    @Test fun helloGoldenAndGuards() {
        val h = Hello(P.ROLE_SCREEN, ByteArray(16) { it.toByte() }, "S", 10113, 34, byteArrayOf(9, 8, 7))
        assertEquals("54425231" + "01" + "02" + "000102030405060708090a0b0c0d0e0f" + "00000001" + "53" + "00002781" + "00000022" + "00000003" + "090807",
            h.encode().hex())
        val back = Hello.decode(Out().raw(h.encode()).u8(1).done()) // хвост будущей версии
        assertEquals(10113, back.appVersion); assertEquals(P.VERSION, back.version)
        assertTrue(runCatching { Hello.decode("00000000".unhex() + h.encode().copyOfRange(4, h.encode().size)) }.exceptionOrNull() is IOException)
        // ключ длиннее 512 байт — ошибка формата, не выделение памяти по чужому слову
        assertTrue(runCatching { Hello.decode(Hello(1, ByteArray(16), "x", 1, 1, ByteArray(513)).encode()) }.isFailure)
    }

    /** In.bytes не верит длине из кадра: отрицательная или больше лимита — IOException до выделения памяти. */
    @Test fun inRejectsBadLengths() {
        assertTrue(runCatching { In(Out().i32(-1).done()).bytes() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { In(Out().i32(Int.MAX_VALUE).done()).bytes() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { In(Out().i32(65).raw(ByteArray(65)).done()).bytes(64) }.exceptionOrNull() is IOException)
        assertEquals(64, In(Out().i32(64).raw(ByteArray(64)).done()).bytes(64).size)
    }

    @Test fun hexRoundTrip() {
        val b = ByteArray(256) { it.toByte() }
        assertEquals(512, b.hex().length)
        assertTrue(b.contentEquals(b.hex().unhex()))
        assertTrue(b.contentEquals(b.hex().uppercase().unhex()))
        assertEquals(0, "abc".unhex().size) // нечётная длина — пусто
    }
}
