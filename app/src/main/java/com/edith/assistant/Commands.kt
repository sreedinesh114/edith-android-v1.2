package com.edith.assistant

import java.util.Calendar

/** Everything the assistant can be asked to do. */
sealed class Cmd {
    data class Call(val who: String) : Cmd()
    object Answer : Cmd()
    object HangUp : Cmd()
    data class WhatsApp(val who: String, val msg: String?) : Cmd()
    data class Sms(val who: String, val msg: String) : Cmd()
    data class Email(val who: String, val body: String?) : Cmd()
    data class Toggle(val what: String, val on: Boolean) : Cmd()
    data class Level(val what: String, val value: Int) : Cmd()
    data class Step(val what: String, val up: Boolean) : Cmd()
    data class Mute(val on: Boolean) : Cmd()
    data class Ring(val mode: String) : Cmd()
    data class Media(val key: String) : Cmd()
    data class Play(val query: String, val app: String) : Cmd()
    data class OpenApp(val name: String) : Cmd()
    data class OpenSettings(val page: String) : Cmd()
    data class Nav(val action: String) : Cmd()
    data class Camera(val video: Boolean) : Cmd()
    data class Navigate(val place: String, val search: Boolean) : Cmd()
    data class Alarm(val hour: Int, val minute: Int) : Cmd()
    data class Timer(val seconds: Int) : Cmd()
    data class Info(val kind: String) : Cmd()

    // lists
    data class ListCreate(val name: String?) : Cmd()
    data class ListDelete(val name: String) : Cmd()
    data class ListAdd(val items: List<String>, val list: String?) : Cmd()
    data class ListShow(val list: String?) : Cmd()
    object ListAll : Cmd()
    data class ListRemove(val text: String, val list: String?) : Cmd()
    data class ListClear(val list: String?) : Cmd()

    // memory and reminders
    data class Remember(val text: String) : Cmd()
    data class Recall(val query: String) : Cmd()
    data class Forget(val text: String) : Cmd()
    object ForgetAll : Cmd()
    data class Remind(val text: String, val whenMs: Long?) : Cmd()
    object RemindList : Cmd()
    object RemindClear : Cmd()

    // knowledge
    data class Weather(val place: String, val tomorrow: Boolean) : Cmd()
    data class Calc(val answer: String) : Cmd()
    data class Search(val q: String) : Cmd()
    data class Ask(val text: String, val detail: Boolean = false) : Cmd()

    // screen control
    data class ReadScreen(val summarize: Boolean) : Cmd()
    data class TypeText(val text: String) : Cmd()
    data class Tap(val label: String) : Cmd()
    data class Scroll(val down: Boolean) : Cmd()

    data class RunRoutine(val name: String) : Cmd()
    data class Chat(val kind: String) : Cmd()
    data class Fun(val kind: String, val a: Int = 0, val b: Int = 0) : Cmd()
    object Help : Cmd()
    object More : Cmd()
    object Stop : Cmd()

    /** Calls and messages always need the user's OK (unless turned off in Settings). */
    val sensitive: Boolean
        get() = this is Call || this is Sms || (this is WhatsApp && this.msg != null)
}

object Parser {
    /** The assistant's own name, so "hey <name>" can be stripped from the front of a command. */
    @Volatile
    var assistantName: String = "edith"

    private const val NAMES = "edith|edit|eadith|edis|edie|eddie|edy|e\\.d\\.i\\.t\\.h"

    fun clean(raw: String): String {
        var s = raw.lowercase().trim()
        s = s.replace(Regex("wi[ -]?fi"), "wifi").replace("flash light", "flashlight")
            .replace("whats app", "whatsapp").replace("what's app", "whatsapp").replace("blue tooth", "bluetooth")
        s = s.replace(Regex("[?!]+$"), "").trim().trimEnd('.').trim()
        val own = Regex.escape(assistantName.lowercase().trim())
        val lead = Regex("^(?:hey |ok |okay |hi |hello )?(?:$NAMES|$own)[,.!]?\\s+|^(?:please|kindly|can you|could you|would you|will you|i want you to|i need you to|just)\\s+")
        val tail = Regex("\\s+(?:please|for me|right now)$")
        var prev: String
        do {
            prev = s
            s = lead.replace(s, "").trim()
            s = tail.replace(s, "").trim()
        } while (s != prev)
        return s
    }

