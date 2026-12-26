package com.edith.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/** The brain stem: takes what you said, asks for confirmation when needed, runs it and speaks the answer. */
object Assistant {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    class Msg(val fromUser: Boolean, val text: String, val sources: List<Brain.Source> = emptyList())

    val state = mutableStateOf(State.IDLE)
    val level = mutableStateOf(0f)
    val partial = mutableStateOf("")
    val messages = mutableStateListOf<Msg>()

    /** What the wake-word listener last heard (shown on the Home screen to help tune it). */
    val lastHeard = mutableStateOf("")

    @Volatile
    var ringing = false

    @Volatile
    private var pending: Cmd? = null

    @Volatile
    private var pendingUntil = 0L

    /** When the assistant asked you a question ("Which city?"), your next sentence goes here. */
    @Volatile
    private var awaiting: ((String) -> Brain.Reply)? = null

    @Volatile
    private var awaitingUntil = 0L

    /** The part of a long answer that wasn't read aloud yet ("say more"). */
    @Volatile
    private var moreText = ""

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    val busy: Boolean get() = state.value != State.IDLE

    /** True while I'm waiting for a yes/no or an answer to my question. */
    val hasPending: Boolean
        get() {
            val now = System.currentTimeMillis()
            return (pending != null && now < pendingUntil) || (awaiting != null && now < awaitingUntil)
        }

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    private fun add(m: Msg) = main.post {
        messages.add(m)
        while (messages.size > 60) messages.removeAt(0)
    }

    /** Stops talking right now. */
    fun hush() {
        Voice.stopSpeaking()
        main.post { if (state.value == State.SPEAKING) state.value = State.IDLE }
    }

    /** Tap-to-talk: listen once, then handle what was said. A tap while I'm talking just makes me stop. */
    fun listenOnce() {
        if (state.value == State.SPEAKING) { hush(); return }
        if (state.value == State.LISTENING) return
        state.value = State.LISTENING
        val onText: (List<String>) -> Unit = { alts ->
            state.value = State.IDLE
            val text = alts.firstOrNull() ?: ""
            if (text.isNotBlank()) lastHeard.value = "Heard: \"$text\""
            handleText(text)
        }
        val onFailCb: (Int) -> Unit = { code ->
            state.value = State.IDLE
            if (code == -1) say("Speech recognition isn't available. Install or update the Google app.")
            else if (code == -2) say("Cloud speech recognition failed: " + Whisper.lastError + " Check the key in Settings, or turn it off.")
            else if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) say("I need the microphone permission. Open the Setup tab.")
        }
        if (Store.cloudStt && Store.llmUrl.isNotBlank() && Store.llmKey.isNotBlank()) {
            Whisper.listen(app, onText, onFailCb)
        } else {
            Voice.listen(app, onPartial = { partial.value = it }, onFinal = onText, onFail = onFailCb)
        }
    }

    /**
     * Shows [text] in the chat and reads the first part aloud. Long answers are cut at a sentence;
     * the rest waits for "say more".
     */
    fun say(
        text: String,
        thenListen: Boolean = false,
        sources: List<Brain.Source> = emptyList(),
        detail: Boolean = false,
        ask: ((String) -> Brain.Reply)? = null
    ) {
        main.post {
            add(Msg(false, text, sources))
            if (ask != null) {
                awaiting = ask
                awaitingUntil = System.currentTimeMillis() + 45_000
            }
            // never read code aloud: say the intro, point at the screen
            val spokenSource = if (text.contains("```")) {
                val intro = text.substringBefore("```").trim()
                (if (intro.isNotEmpty()) intro.take(200) + " " else "") + "The code is on your screen."
            } else text
            val parts = Brief.split(spokenSource, Brief.limitFor(Store.speak, detail))
            moreText = parts.second
            val spoken = if (parts.second.isNotBlank()) parts.first + " Say more to hear the rest." else parts.first
            if (spoken.isBlank()) {
                state.value = State.IDLE
            } else {
                state.value = State.SPEAKING
                Voice.speak(spoken) {
                    state.value = State.IDLE
                    if (thenListen || ask != null) listenOnce()
                }
            }
        }
    }

    private fun sayMore() {
        val rest = moreText
        if (rest.isBlank()) { say("That's everything."); return }
        val parts = Brief.split(rest, 520)
        moreText = parts.second
        val spoken = if (parts.second.isNotBlank()) parts.first + " Say more to continue." else parts.first
        state.value = State.SPEAKING
        Voice.speak(spoken) { state.value = State.IDLE }
    }

    fun handleText(text: String) {
        main.post {
            val raw = text.trim()
            if (raw.isEmpty()) return@post
            add(Msg(true, raw))
            process(raw)
        }
    }

    private val yes = Regex("^(?:yes|yeah|yep|yup|sure|ok|okay|do it|go ahead|confirm|correct|haan|ha|yes please)$")
    private val no = Regex("^(?:no|nope|cancel|stop|don't|do not|nah|never ?mind)$")

    private fun deliver(r: Brain.Reply, detail: Boolean = false) = say(r.text, sources = r.sources, detail = detail, ask = r.ask)

    private fun process(raw: String) {
        val low = Parser.clean(raw)
        val now = System.currentTimeMillis()

        // 1. I asked a question and this is the answer
        val ask = awaiting
        awaiting = null
        if (ask != null && now < awaitingUntil) {
            if (no.matches(low)) { say("Okay."); return }
            state.value = State.THINKING
            Thread {
                val r = try { ask(raw) } catch (e: Exception) { Brain.Reply("Sorry, that didn't work.") }
                main.post { deliver(r) }
            }.start()
            return
        }

        // 2. I asked "are you sure?" and this is the answer
        val waiting = pending
        pending = null
        if (waiting != null && now < pendingUntil) {
            if (yes.matches(low)) { run(waiting); return }
            if (no.matches(low)) { say("Okay, cancelled."); return }
        }

        val cmd = Parser.parse(raw)
        if (cmd is Cmd.Stop) {
            Voice.stopSpeaking()
            Voice.stopListening()
            Whisper.cancel()
            state.value = State.IDLE
            return
        }
        if (cmd is Cmd.More) { sayMore(); return }
        if (cmd is Cmd.Answer || cmd is Cmd.HangUp) ringing = false
        if (Store.confirm && cmd.sensitive) {
            pending = cmd
            pendingUntil = now + 30_000
            say(confirmText(cmd), thenListen = true)
            return
        }
        run(cmd)
    }

    private fun confirmText(c: Cmd): String = when (c) {
        is Cmd.Call -> "Call ${c.who}? Say yes or no."
        is Cmd.Sms -> "Text ${c.who}: ${c.msg}. Say yes or no."
        is Cmd.WhatsApp -> "WhatsApp ${c.who}: ${c.msg}. Say yes or no."
        else -> "Are you sure? Say yes or no."
    }

    private fun run(cmd: Cmd) {
        state.value = State.THINKING
        val detail = cmd is Cmd.Ask && cmd.detail
        Thread {
            val r = Actions.run(app, cmd)
            main.post { deliver(r, detail) }
        }.start()
    }

    /** Called by [CallReceiver] when the phone starts ringing. */
    fun onIncomingCall(number: String?) {
        ringing = true
        val who = Contacts.nameFor(app, number) ?: number ?: "an unknown number"
        say("Incoming call from $who. Say answer or reject.")
    }

    /** Runs a command typed in as text, bypassing confirmation prompts (used by quick chips). */
    fun quick(text: String) = handleText(text)
}
