package os.health.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Speech capture through Android's ON-DEVICE recognizer only (Android 12+). It is never
 * swapped for a cloud recognizer: if on-device recognition is unavailable, the app says so and
 * offers typing. The app itself never stores audio (audio mode A).
 *
 * Whisper via whisper.cpp remains the planned engine; see docs/CAPABILITIES.md.
 */
class Speech(private val ctx: Context) {

    sealed interface Event {
        data class Partial(val text: String) : Event
        data class Final(val text: String) : Event
        data class Error(val code: Int, val retryable: Boolean) : Event
        data object ModelMissing : Event
    }

    val engineName = "android-on-device"

    fun available(): Boolean = try { Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) } catch (e: Throwable) { false }

    private var recognizer: SpeechRecognizer? = null
    private var lastPartial = ""

    /** Must be called on the main thread. */
    fun start(onEvent: (Event) -> Unit) {
        try { startUnsafe(onEvent) } catch (e: Throwable) { stopAndRelease(); onEvent(Event.Error(-2, true)) }
    }

    private fun startUnsafe(onEvent: (Event) -> Unit) {
        if (!available()) { onEvent(Event.Error(-1, false)); return }
        stopAndRelease()
        lastPartial = ""
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
                    lastPartial = it; onEvent(Event.Partial(it))
                }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: lastPartial
                onEvent(Event.Final(text))
            }
            override fun onError(error: Int) {
                if (Build.VERSION.SDK_INT >= 31 && error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) { onEvent(Event.ModelMissing); return }
                if (lastPartial.isNotBlank() && error == SpeechRecognizer.ERROR_NO_MATCH) { onEvent(Event.Final(lastPartial)); return }
                onEvent(Event.Error(error, error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        }
        r.startListening(intent)
    }

    /** Second tap: stop listening and deliver the final text. */
    fun stop() { try { recognizer?.stopListening() } catch (_: Throwable) {} }

    fun cancel() { try { recognizer?.cancel() } catch (_: Throwable) {}; stopAndRelease() }

    fun stopAndRelease() { try { recognizer?.destroy() } catch (_: Throwable) {}; recognizer = null }

    /** Asks the system to download the English on-device model (Android 13+). */
    fun requestModelDownload(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            r.triggerModelDownload(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"))
            r.destroy(); true
        } catch (e: Throwable) { false }
    }
}
