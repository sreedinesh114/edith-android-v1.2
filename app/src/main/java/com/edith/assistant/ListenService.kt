package com.edith.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.SpeechRecognizer

/** Keeps listening for "Hey Edith" in the background (shows a notification while on). */
class ListenService : Service() {
    companion object {
        @Volatile
        var running = false
        private const val CHANNEL = "edith_listen"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "stop" -> {
                Store.wake = false
                stopSelf()
                return START_NOT_STICKY
            }
            "hush" -> {
                Assistant.hush()
                return START_STICKY
            }
        }
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word listening", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ListenService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val hush = PendingIntent.getService(this, 2, Intent(this, ListenService::class.java).setAction("hush"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("${Store.name} is listening")
            .setContentText("Say \"Hey ${Store.name}\"")
            .setSmallIcon(R.drawable.ic_tile)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Hush", hush).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Turn off", stop).build())
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
        } catch (e: Exception) {
            Store.wake = false
            Assistant.lastHeard.value = "Couldn't start background listening: " + (e.message ?: e.javaClass.simpleName)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "edith:listen").also {
                it.setReferenceCounted(false)
                it.acquire()
            }
            Assistant.lastHeard.value = "Listening for \"Hey ${Store.name}\"…"
            handler.post { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        Voice.stopListening()
        try { lock?.release() } catch (e: Exception) { /* already released */ }
        lock = null
        super.onDestroy()
    }

    private fun loop() {
        if (!running) return
        if (Assistant.busy) {
            handler.postDelayed({ loop() }, 500)
            return
        }
        Voice.listen(
            this,
            onPartial = {},
            onFinal = { alts ->
                heard(alts)
                handler.postDelayed({ loop() }, 150)
            },
            onFail = { code ->
                val wait = when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 150L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 800L
                    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> 5000L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        Assistant.lastHeard.value = "Microphone permission is missing. Open the Setup tab."
                        Store.wake = false
                        stopSelf()
                        0L
                    }
                    else -> 1200L
                }
                if (code != SpeechRecognizer.ERROR_NO_MATCH && code != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    Assistant.lastHeard.value = "Listening hiccup (code $code), retrying…"
                }
                if (running) handler.postDelayed({ loop() }, wait)
            }
        )
    }

    private fun heard(alts: List<String>) {
        val first = alts.firstOrNull()?.trim() ?: return
        if (first.isEmpty()) return
        // While I'm waiting for yes/no, an answer, or a call is ringing, no wake word is needed.
        if (Assistant.hasPending || Assistant.ringing) {
            Assistant.handleText(first)
            return
        }
        val hit = WakeWord.match(alts, Store.name)
        if (hit == null) {
            Assistant.lastHeard.value = "Heard: \"$first\" (no wake word)"
            return
        }
        Assistant.lastHeard.value = "Woke on: \"$first\""
        if (hit.rest.isEmpty()) Assistant.say("Yes?", thenListen = true) else Assistant.handleText(hit.rest)
    }
}
