package com.edith.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Speech in (SpeechRecognizer) and speech out (TextToSpeech). */
object Voice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private val pendingDone = HashMap<String, () -> Unit>()

    fun init(ctx: Context) {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                applyLang()
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            override fun onError(utteranceId: String?) = finish(utteranceId)
        })
    }

    fun applyLang() {
        try { tts?.language = Locale.forLanguageTag(Store.lang) } catch (e: Exception) { /* keep default voice */ }
    }

    private fun finish(id: String?) {
        val cb = synchronized(pendingDone) { pendingDone.remove(id) }
        if (cb != null) main.post { cb() }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val id = "u" + System.nanoTime()
        if (!ready) {
            if (onDone != null) main.post { onDone() }
            return
        }
        if (onDone != null) synchronized(pendingDone) { pendingDone[id] = onDone }
        tts?.speak(text.take(1500), TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /** Stops talking at once. The "finished" callbacks are dropped so nothing starts listening by surprise. */
    fun stopSpeaking() {
        synchronized(pendingDone) { pendingDone.clear() }
        tts?.stop()
    }

    fun stopListening() {
        main.post {
            recognizer?.let {
                try { it.cancel(); it.destroy() } catch (e: Exception) { /* already gone */ }
            }
            recognizer = null
        }
    }

    /** Listens once. [onFail] gets a SpeechRecognizer.ERROR_* code, or -1 when recognition isn't available. */
    fun listen(ctx: Context, onPartial: (String) -> Unit, onFinal: (List<String>) -> Unit, onFail: (Int) -> Unit) {
        main.post {
            recognizer?.let {
                try { it.cancel(); it.destroy() } catch (e: Exception) { /* ignore */ }
            }
            recognizer = null
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                onFail(-1)
                return@post
            }
            val r = SpeechRecognizer.createSpeechRecognizer(ctx.applicationContext)
            recognizer = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    Assistant.level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    cleanup(r)
                    onFail(error)
                }
                override fun onResults(results: Bundle?) {
                    val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: ArrayList<String>()
                    cleanup(r)
                    onFinal(all.toList())
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (t != null) onPartial(t)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Store.lang)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            }
            r.startListening(i)
        }
    }

    private fun cleanup(r: SpeechRecognizer) {
        try { r.destroy() } catch (e: Exception) { /* ignore */ }
        if (recognizer === r) recognizer = null
    }
}
