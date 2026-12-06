package ua.touchbridge.store

import android.content.Context
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.BlockstoreClient
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData

/**
 * Слой пробного периода в Block Store (Google Play services, сборка play). Запись — одна строка TrialRecord
 * («tt1:начало:виденное:отсчёт», три числа, меньше 60 байт; лимит Block Store — 4 КБ на ключ, 16 ключей).
 *
 * По документации (developer.android.com/identity/block-store): если в телефоне включено резервное копирование
 * Google (Настройки → Google → Резервное копирование), данные Block Store переживают удаление и повторную установку
 * приложения на этом же телефоне. В облако (и на новый телефон) запись уходит, только если доступно сквозное
 * шифрование — Android 9+ и блокировка экрана (PIN, графический ключ, пароль); иначе — только на этом телефоне.
 * Разработчик к этим данным доступа не имеет.
 */
class BlockStoreTrial(ctx: Context) : TrialCloud {
    private val client: BlockstoreClient? = try { Blockstore.getClient(ctx.applicationContext) } catch (_: Throwable) { null }

    override fun read(done: (ok: Boolean, value: String?) -> Unit) {
        val c = client ?: return done(false, null)
        try {
            c.retrieveBytes(RetrieveBytesRequest.Builder().setKeys(listOf(KEY)).build())
                .addOnSuccessListener { res ->
                    val v = try { res.blockstoreDataMap[KEY]?.bytes?.let { String(it, Charsets.UTF_8) } } catch (_: Exception) { null }
                    done(true, v)
                }
                .addOnFailureListener { done(false, null) }
        } catch (_: Throwable) { done(false, null) }
    }

    override fun write(value: String) {
        val c = client ?: return
        try {
            c.isEndToEndEncryptionAvailable().addOnCompleteListener { t ->
                // в облако — только со сквозным шифрованием; без него запись остаётся на телефоне
                val e2e = t.isSuccessful && t.result == true
                try {
                    c.storeBytes(StoreBytesData.Builder().setKey(KEY).setBytes(value.toByteArray(Charsets.UTF_8))
                        .setShouldBackupToCloud(e2e).build())
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    companion object {
        const val KEY = "ua.touchbridge.trial"
    }
}
