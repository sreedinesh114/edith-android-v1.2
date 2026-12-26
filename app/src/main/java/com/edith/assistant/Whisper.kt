package com.edith.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

/**
 * Optional cloud speech recognition (Whisper through an OpenAI-compatible API such as Groq or OpenAI).
 * Much better with names, songs and accents than the phone's built-in recogniser.
 * Records until you stop talking, then uploads the short clip.
 */
object Whisper {
    private const val RATE = 16000

    @Volatile
    private var cancelled = false

    @Volatile
    var lastError = ""

    fun cancel() {
        cancelled = true
    }

    fun listen(ctx: Context, onFinal: (List<String>) -> Unit, onFail: (Int) -> Unit) {
        Voice.stopListening()
        cancelled = false
        val main = Handler(Looper.getMainLooper())
        Thread {
            val pcm = record(main)
            when {
                cancelled -> main.post { onFail(SpeechRecognizer.ERROR_CLIENT) }
                pcm == null -> main.post { onFail(SpeechRecognizer.ERROR_NO_MATCH) }
                else -> {
                    try {
                        val text = transcribe(pcm)
                        if (text.isBlank()) main.post { onFail(SpeechRecognizer.ERROR_NO_MATCH) }
                        else main.post { onFinal(listOf(text)) }
                    } catch (e: Exception) {
                        lastError = (e.message ?: e.javaClass.simpleName).take(160)
                        main.post { onFail(-2) }
                    }
                }
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun record(main: Handler): ByteArray? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096) * 2
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        val out = ByteArrayOutputStream()
        val buf = ShortArray(1600) // 100 ms
        var started = false
        var quiet = 0
        var chunks = 0
        var noise = 0.0
        var threshold = 900.0
        rec.startRecording()
        try {
            while (!cancelled) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) break
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i].toDouble()
                val rms = sqrt(sum / n)
                val lvl = (rms / 4000.0).toFloat().coerceIn(0f, 1f)
                main.post { Assistant.level.value = lvl }
                chunks++
                if (chunks <= 4) {
                    noise += rms / 4
                    if (chunks == 4) threshold = maxOf(900.0, noise * 3)
                } else if (rms > threshold) {
                    started = true
                    quiet = 0
                } else if (started) {
                    quiet++
                }
                for (i in 0 until n) {
                    out.write(buf[i].toInt() and 0xff)
                    out.write((buf[i].toInt() shr 8) and 0xff)
                }
                if (started && quiet >= 12) break          // 1.2 s of silence after speech
                if (!started && chunks > 70) return null   // nothing said in 7 s
                if (chunks > 250) break                    // 25 s maximum
            }
        } finally {
            try { rec.stop() } catch (e: Exception) { /* not started */ }
            rec.release()
        }
        return if (started) out.toByteArray() else null
    }

    private fun wav(pcm: ByteArray): ByteArray {
        val h = ByteArrayOutputStream()
        fun i32(v: Int) { h.write(v and 0xff); h.write((v shr 8) and 0xff); h.write((v shr 16) and 0xff); h.write((v shr 24) and 0xff) }
        fun i16(v: Int) { h.write(v and 0xff); h.write((v shr 8) and 0xff) }
        h.write("RIFF".toByteArray()); i32(36 + pcm.size); h.write("WAVE".toByteArray())
        h.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
        h.write("data".toByteArray()); i32(pcm.size)
        h.write(pcm)
        return h.toByteArray()
    }

    private fun transcribe(pcm: ByteArray): String {
        val base = Store.llmUrl.trimEnd('/')
        val model = Store.sttModel.ifBlank { if (base.contains("groq")) "whisper-large-v3-turbo" else "whisper-1" }
        val boundary = "----edith" + System.nanoTime()
        val c = URL("$base/audio/transcriptions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.setRequestProperty("Authorization", "Bearer " + Store.llmKey)
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        DataOutputStream(c.outputStream).use { os ->
            fun w(s: String) = os.write(s.toByteArray(Charsets.UTF_8))
            fun field(name: String, value: String) = w("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
            field("model", model)
            field("temperature", "0")
            field("response_format", "json")
            val lang = Store.lang.substringBefore('-').lowercase()
            if (lang.length == 2) field("language", lang)
            field("prompt", "${Store.name}, Spotify, WhatsApp, YouTube, call, play, remind me, torch, Bluetooth, Wi-Fi.")
            w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
            os.write(wav(pcm))
            w("\r\n--$boundary--\r\n")
        }
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw java.io.IOException("HTTP $code ${body.take(120)}")
        return JSONObject(body).optString("text").trim()
    }
}