    private fun String.m(p: String): MatchResult? = Regex(p).find(this)

    private fun canon(x: String): String = when {
        x == "wifi" -> "wifi"
        x == "torch" || x == "flashlight" -> "torch"
        x.contains("hotspot") -> "hotspot"
        x.contains("data") -> "data"
        x == "do not disturb" || x == "dnd" -> "dnd"
        x.startsWith("airplane") || x.startsWith("flight") -> "airplane"
        x == "gps" || x == "location" -> "location"
        x.contains("rotat") -> "rotate"
        x.contains("saver") || x.contains("power saving") -> "saver"
        else -> x
    }

    private fun upWord(w: String) = w in setOf("up", "higher", "louder", "raise", "increase", "turn up")

    private fun listName(raw: String?): String? {
        var n = (raw ?: "").lowercase().trim()
        n = n.replace(Regex("^(?:my|the|our|a|an|new)\\s+"), "").replace(Regex("\\s+list$"), "").trim()
        if (n.isEmpty() || n == "to do" || n == "to-do" || n == "todo" || n == "my" || n == "task" || n == "tasks") return null
        return n
    }

    private fun splitItems(s: String): List<String> =
        s.split(Regex("\\s*,\\s*|\\s+and\\s+|\\s*&\\s*")).map { it.trim().trim('.') }.filter { it.isNotEmpty() }

    private fun fmtSecs(raw: String): Int? {
        var total = 0
        var any = false
        Regex("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)").findAll(raw).forEach {
            val n = it.groupValues[1].toDouble()
            val u = it.groupValues[2]
            total += (n * if (u.startsWith("h")) 3600 else if (u.startsWith("m")) 60 else 1).toInt()
            any = true
        }
        if (Regex("half an hour|half hour").containsMatchIn(raw)) { total += 1800; any = true }
        else if (Regex("\\b(?:an|one) hour\\b").containsMatchIn(raw)) { total += 3600; any = true }
        if (Regex("\\b(?:a|one) minute\\b").containsMatchIn(raw)) { total += 60; any = true }
        return if (any && total > 0) total else null
    }

    /** True when an unrecognised sentence reads like a real question (worth a web search / AI answer). */
    fun looksLikeQuestion(raw: String): Boolean {
        val t = clean(raw)
        if (raw.trim().endsWith("?")) return true
        if (Regex("^(?:who|what|when|where|why|how|which|is|are|was|were|do|does|did|can|could|will|would|should|tell me|explain|define|describe|meaning of|compare|give me|suggest|recommend|translate)\\b").containsMatchIn(t)) return true
        return t.split(" ").size >= 6
    }

