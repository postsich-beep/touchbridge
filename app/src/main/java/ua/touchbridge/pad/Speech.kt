package ua.touchbridge.pad

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import ua.touchbridge.core.L
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf

/**
 * Распознавание речи на тач-панели (телефон в руке — микрофон рядом с вами).
 * Результат уходит текстом на экран: в поле ввода или как голосовая команда.
 */
class Speech(private val ctx: Context, private val cb: Callback) {
    interface Callback {
        fun onListening()
        fun onLevel(rms: Float)
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onError(msg: String)
    }

    private var rec: SpeechRecognizer? = null

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(ctx)

    fun start(lang: String) {
        stop()
        if (!available) {
            cb.onError(tr("Нет службы распознавания речи. Установите или включите приложение Google",
                "Немає служби розпізнавання мовлення. Встановіть або увімкніть застосунок Google",
                "No speech recognition service. Install or enable the Google app"))
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = cb.onListening()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) = cb.onLevel(rmsdB)
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) cb.onPartial(it) }
            }
            override fun onResults(b: Bundle?) {
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (t.isNullOrBlank()) cb.onError(tr("Не расслышал, попробуйте ещё раз", "Не розчув, спробуйте ще раз", "Didn't catch that, try again"))
                else cb.onFinal(t)
            }
            override fun onError(error: Int) = cb.onError(message(error))
        })
        val tag = if (lang == "auto" || lang.isEmpty()) L.speechTag() else lang
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        }
        try { r.startListening(i) } catch (e: Exception) { cb.onError(e.message ?: "error") }
    }

    fun stop() {
        rec?.let { try { it.cancel() } catch (_: Exception) {}; try { it.destroy() } catch (_: Exception) {} }
        rec = null
    }

    fun finish() { try { rec?.stopListening() } catch (_: Exception) {} }

    private fun message(e: Int): String = when (e) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            tr("Не расслышал, попробуйте ещё раз", "Не розчув, спробуйте ще раз", "Didn't catch that, try again")
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            tr("Нет интернета для распознавания. Скачайте офлайн-язык в настройках Google", "Немає інтернету для розпізнавання. Завантажте офлайн-мову в налаштуваннях Google", "No internet for recognition. Download the offline language in Google settings")
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            tr("Нет доступа к микрофону", "Немає доступу до мікрофона", "No microphone permission")
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> tr("Распознавание занято, повторите", "Розпізнавання зайняте, повторіть", "Recognizer busy, try again")
        SpeechRecognizer.ERROR_AUDIO -> tr("Ошибка микрофона", "Помилка мікрофона", "Microphone error")
        else -> trf("Ошибка распознавания ({0})", "Помилка розпізнавання ({0})", "Recognition error ({0})", e)
    }
}
