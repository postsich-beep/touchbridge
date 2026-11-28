package ua.touchbridge.core

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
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
 *  · первое сопряжение: панель доказывает знание 3-значного кода с экрана, после чего экран выдаёт
 *    постоянный 32-байтный ключ (уже внутри зашифрованного канала).
 */
object Crypto {
    private val rnd = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun code3(): String = "%03d".format(rnd.nextInt(1000))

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