    fun parse(raw: String, now: Long = System.currentTimeMillis()): Cmd {
        val t = clean(raw)
        if (t.isEmpty()) return Cmd.Ask(raw)
        val T = "wifi hotspot|mobile hotspot|hotspot|wifi|bluetooth|torch|flashlight|mobile data|cellular data|data|do not disturb|dnd|airplane mode|flight mode|airplane|location|gps|auto rotate|auto-rotate|screen rotation|rotation|battery saver|power saving mode|power saving"
        val detail = Regex("in detail|detailed|elaborate|step by step|tell me everything|full details|explain fully|at length").containsMatchIn(t)

        // ---------------------------------------------------------------- control words
        if (t.m("^(?:stop|cancel|never ?mind|be quiet|quiet|shut up|enough|that'?s enough|stop it|stop talking|ok stop|okay stop|hush|silence|stop speaking)$") != null) return Cmd.Stop
        if (t.m("^(?:more|tell me more|continue|go on|read more|keep going|read the rest|the rest|and then|carry on)$") != null) return Cmd.More
        if (t.m("^(?:help|help me|what can you do|what are your features|what do you do|show (?:me )?(?:the )?commands|list (?:of )?commands|what commands do you (?:have|know)|how do i use you|features|what all can you do)$") != null) return Cmd.Help

        // ---------------------------------------------------------------- small talk
        if (t.m("^(?:hello|hi|hey|hey there|hello there|yo|namaste|vanakkam|hai)$") != null) return Cmd.Chat("hi")
        t.m("^good (morning|afternoon|evening|night)$")?.let { return Cmd.Chat(it.groupValues[1]) }
        if (t.m("^(?:how are you(?: doing| today)?|how(?:'s| is) it going|what'?s up|sup)$") != null) return Cmd.Chat("how")
        if (t.m("^(?:who are you|what(?:'s| is) your name|what are you|introduce yourself|tell me about yourself)$") != null) return Cmd.Chat("who")
        if (t.m("^(?:thank you(?: so much| very much)?|thanks(?: a lot)?|thx|ok thanks|okay thanks|good job|well done|great job|nice work)$") != null) return Cmd.Chat("thanks")
        if (t.m("^(?:tell|say|crack)(?: me)?(?: a| another)? joke$|^joke$|^make me laugh$") != null) return Cmd.Fun("joke")
        if (t.m("^(?:flip|toss)(?: a)? coin$|^heads or tails$") != null) return Cmd.Fun("coin")
        if (t.m("^(?:roll|throw)(?: a| the)? (?:dice|die)$") != null) return Cmd.Fun("dice")
        t.m("^(?:pick |give me |choose )?(?:a )?random number(?: between (\\d+) and (\\d+))?$")?.let {
            val a = it.groupValues[1].ifEmpty { "1" }.toInt()
            val b = it.groupValues[2].ifEmpty { "100" }.toInt()
            return Cmd.Fun("random", minOf(a, b), maxOf(a, b))
        }

        // ---------------------------------------------------------------- calls
        if (t.m("^(?:answer|pick up|accept|attend)(?: the| my| this| that)?(?: incoming)?(?: call| phone)?$") != null) return Cmd.Answer
        if (t.m("^(?:hang up.*|end(?: the| this| my)? call|cut(?: the| this)? call|reject(?: the| this)?(?: incoming)? call|decline(?: the| this)?(?: incoming)? call|disconnect(?: the)? call)$") != null) return Cmd.HangUp

        // ---------------------------------------------------------------- phone navigation
        if (t.m("^(?:press |tap |click )?(?:go )?(?:to )?(?:the )?home(?: screen| button)?$") != null) return Cmd.Nav("home")
        if (t.m("^(?:press |tap |click )?(?:go )?back(?: button)?$") != null) return Cmd.Nav("back")
        if (t.m("^(?:open |show )?(?:the )?recent apps?$|^recents$") != null) return Cmd.Nav("recents")
        if (t.m("^lock(?: the| my)?(?: phone| screen)?$") != null) return Cmd.Nav("lock")
        if (t.m("^(?:take |capture )?(?:a )?screenshot$") != null) return Cmd.Nav("screenshot")
        if (t.m("^(?:open |show |pull down )(?:the )?notifications?(?: panel| shade| bar)?$") != null) return Cmd.Nav("notifications")
        if (t.m("^(?:open |show )?(?:the )?quick settings$") != null) return Cmd.Nav("quick")
        if (t.m("^(?:take|click|capture|snap)(?: me)?(?: a| my)? (?:photo|picture|selfie|pic)$|^open (?:the )?camera and take (?:a )?(?:photo|picture)$") != null) return Cmd.Camera(false)
        if (t.m("^(?:record|take|shoot)(?: a)? video$") != null) return Cmd.Camera(true)

        // ---------------------------------------------------------------- phone info
        if (t.m("^(?:what(?:'s| is)(?: the)?(?: current)? time(?: now| is it)?|what time is it(?: now)?|tell me the time|current time|time now|time)$") != null) return Cmd.Info("time")
        if (t.m("^(?:what(?:'s| is)(?: the)?(?: today'?s)? date(?: today)?|what day is (?:it|today)|which day is (?:it|today)|today'?s date|date today|date)$") != null) return Cmd.Info("date")
        if (t.m("^(?:what(?:'s| is) (?:the |my )?)?(?:phone )?battery(?: level| percentage| status)?(?: left)?$|^how much battery.*$|^is my phone charging$|^battery percentage$") != null) return Cmd.Info("battery")
        if (t.m("^(?:(?:how much|what(?:'s| is)|check|show(?: me)?|tell me)(?: my| the)?)? ?(?:free |available |phone |internal )?(?:storage|free space|disk space)(?: (?:is )?(?:left|free|available|do i have|status|usage))?(?: on (?:my )?(?:phone|device))?$|^how much (?:free )?space(?: is)?(?: left| free| available)?$") != null) return Cmd.Info("storage")
        if (t.m("^(?:(?:how much|what(?:'s| is)|check|show(?: me)?)(?: my| the)?)? ?(?:free |available )?(?:ram|memory usage)(?: (?:is )?(?:left|free|available|usage|status|do i have))?$") != null) return Cmd.Info("ram")
        if (t.m("^(?:am i|are we|is (?:my )?phone) (?:online|connected)(?: to (?:the )?internet)?$|^(?:check |test )?(?:my )?(?:internet|network|connection)(?: connection)?(?: status)?$|^(?:what(?:'s| is)|which) (?:my )?(?:network|connection)$|^am i connected(?: to (?:wifi|the internet))?$|^is (?:the |my )?(?:internet|wifi) (?:on|working|connected)$") != null) return Cmd.Info("network")
        if (t.m("^(?:how(?:'s| is| are) (?:my |the )?(?:phone|mobile|device)(?: doing| performing| running| working)?|(?:phone|device|system|mobile) (?:status|health|info|information|report)|check (?:my )?(?:phone|device)|(?:give me )?(?:a )?(?:phone|system) (?:report|summary)|status)$") != null) return Cmd.Info("status")
        if (t.m("^(?:who (?:called|rang|phoned) me|(?:any|show|check|my|list)(?: my| the)? missed calls?|missed calls?|did (?:anyone|someone) call(?: me)?|last missed call)$") != null) return Cmd.Info("missed")

        // ---------------------------------------------------------------- volume / brightness / mute / ring mode
        t.m("^(?:set |change |make )?(?:the )?(?:phone )?(volume|brightness)(?: level)?(?: to| at)? (\\d{1,3})(?: ?%| percent)?$")?.let {
            return Cmd.Level(it.groupValues[1], it.groupValues[2].toInt().coerceIn(0, 100))
        }
        t.m("^(?:set |change )?(?:the )?(?:phone )?(volume|brightness) (up|down|higher|lower|max|maximum|min|minimum)$")?.let {
            val w = it.groupValues[2]
            return when (w) {
                "max", "maximum" -> Cmd.Level(it.groupValues[1], 100)
                "min", "minimum" -> Cmd.Level(it.groupValues[1], 0)
                else -> Cmd.Step(it.groupValues[1], upWord(w))
            }
        }
        t.m("^(?:turn|make|put) (?:the )?(volume|brightness|sound) (up|down)$|^(turn up|turn down|raise|lower|increase|decrease|reduce)(?: the)? (volume|brightness)$")?.let {
            return if (it.groupValues[1].isNotEmpty()) {
                Cmd.Step(if (it.groupValues[1] == "sound") "volume" else it.groupValues[1], it.groupValues[2] == "up")
            } else {
                Cmd.Step(it.groupValues[4], upWord(it.groupValues[3]) || it.groupValues[3] == "turn up")
            }
        }
        if (t.m("^(?:louder|volume louder)$") != null) return Cmd.Step("volume", true)
        if (t.m("^(?:quieter|softer)$") != null) return Cmd.Step("volume", false)
        if (t.m("^unmute(?: the| my)?(?: phone| sound| volume)?$") != null) return Cmd.Mute(false)
        if (t.m("^(?:mute|silence)(?: the| my)?(?: phone| sound| volume)?$") != null) return Cmd.Mute(true)
        t.m("^(?:put|set|switch|turn)(?: my| the)?(?: phone)?(?: to| on| into| in)? (silent|vibrate|vibration|normal|ring|general)(?: mode)?$|^(silent|vibrate|normal|general) mode$")?.let {
            val w = it.groupValues[1].ifEmpty { it.groupValues[2] }
            return Cmd.Ring(if (w.startsWith("vib")) "vibrate" else if (w == "silent") "silent" else "normal")
        }

        // ---------------------------------------------------------------- switches
        t.m("^(?:turn|switch|put|set)\\s+(on|off)\\s+(?:the |my )?($T)(?: (?:on|in|of) (?:my )?(?:phone|mobile))?$")?.let {
            return Cmd.Toggle(canon(it.groupValues[2]), it.groupValues[1] == "on")
        }
        t.m("^(?:turn|switch)\\s+(?:the |my )?($T)\\s+(on|off)(?: (?:on|in|of) (?:my )?(?:phone|mobile))?$")?.let {
            return Cmd.Toggle(canon(it.groupValues[1]), it.groupValues[2] == "on")
        }
        t.m("^(enable|disable)\\s+(?:the |my )?($T)$")?.let {
            return Cmd.Toggle(canon(it.groupValues[2]), it.groupValues[1] == "enable")
        }
        t.m("^(?:phone |mobile )?($T)\\s+(on|off)$")?.let {
            return Cmd.Toggle(canon(it.groupValues[1]), it.groupValues[2] == "on")
        }

        // ---------------------------------------------------------------- reminders (before messages: "remind me to call mom")
        if (t.m("^(?:what are|show|list|read|check)(?: me)?(?: all)?(?: of)?(?: my| the)? reminders?$|^(?:my )?reminders$|^do i have any reminders$|^what reminders do i have$") != null) return Cmd.RemindList
        if (t.m("^(?:clear|delete|cancel|remove)(?: all)?(?: of)?(?: my| the)? reminders?$") != null) return Cmd.RemindClear
        t.m("^(?:remind me|set (?:a |an )?reminder|add (?:a )?reminder|create (?:a )?reminder|new reminder|reminder)\\s*(.*)$")?.let {
            val body = it.groupValues[1].trim()
            val tp = TimeParse.extract(body, now)
            val text = (tp?.rest ?: body).replace(Regex("^(?:to|that|about|for)\\s+"), "").trim().ifEmpty { "your reminder" }
            return Cmd.Remind(text, tp?.whenMs)
        }

        // ---------------------------------------------------------------- messages
        t.m("^(?:send )?(?:a )?whatsapp(?: message)?(?: to)? (.+?)\\s*(?::|,| saying | say | that | and say | with message )\\s*(.+)$")?.let {
            return Cmd.WhatsApp(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        t.m("^(?:send|write)(?: a)? message to (.+?)(?: on whatsapp)?\\s*(?::|,| saying | that | say )\\s*(.+)$")?.let {
            return Cmd.WhatsApp(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        t.m("^(?:message|tell|text) (.+?) on whatsapp(?: that| saying|:)? (.+)$")?.let {
            return Cmd.WhatsApp(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        t.m("^(?:send )?(?:a )?(?:text|sms)(?: message)?(?: to)? (.+?)\\s*(?::|,| saying | that | say )\\s*(.+)$")?.let {
            return Cmd.Sms(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        t.m("^(?:message|msg) (.+?)\\s*(?::|,| saying | that | say )\\s*(.+)$")?.let {
            return Cmd.WhatsApp(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        t.m("^(?:open )?whatsapp(?: chat)?(?: with| of)? (.+)$")?.let {
            return Cmd.WhatsApp(it.groupValues[1].trim(), null)
        }
        t.m("^(?:send |write |compose |draft )?(?:an? )?(?:e-?mail|mail)(?: to)? (.+?)(?: (?:about|saying|that|regarding|with subject) (.+))?$")?.let {
            return Cmd.Email(it.groupValues[1].trim(), it.groupValues[2].trim().ifEmpty { null })
        }

        // ---------------------------------------------------------------- calls out
        t.m("^(?:make )?(?:a )?(?:phone )?call (?:to )?(.+)$|^(?:dial|ring|phone)(?: up)?(?: to)? (.+)$")?.let {
            val who = it.groupValues[1].ifEmpty { it.groupValues[2] }
            return Cmd.Call(who.trim())
        }

        // ---------------------------------------------------------------- alarms and timers
        if (t.contains("alarm") || t.contains("wake me")) {
            TimeParse.extract(t, now)?.let {
                val c = Calendar.getInstance()
                c.timeInMillis = it.whenMs
                return Cmd.Alarm(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
            }
        }
        if (t.contains("timer")) {
            fmtSecs(t)?.let { return Cmd.Timer(it) }
        }

        // ---------------------------------------------------------------- lists
        t.m("^(?:create|make|start|build|set up|open|new)(?: me)?(?: an?)?(?: new)?(?:\\s+(.*?))?\\s+list\\b(?:\\s+(?:called|named|for|of|with name))?\\s*(.*)$")?.let {
            val nm = listName(it.groupValues[2].ifBlank { it.groupValues[1] })
            return Cmd.ListCreate(nm)
        }
        t.m("^(?:remove|delete|take off|cross off|strike|tick off|check off) (.+?) (?:from|off|on) (?:my |the |our )?(.*?)\\s*(?:list|notes?)$")?.let {
            return Cmd.ListRemove(it.groupValues[1].trim(), listName(it.groupValues[2]))
        }
        t.m("^(?:add|put|append|include) (.+?) (?:to|on|in|into) (?:my |the |our |a )?(.*?)\\s*(?:list|notes?)$")?.let {
            return Cmd.ListAdd(splitItems(it.groupValues[1]), listName(it.groupValues[2]))
        }
        t.m("^add (.+?) to (?:my |the |our )?(shopping|grocery|groceries|todo|to-do|to do|tasks?|packing|wish|reading|movies?|watch)$")?.let {
            return Cmd.ListAdd(splitItems(it.groupValues[1]), listName(it.groupValues[2]))
        }
        if (t.m("^(?:what are|show|read|tell me|list)(?: me)?(?: all)?(?: of)?(?: my| the| our)? (?:lists|all lists)$|^what lists do i have$|^(?:my )?lists$") != null) return Cmd.ListAll
        t.m("^(?:what(?:'s| is)|show|read|open|tell me|display|give me)(?: me)?(?: what(?:'s| is))?(?: on| in)?(?: my| the| our)? ?(.*?)\\s*list$|^my (.*?)\\s*list$")?.let {
            return Cmd.ListShow(listName(it.groupValues[1].ifEmpty { it.groupValues[2] }))
        }
        if (t.m("^(?:clear|empty|wipe|reset)(?: out)? (?:my |the |our |all )?(?:items (?:in|on|from) )?(?:to-?do )?list$") != null) return Cmd.ListClear(null)
        t.m("^(?:clear|empty|wipe|reset)(?: out)? (?:my |the |our |all )?(.+?) list$")?.let {
            return Cmd.ListClear(listName(it.groupValues[1]))
        }
        t.m("^(?:delete|remove|destroy|get rid of) (?:my |the |our )?(.+?) list$")?.let {
            val n = listName(it.groupValues[1])
            return if (n == null) Cmd.ListClear(null) else Cmd.ListDelete(n)
        }
        if (t.m("^(?:delete|remove|clear|empty) (?:my |the |our )?list$") != null) return Cmd.ListClear(null)

        // ---------------------------------------------------------------- memory
        if (t.m("^(?:forget everything|clear (?:my |all )?(?:notes|memories|memory)|delete all (?:notes|memories))$") != null) return Cmd.ForgetAll
        t.m("^forget(?: about| that)? (.+)$|^(?:delete|remove) (?:the )?(?:note|memory) (?:about |that )?(.+)$")?.let {
            return Cmd.Forget(it.groupValues[1].ifEmpty { it.groupValues[2] })
        }
        t.m("^(?:remember|note down|note that|note|make a note(?: of| that)?|take a note(?: of| that)?|write down|keep in mind|don'?t forget|do not forget|save a note|add a note)(?: that| this| to)?:?\\s+(.+)$")?.let {
            return Cmd.Remember(it.groupValues[1].trim())
        }
        if (t.m("^(?:what do you (?:remember|know)|what did i (?:tell|ask) you to remember|what have i told you|recall|(?:read|show|list)(?: me)?(?: my| all)? (?:notes|memories|saved notes)|my notes|notes)$") != null) return Cmd.Recall("")
        t.m("^what do you (?:remember|know) about (.+)$|^(?:what|when|where) did i (?:tell|say to) you about (.+)$|^recall (.+)$|^do you (?:remember|know) (.+)$")?.let {
            return Cmd.Recall(it.groupValues.drop(1).firstOrNull { g -> g.isNotEmpty() } ?: "")
        }

        // ---------------------------------------------------------------- routines
        t.m("^(?:run|start|do|begin)(?: my)? (.+?) (?:routine|workflow|automation|mode)$")?.let { return Cmd.RunRoutine(it.groupValues[1]) }

        // ---------------------------------------------------------------- music
        if (t.m("^(?:play|resume)(?: the)?(?: music| song| songs| track| playback)?$|^press play$") != null) return Cmd.Media("play")
        if (t.m("^(?:pause|hold)(?: the)?(?: music| song| playback)?$|^stop (?:the )?(?:music|song|playback)$|^press pause$") != null) return Cmd.Media("pause")
        if (t.m("^(?:next|skip)(?: the)?(?: song| track)?$|^play (?:the )?next(?: song| track)$") != null) return Cmd.Media("next")
        if (t.m("^(?:previous|last)(?: song| track)?$|^go back to the previous(?: song| track)$|^play (?:the )?previous(?: song| track)$") != null) return Cmd.Media("previous")
        t.m("^(?:play|put on|start playing)(?: the)?(?: song| songs| music| track)? (.+?)(?: (?:on|in|using|with|from) (spotify|youtube music|yt music|youtube))?$")?.let {
            val q = it.groupValues[1].trim().replace(Regex("\\s+(?:song|songs|music|track|video)$"), "").trim()
            if (q.isNotEmpty()) return Cmd.Play(q, it.groupValues[2])
        }

        // ---------------------------------------------------------------- weather, maps, screen
        if (t.m("\\b(?:weather|forecast|temperature outside|how (?:hot|cold) is it)\\b|^(?:will|is) it (?:going to )?rain|^do i need an umbrella|^is it (?:hot|cold|sunny|raining)") != null &&
            t.m("^(?:search|google|play|open|set|call)\\b") == null
        ) {
            val place = t.m("\\b(?:in|at|for|of|near) ([a-z .'-]+?)(?: (?:today|tomorrow|now|tonight|right now|currently))?$")?.groupValues?.get(1)?.trim() ?: ""
            return Cmd.Weather(place, t.contains("tomorrow"))
        }
        t.m("^(?:navigate|take me|directions?|route|drive|get directions?|show directions?|guide me)(?: me)?(?: to| for)? (.+)$|^how (?:do i|to|can i) get to (.+)$")?.let {
            return Cmd.Navigate(it.groupValues[1].ifEmpty { it.groupValues[2] }.trim(), false)
        }
        t.m("^(?:find|show|locate|search for)(?: me)?(?: the)? nearest (.+)$|^(.+?) near me$")?.let {
            val w = it.groupValues[1].ifEmpty { it.groupValues[2] }.trim()
            if (w.isNotEmpty() && !w.startsWith("play")) return Cmd.Navigate(w + " near me", true)
        }
        if (t.m("^(?:read|what(?:'s| is) on|read out)(?: out)?(?: the| my| this)? screen(?: to me| out loud| aloud)?$|^what am i looking at$|^read (?:this|the) (?:page|message|article|text)(?: to me| out loud| aloud)?$|^what(?:'s| is) on screen$") != null) return Cmd.ReadScreen(false)
        if (t.m("^(?:summari[sz]e|sum up|give me a summary of|explain)(?: this| the| my)?(?: screen| page| article| message| text| app| chat)?$|^what(?:'s| is) this (?:page|screen|article) about$") != null) return Cmd.ReadScreen(true)

        // ---------------------------------------------------------------- settings pages and screen control
        t.m("^(?:open |show |go to )?(wifi|bluetooth|battery|display|sound|location|storage|apps|accessibility|date|language|network|nfc|developer|security|privacy|notification|data usage|hotspot|vpn|about phone|mobile network|sim)s? settings$|^(?:open |show )settings$")?.let {
            return Cmd.OpenSettings(it.groupValues[1].ifEmpty { "main" })
        }
        if (t.m("^scroll down$|^swipe up$|^page down$") != null) return Cmd.Scroll(true)
        if (t.m("^scroll up$|^swipe down$|^page up$") != null) return Cmd.Scroll(false)
        t.m("^(?:type|dictate)\\s+(.+)$")?.let { return Cmd.TypeText(raw.trim().replace(Regex("^(?i)(?:hey |ok |okay )?(?:$NAMES)?[, ]*(?:please )?(?:type|dictate)\\s+"), "")) }
        t.m("^(?:tap|click|press|touch|hit)(?: on)?(?: the)?(?: button)? (.+?)(?: button)?$")?.let { return Cmd.Tap(it.groupValues[1].trim()) }

        // ---------------------------------------------------------------- apps
        t.m("^(?:open|launch|start|run|go to)(?: the)?(?: app)? (.+)$")?.let { return Cmd.OpenApp(it.groupValues[1].trim()) }

        // ---------------------------------------------------------------- web
        t.m("^(?:search|google|look up|lookup|find)(?: for| about)? (.+?)(?: (?:on|in) (?:google|the web|the internet|web))?$")?.let {
            return Cmd.Search(it.groupValues[1].trim())
        }
        t.m("^(?:search )?(?:the )?(?:web|internet) for (.+)$")?.let { return Cmd.Search(it.groupValues[1].trim()) }

        // ---------------------------------------------------------------- maths and units
        Calc.convert(t)?.let { return Cmd.Calc(it) }
        Calc.answer(t)?.let { return Cmd.Calc(it) }

        // ---------------------------------------------------------------- personal questions are answered from saved notes, never the web
        t.m("^(?:when|what|where|who|which|how many|how much)(?:'s| is| are| was| were| do| did| does)? ?(.*\\bmy\\b.*)$")?.let {
            return Cmd.Recall(it.groupValues[1].trim())
        }

        return Cmd.Ask(raw.trim(), detail)
    }
}
