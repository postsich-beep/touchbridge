package ua.touchbridge.core

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Шифрование связи.
 *  · каждое соединение: одноразовые ключи ECDH P-256 → общий секрет → два ключа AES-256-GCM (по направлению);
 *  · вход знакомой панели: HMAC от постоянного ключа сопряжения и «протокола» рукопожатия;
 *  · первое сопряжение: панель доказывает знание 6-значного кода с экрана (с 1.2; раньше код был короче), после чего экран выдаёт
 *    постоянный 32-байтный ключ (уже внутри зашифрованного канала).
 */
object Crypto {
    private val rnd = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    /** Цифр в коде сопряжения: 6 (миллион вариантов на 3 попытки — подобрать нельзя). */
    const val CODE_LEN = 6

    /** Код для глаз: «123 456» (тройками легче прочитать и набрать). */
    fun pretty(code: String): String = if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code.toCharArray().joinToString(" ")

    fun code(): String = "%06d".format(java.util.Locale.ROOT, rnd.nextInt(1_000_000))

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    fun eq(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun label(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)
}

/** Одноразовая пара ключей для одного соединения. */
class Ecdh {
    private val pair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    val publicKey: ByteArray get() = pair.public.encoded

    fun shared(peer: ByteArray): ByteArray {
        val pk = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(pair.private)
        ka.doPhase(pk, true)
        return ka.generateSecret()
    }
}

/** Ключи одного соединения, выведенные из общего секрета и протокола рукопожатия. */
class SessionKeys(shared: ByteArray, val transcript: ByteArray) {
    val padToScreen: ByteArray = Crypto.hmac(shared, Crypto.label("tb p2s"), transcript)
    val screenToPad: ByteArray = Crypto.hmac(shared, Crypto.label("tb s2p"), transcript)

    fun authPad(pairKey: ByteArray) = Crypto.hmac(pairKey, Crypto.label("tb auth pad"), transcript)
    fun authScreen(pairKey: ByteArray) = Crypto.hmac(pairKey, Crypto.label("tb auth scr"), transcript)
    fun codeProof(code: String) = Crypto.hmac(Crypto.label("tb pair " + code), transcript)
}

/**
 * Сопряжение по короткому коду без офлайн-перебора (1.2): SPEKE в группе 2048-битного безопасного простого
 * (RFC 3526, группа 14). Генератор выводится из кода и рукопожатия: g = H(код, transcript)² mod p. Каждая
 * сторона шлёт g^x, общий секрет K = (g^y)^x. Кто подменил устройство «посередине», за один сеанс проверяет
 * не больше одной догадки кода (а их три на код из миллиона) — раньше доказательство кода можно было
 * перебрать офлайн. Ключ пары не передаётся открыто: экран присылает его, закрыв маской из K, и оба
 * подтверждают знание K (padConfirm, screenConfirm).
 */
class Speke(code: String, private val transcript: ByteArray, rnd: SecureRandom = SecureRandom()) {
    private val g: BigInteger = generator(code, transcript)
    private val x: BigInteger = BigInteger(256, rnd).setBit(255)
    private val pubInt: BigInteger = g.modPow(x, P)
    val pub: ByteArray = enc(pubInt)
    private var k: ByteArray? = null
    private var padPub = ByteArray(0)
    private var screenPub = ByteArray(0)

    /** Принять число другой стороны; false — недопустимое (не из подгруппы: подмена или сбой). */
    fun finish(peer: ByteArray, iAmPad: Boolean): Boolean {
        if (peer.size != LEN) return false
        val y = BigInteger(1, peer)
        if (!valid(y)) return false
        k = Crypto.sha256(Crypto.label("tb speke k"), enc(y.modPow(x, P)))
        padPub = if (iAmPad) pub else peer
        screenPub = if (iAmPad) peer else pub
        return true
    }

    private fun kk(): ByteArray = k ?: throw IllegalStateException("speke not finished")
    fun padConfirm(): ByteArray = Crypto.hmac(kk(), Crypto.label("tb speke pad"), padPub, screenPub, transcript)
    fun screenConfirm(): ByteArray = Crypto.hmac(kk(), Crypto.label("tb speke scr"), padPub, screenPub, transcript)
    /** Маска для ключа пары (32 байта). */
    fun keyMask(): ByteArray = Crypto.hmac(kk(), Crypto.label("tb speke key"), padPub, screenPub, transcript)

    companion object {
        const val LEN = 256
        private val P = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
                "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
                "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
                "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
                "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
                "15728E5A8AACAA68FFFFFFFFFFFFFFFF", 16)
        private val Q = P.shiftRight(1)
        private val TWO = BigInteger.valueOf(2)

        /** Элемент подгруппы порядка q, не 1 и не p−1. */
        fun valid(v: BigInteger): Boolean = v > BigInteger.ONE && v < P.subtract(BigInteger.ONE) && v.modPow(Q, P) == BigInteger.ONE

        fun enc(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            return when {
                b.size == LEN -> b
                b.size > LEN -> b.copyOfRange(b.size - LEN, b.size)
                else -> ByteArray(LEN - b.size) + b
            }
        }

        /** Генератор из кода: 2048+128 бит HMAC-потока → mod p → квадрат (попадает в подгруппу порядка q). */
        fun generator(code: String, transcript: ByteArray): BigInteger {
            val seed = Crypto.label("tb speke g " + code)
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (out.size() < LEN + 16) out.write(Crypto.hmac(seed, byteArrayOf(i++.toByte()), transcript))
            val h = BigInteger(1, out.toByteArray()).mod(P)
            // квадрат всегда в подгруппе порядка q; исключаем лишь вырожденное 1
            val g = h.modPow(TWO, P)
            return if (g > BigInteger.ONE) g else BigInteger.valueOf(4)
        }

        fun xor(a: ByteArray, b: ByteArray): ByteArray = ByteArray(a.size) { (a[it].toInt() xor b[it % b.size].toInt()).toByte() }
    }
}

/**
 * AES-GCM для потока кадров одного направления. Номер кадра — счётчик (IV), передавать его не нужно:
 * RFCOMM и TCP доставляют кадры по порядку. Любая подмена или пропуск — ошибка расшифровки и разрыв.
 */
class FrameCipher(key: ByteArray, private val encrypt: Boolean) {
    private val k = SecretKeySpec(key, "AES")
    private val cipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var counter = 0L

    private fun iv(): ByteArray {
        val iv = ByteArray(12)
        var c = counter++
        for (i in 11 downTo 4) { iv[i] = (c and 0xff).toByte(); c = c ushr 8 }
        return iv
    }

    @Synchronized
    fun process(data: ByteArray): ByteArray {
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv()))
        return cipher.doFinal(data)
    }
}
