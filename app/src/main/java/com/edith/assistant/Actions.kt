package com.edith.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CallLog
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Carries out commands on the phone. Always called from a background thread. */
object Actions {
    private fun reply(s: String) = Brain.Reply(s)

    fun run(ctx: Context, cmd: Cmd): Brain.Reply = try {
        dispatch(ctx, cmd)
    } catch (e: SecurityException) {
        reply("Android blocked that. Open the Setup tab and grant the missing permission.")
    } catch (e: Exception) {
        reply("That didn't work: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun launch(ctx: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (EdithAccessibilityService.instance ?: ctx).startActivity(intent)
    }

    private fun dispatch(ctx: Context, cmd: Cmd): Brain.Reply = when (cmd) {
        is Cmd.Call -> reply(call(ctx, cmd.who))
        is Cmd.Answer -> reply(answer(ctx))
        is Cmd.HangUp -> reply(hangUp(ctx))
        is Cmd.WhatsApp -> reply(whatsapp(ctx, cmd.who, cmd.msg))
        is Cmd.Sms -> reply(sms(ctx, cmd.who, cmd.msg))
        is Cmd.Email -> reply(email(ctx, cmd.who, cmd.body))
        is Cmd.Toggle -> reply(toggle(ctx, cmd.what, cmd.on))
        is Cmd.Level -> reply(level(ctx, cmd.what, cmd.value))
        is Cmd.Step -> reply(step(ctx, cmd.what, cmd.up))
        is Cmd.Mute -> reply(mute(ctx, cmd.on))
        is Cmd.Ring -> reply(ring(ctx, cmd.mode))
        is Cmd.Media -> reply(media(ctx, cmd.key))
        is Cmd.Play -> reply(play(ctx, cmd.query, cmd.app))
        is Cmd.OpenApp -> reply(openApp(ctx, cmd.name))
        is Cmd.OpenSettings -> reply(openSettings(ctx, cmd.page))
        is Cmd.Nav -> reply(nav(ctx, cmd.action))
        is Cmd.Camera -> reply(camera(ctx, cmd.video))
        is Cmd.Navigate -> reply(navigate(ctx, cmd.place, cmd.search))
        is Cmd.Alarm -> reply(alarm(ctx, cmd.hour, cmd.minute))
        is Cmd.Timer -> reply(timer(ctx, cmd.seconds))
        is Cmd.Info -> reply(info(ctx, cmd.kind))
        is Cmd.ListCreate -> listCreate(cmd.name)
        is Cmd.ListDelete -> reply(listDelete(cmd.name))
        is Cmd.ListAdd -> reply(listAdd(cmd.items, cmd.list))
        is Cmd.ListShow -> reply(listShow(cmd.list))
        is Cmd.ListAll -> reply(listAll())
        is Cmd.ListRemove -> reply(listRemove(cmd.text, cmd.list))
        is Cmd.ListClear -> reply(listClear(cmd.list))
        is Cmd.Remember -> reply(remember(ctx, cmd.text))
        is Cmd.Recall -> reply(recall(cmd.query))
        is Cmd.Forget -> reply(forget(cmd.text))
        is Cmd.ForgetAll -> { Store.saveMemos(emptyList()); reply("I've cleared all my notes.") }
        is Cmd.Remind -> remind(ctx, cmd.text, cmd.whenMs)
        is Cmd.RemindList -> reply(remindList())
        is Cmd.RemindClear -> reply("Cancelled ${Reminders.clear(ctx)} reminders.")
        is Cmd.Weather -> Brain.weather(cmd.place.ifBlank { Store.city }, cmd.tomorrow)
        is Cmd.Calc -> reply(cmd.answer)
        is Cmd.ReadScreen -> readScreen(cmd.summarize)
        is Cmd.TypeText -> reply(typeText(cmd.text))
        is Cmd.Tap -> reply(tap(cmd.label))
        is Cmd.Scroll -> reply(scroll(cmd.down))
        is Cmd.RunRoutine -> reply(routine(ctx, cmd.name))
        is Cmd.Chat -> reply(chat(ctx, cmd.kind))
        is Cmd.Fun -> reply(fun_(cmd))
        is Cmd.Help -> reply(HELP)
        is Cmd.Search -> Brain.search(cmd.q)
        is Cmd.Ask -> Brain.answer(cmd.text, cmd.detail)
        else -> reply("Okay.")
    }

    // ---------------- calls ----------------
    private fun call(ctx: Context, who: String): String {
        val hit = Contacts.find(ctx, who) ?: return "I couldn't find $who in your contacts."
        if (!has(ctx, Manifest.permission.CALL_PHONE)) return "I need the Phone permission. Open the Setup tab."
        launch(ctx, Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(hit.number))))
        return "Calling ${hit.name}."
    }

    private fun answer(ctx: Context): String {
        if (!has(ctx, Manifest.permission.ANSWER_PHONE_CALLS)) return "I need the Phone permission to answer calls. Open the Setup tab."
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        tm.acceptRingingCall()
        return "Answered."
    }

    private fun hangUp(ctx: Context): String {
        if (!has(ctx, Manifest.permission.ANSWER_PHONE_CALLS)) return "I need the Phone permission to end calls. Open the Setup tab."
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        return if (Build.VERSION.SDK_INT >= 28 && tm.endCall()) "Call ended." else "There's no call to end."
    }

    // ---------------- messages ----------------
    private fun waNumber(raw: String): String {
        var d = raw.replace(Regex("[^\\d+]"), "")
        if (d.startsWith("+")) return d.substring(1)
        if (d.startsWith("00")) return d.substring(2)
        if (d.startsWith("0")) d = d.substring(1)
        return if (d.length <= 10) Store.country + d else d
    }

    private fun whatsapp(ctx: Context, who: String, msg: String?): String {
        val hit = Contacts.find(ctx, who) ?: return "I couldn't find $who in your contacts."
        val num = waNumber(hit.number)
        val uri = "https://wa.me/$num" + (if (msg != null) "?text=" + Uri.encode(msg) else "")
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(ctx, it) }
            ?: return "WhatsApp isn't installed on this phone."
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg)
        launch(ctx, i)
        if (msg == null) return "Opened your chat with ${hit.name}."
        Thread.sleep(3500)
        val svc = EdithAccessibilityService.instance
            ?: return "I opened the chat with ${hit.name} and typed your message. Turn on my Accessibility service in Setup so I can press Send for you."
        var sent = svc.clickMatching(Regex("^send$"))
        if (!sent) { Thread.sleep(1200); sent = svc.clickMatching(Regex("^send$")) }
        return if (sent) "Sent your WhatsApp message to ${hit.name}." else "I opened the chat with ${hit.name} but couldn't find the Send button. Please tap it."
    }

    private fun sms(ctx: Context, who: String, msg: String): String {
        val hit = Contacts.find(ctx, who) ?: return "I couldn't find $who in your contacts."
        if (!has(ctx, Manifest.permission.SEND_SMS)) return "I need the SMS permission. Open the Setup tab."
        val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
        val parts = sm.divideMessage(msg)
        sm.sendMultipartTextMessage(hit.number, null, parts, null, null)
        return "Text message sent to ${hit.name}."
    }

    // ---------------- switches ----------------
    private fun installed(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun toggle(ctx: Context, what: String, on: Boolean): String = when (what) {
        "torch" -> torch(ctx, on)
        "dnd" -> dnd(ctx, on)
        "wifi" -> viaSettings(ctx, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi", Regex("wi-?fi|use wi"), on)
        "bluetooth" -> viaSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth", Regex("bluetooth"), on)
        "data" -> viaSettings(ctx, Settings.ACTION_DATA_ROAMING_SETTINGS, "Mobile data", Regex("mobile data|cellular data|data"), on)
        "airplane" -> viaSettings(ctx, Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Airplane mode", Regex("airplane|flight"), on)
        "location" -> viaSettings(ctx, Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Location", Regex("use location|location"), on)
        "saver" -> viaSettings(ctx, Settings.ACTION_BATTERY_SAVER_SETTINGS, "Battery saver", Regex("battery saver|use battery saver|power saving"), on)
        "hotspot" -> hotspot(ctx, on)
        "rotate" -> rotate(ctx, on)
        else -> "I can't switch $what."
    }

    private fun torch(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "This phone has no flashlight."
        cm.setTorchMode(id, on)
        return "Torch is ${if (on) "on" else "off"}."
    }

    private fun dnd(ctx: Context, on: Boolean): String {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            launch(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return "Allow Do Not Disturb access for me, then ask again."
        }
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
        return "Do not disturb is ${if (on) "on" else "off"}."
    }

    /** Android no longer lets apps flip Wi-Fi/Bluetooth directly, so open the settings page and press the switch. */
    private fun viaSettings(ctx: Context, action: String, label: String, rx: Regex, on: Boolean): String {
        val svc = EdithAccessibilityService.instance
        launch(ctx, Intent(action))
        if (svc == null) return "I opened the $label settings. Turn on my Accessibility service in Setup and I can flip the switch myself."
        Thread.sleep(1500)
        val found = svc.setSwitch(rx, on)
        Thread.sleep(600)
        svc.perform(AccessibilityService.GLOBAL_ACTION_BACK)
        return if (found == null) "I opened $label settings but couldn't find the switch." else "$label is now ${if (on) "on" else "off"}."
    }

    // ---------------- volume, brightness ----------------
    private fun audio(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun level(ctx: Context, what: String, value: Int): String {
        if (what == "brightness") {
            if (!Settings.System.canWrite(ctx)) {
                launch(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                return "Allow me to change system settings, then ask again."
            }
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, Math.round(value * 255f / 100f))
            return "Brightness set to $value percent."
        }
        val am = audio(ctx)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(value * am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 100f), AudioManager.FLAG_SHOW_UI)
        return "Volume set to $value percent."
    }

    private fun step(ctx: Context, what: String, up: Boolean): String {
        if (what == "brightness") {
            if (!Settings.System.canWrite(ctx)) return level(ctx, what, 50)
            val cur = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            return level(ctx, what, (Math.round(cur * 100f / 255f) + if (up) 20 else -20).coerceIn(0, 100))
        }
        val am = audio(ctx)
        repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
        return if (up) "Volume up." else "Volume down."
    }

    private fun mute(ctx: Context, on: Boolean): String {
        audio(ctx).adjustStreamVolume(AudioManager.STREAM_MUSIC, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        return if (on) "Muted." else "Unmuted."
    }

    // ---------------- music ----------------
    private fun mediaKey(ctx: Context, code: Int) {
        val am = audio(ctx)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun media(ctx: Context, key: String): String {
        val code = when (key) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            else -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        mediaKey(ctx, code)
        return when (key) { "play" -> "Playing."; "pause" -> "Paused."; "next" -> "Next song."; else -> "Previous song." }
    }

    private const val SPOTIFY = "com.spotify.music"
    private const val YT_MUSIC = "com.google.android.apps.youtube.music"
    private const val YOUTUBE = "com.google.android.youtube"

    private val musicApps = linkedMapOf(
        "spotify" to SPOTIFY,
        "youtube music" to YT_MUSIC,
        "yt music" to YT_MUSIC,
        "youtube" to YOUTUBE
    )

    /**
     * Opens the music app's search for the song, then (with the Accessibility service) taps the first result
     * that matches the words you said and presses Play. It never presses Play blindly, because that would
     * resume whatever played last.
     */
    private fun play(ctx: Context, query: String, app: String): String {
        val want = app.ifBlank { Store.music }.lowercase().trim()
        val order = ArrayList<Pair<String, String>>()
        musicApps[want]?.let { order.add(want to it) }
        for ((n, p) in musicApps) if (n != "yt music" && order.none { it.second == p }) order.add(n to p)
        val svc = EdithAccessibilityService.instance
        for ((name, pkg) in order) {
            if (!installed(ctx, pkg)) continue
            val label = if (pkg == SPOTIFY) "Spotify" else if (pkg == YT_MUSIC) "YouTube Music" else "YouTube"
            val uri = when (pkg) {
                SPOTIFY -> "spotify:search:" + Uri.encode(query)
                YT_MUSIC -> "https://music.youtube.com/search?q=" + Uri.encode(query)
                else -> "https://www.youtube.com/results?search_query=" + Uri.encode(query)
            }
            try {
                launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg))
            } catch (e: Exception) {
                continue
            }
            if (svc == null) return "I opened $label and searched for $query. Turn on my Accessibility service in Setup and I can press the song for you."
            val title = svc.pickAndPlay(pkg, query)
                ?: return "I searched $label for $query but I didn't see a matching song on screen. Try saying the song and artist name."
            return if (svc.isMusicPlaying()) "Playing $title on $label." else "I opened $title on $label but couldn't confirm it started. Tap play if it's paused."
        }
        launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))))
        return "I opened YouTube results for $query. Install Spotify or YouTube Music and I can start songs directly."
    }

    // ---------------- apps & navigation ----------------
    private fun openApp(ctx: Context, name: String): String {
        val q = name.lowercase().trim()
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        var bestPkg: String? = null
        var bestLabel = ""
        var best = 0
        for (ri in apps) {
            val label = ri.loadLabel(pm).toString()
            val l = label.lowercase()
            val s = when {
                l == q -> 100
                l.startsWith(q) -> 80
                l.contains(q) -> 60
                l.length >= 3 && q.contains(l) -> 50
                else -> 0
            }
            if (s > best) { best = s; bestPkg = ri.activityInfo.packageName; bestLabel = label }
        }
        if (bestPkg != null) {
            val i = pm.getLaunchIntentForPackage(bestPkg) ?: return "I couldn't open $bestLabel."
            launch(ctx, i)
            return "Opening $bestLabel."
        }
        if (Regex("^[a-z0-9.-]+\\.(com|in|org|net|io|co|app)(/.*)?$").matches(q.replace(" ", ""))) {
            launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://" + q.replace(" ", ""))))
            return "Opening $q."
        }
        return "I couldn't find an app called $name."
    }

    private fun nav(ctx: Context, action: String): String {
        if (action == "quick" || action == "notifications" || action == "home" || action == "back" || action == "recents" || action == "lock" || action == "screenshot") {
            val svc = EdithAccessibilityService.instance
                ?: return "Turn on my Accessibility service in Setup so I can control the screen."
            val a = when (action) {
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                "quick" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                "lock" -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else return "Locking by voice needs Android 9 or newer."
                else -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT else return "Screenshots by voice need Android 9 or newer."
            }
            svc.perform(a)
            return "Done."
        }
        return "I can't do that."
    }

    // ---------------- alarms, info, lists ----------------
    private fun alarm(ctx: Context, h: Int, m: Int): String {
        launch(ctx, Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        return "Alarm set for ${String.format(Locale.ENGLISH, "%d:%02d", if (h % 12 == 0) 12 else h % 12, m)} ${if (h >= 12) "PM" else "AM"}."
    }

    private fun timer(ctx: Context, secs: Int): String {
        launch(ctx, Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        return if (secs >= 60) "Timer set for ${secs / 60} minutes." else "Timer set for $secs seconds."
    }

    private fun batteryText(ctx: Context): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0) level * 100 / scale else (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery is at $pct percent" + (if (charging) " and charging." else ".")
    }

    private fun storageText(): String {
        val st = StatFs(Environment.getDataDirectory().path)
        val free = st.availableBytes / 1_000_000_000.0
        val total = st.totalBytes / 1_000_000_000.0
        return String.format(Locale.ENGLISH, "You have %.1f GB free out of %.0f GB storage.", free, total)
    }

    private fun ramText(ctx: Context): String {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return String.format(Locale.ENGLISH, "%.1f GB of memory is free out of %.1f GB.", mi.availMem / 1e9, mi.totalMem / 1e9)
    }

    private fun networkText(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return when {
            caps == null -> "You're offline."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "You're connected to Wi-Fi."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "You're on mobile data."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "You're connected by ethernet."
            else -> "You're online."
        }
    }

    private fun missedCalls(ctx: Context): String {
        if (!has(ctx, Manifest.permission.READ_CALL_LOG)) return "I need the Phone permission to see your call log. Open the Setup tab."
        val out = ArrayList<String>()
        val c = ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
            CallLog.Calls.TYPE + "=?", arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
            CallLog.Calls.DATE + " DESC"
        )
        c?.use {
            while (it.moveToNext() && out.size < 3) {
                val name = it.getString(1)
                val who = if (!name.isNullOrBlank()) name else (it.getString(0) ?: "an unknown number")
                out.add(who + " at " + SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(it.getLong(2))))
            }
        }
        return if (out.isEmpty()) "You have no missed calls." else "Missed calls: " + out.joinToString("; ") + "."
    }

    private fun info(ctx: Context, kind: String): String = when (kind) {
        "time" -> "It's " + SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
        "date" -> "Today is " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date())
        "storage" -> storageText()
        "ram" -> ramText(ctx)
        "network" -> networkText(ctx)
        "missed" -> missedCalls(ctx)
        "status" -> batteryText(ctx) + " " + networkText(ctx) + " " + storageText() + " " + ramText(ctx)
        else -> batteryText(ctx)
    }

    // ---------------- lists ----------------
    private fun key(name: String?): String = name?.lowercase()?.trim().takeUnless { it.isNullOrEmpty() } ?: Store.DEFAULT_LIST

    private fun findList(all: Map<String, List<String>>, name: String?): String? {
        val k = key(name)
        return all.keys.firstOrNull { it == k } ?: all.keys.firstOrNull { it.contains(k) || k.contains(it) }
    }

    private fun niceName(k: String) = if (k == Store.DEFAULT_LIST) "list" else "$k list"

    private fun listCreate(name: String?): Brain.Reply {
        if (name.isNullOrBlank()) {
            return Brain.Reply("What should I call the list?", ask = { answer ->
                val n = answer.trim().trimEnd('.').lowercase().replace(Regex("\\s+list$"), "")
                if (n.isEmpty()) Brain.Reply("Okay, no list created.") else listCreate(n)
            })
        }
        val all = Store.lists()
        val k = name.lowercase().trim()
        if (all.containsKey(k)) return Brain.Reply("You already have a $k list.")
        all[k] = ArrayList()
        Store.saveLists(all)
        return Brain.Reply("Created your $k list. Say add milk to my $k list.")
    }

    private fun listDelete(name: String): String {
        val all = Store.lists()
        val k = findList(all, name) ?: return "I couldn't find a $name list."
        all.remove(k)
        Store.saveLists(all)
        return "Deleted your ${niceName(k)}."
    }

    private fun listAdd(items: List<String>, name: String?): String {
        if (items.isEmpty()) return "What should I add?"
        val all = Store.lists()
        val k = findList(all, name) ?: key(name)
        val created = !all.containsKey(k)
        val l = all.getOrPut(k) { ArrayList() }
        l.addAll(items)
        Store.saveLists(all)
        return "Added " + items.joinToString(" and ") + " to your ${niceName(k)}." + (if (created && k != Store.DEFAULT_LIST) " I made that list for you." else "")
    }

    private fun listShow(name: String?): String {
        val all = Store.lists()
        val k = findList(all, name) ?: return if (name == null) "Your list is empty." else "You don't have a $name list yet. Say create a $name list."
        val l = all[k] ?: return "Your list is empty."
        return if (l.isEmpty()) "Your ${niceName(k)} is empty." else "Your ${niceName(k)} has ${l.size} ${if (l.size == 1) "item" else "items"}: " + l.joinToString(", ") + "."
    }

    private fun listAll(): String {
        val all = Store.lists().filter { it.value.isNotEmpty() || it.key != Store.DEFAULT_LIST }
        if (all.isEmpty()) return "You don't have any lists yet. Say create a shopping list."
        return "You have ${all.size} lists: " + all.entries.joinToString(", ") { it.key.removePrefix("my ") + " with " + it.value.size }
    }

    private fun listRemove(text: String, name: String?): String {
        val all = Store.lists()
        val words = text.lowercase().split(" ").filter { it.length > 2 }
        fun idx(l: List<String>): Int =
            l.indexOfFirst { it.lowercase().contains(text.lowercase()) }.takeIf { it >= 0 }
                ?: l.indexOfFirst { item -> words.isNotEmpty() && words.count { item.lowercase().contains(it) } * 10 >= words.size * 6 }
        val named = findList(all, name)
        val candidates = if (named != null) listOf(named) else all.keys.toList()
        for (k in candidates) {
            val l = all[k] ?: continue
            val i = idx(l)
            if (i >= 0) {
                val gone = l.removeAt(i)
                Store.saveLists(all)
                return "Removed $gone from your ${niceName(k)}."
            }
        }
        return "I couldn't find $text on your list."
    }

    private fun listClear(name: String?): String {
        val all = Store.lists()
        val k = findList(all, name) ?: return "That list is already empty."
        all[k] = ArrayList()
        Store.saveLists(all)
        return "Your ${niceName(k)} is cleared."
    }

    // ---------------- memory ----------------
    private val stop = setOf("my", "the", "is", "are", "was", "were", "when", "what", "where", "who", "which", "date", "of", "on", "a", "an", "to", "do", "you", "remember", "about", "did", "does", "i", "me", "tell", "for", "and", "time", "how", "many", "much")

    private fun tokens(q: String): List<String> =
        q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in stop }

    private fun remember(ctx: Context, text: String): String {
        val l = Store.memos()
        l.add(Store.Memo(text.trim(), System.currentTimeMillis()))
        Store.saveMemos(l)
        val t = TimeParse.extract(text)
        if (t != null && t.hasDate && t.whenMs > System.currentTimeMillis() + 60_000) {
            Reminders.add(ctx, text.trim(), t.whenMs)
            return "Okay, I'll remember that, and I'll remind you on " + Reminders.whenText(t.whenMs) + "."
        }
        return "Okay, I'll remember that."
    }

    private fun recall(query: String): String {
        val memos = Store.memos()
        val tk = tokens(query)
        if (query.isBlank() || tk.isEmpty()) {
            if (memos.isEmpty()) return "I don't have any notes yet. Say remember, then what you want me to keep."
            return "I remember ${memos.size} ${if (memos.size == 1) "thing" else "things"}: " + memos.takeLast(8).joinToString("; ") { it.text } + "."
        }
        val scored = memos.map { m -> m to tk.count { m.text.lowercase().contains(it) } }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (scored.isNotEmpty()) return "You told me: " + scored.take(2).joinToString(". ") { it.first.text } + "."
        for ((k, l) in Store.lists()) {
            val hit = l.filter { item -> tk.any { item.lowercase().contains(it) } }
            if (hit.isNotEmpty()) return "On your ${niceName(k)}: " + hit.joinToString(", ") + "."
        }
        return "I don't have anything saved about that. Say remember, then what you want me to keep."
    }

    private fun forget(text: String): String {
        val l = Store.memos()
        val tk = tokens(text)
        val i = l.indexOfFirst { it.text.lowercase().contains(text.lowercase()) }.takeIf { it >= 0 }
            ?: l.indexOfFirst { m -> tk.isNotEmpty() && tk.all { m.text.lowercase().contains(it) } }
        if (i < 0) return "I couldn't find a note about $text."
        val gone = l.removeAt(i)
        Store.saveMemos(l)
        return "Forgot: ${gone.text}."
    }

    // ---------------- reminders ----------------
    private fun remind(ctx: Context, text: String, whenMs: Long?): Brain.Reply {
        if (whenMs == null) {
            return Brain.Reply("When should I remind you?", ask = { answer ->
                val t = TimeParse.extract(answer)
                if (t == null) Brain.Reply("Sorry, I didn't catch a time. Say something like in 10 minutes, or tomorrow at 9 am.")
                else remind(ctx, text, t.whenMs)
            })
        }
        if (whenMs <= System.currentTimeMillis() + 5000) return Brain.Reply("That time has already passed.")
        Reminders.add(ctx, text, whenMs)
        return Brain.Reply("Okay, I'll remind you to $text at " + Reminders.whenText(whenMs) + ".")
    }

    private fun remindList(): String {
        val l = Store.reminders().sortedBy { it.at }
        if (l.isEmpty()) return "You have no reminders."
        return "You have ${l.size} ${if (l.size == 1) "reminder" else "reminders"}: " + l.joinToString("; ") { it.text + " at " + Reminders.whenText(it.at) } + "."
    }

    private fun routine(ctx: Context, name: String): String {
        val steps = Store.routines()[name.lowercase().trim()] ?: return "I don't have a routine called $name."
        val out = ArrayList<String>()
        for (s in steps) {
            val c = Parser.parse(s)
            if (c.sensitive) { out.add("skipped '$s' (routines can't call or message)"); continue }
            out.add(run(ctx, c).text)
            Thread.sleep(800)
        }
        return "Ran $name. " + out.joinToString(" ")
    }

    // ---------------- extra phone controls ----------------
    private fun hotspot(ctx: Context, on: Boolean): String {
        val svc = EdithAccessibilityService.instance
        try {
            launch(ctx, Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"))
        } catch (e: Exception) {
            launch(ctx, Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
        if (svc == null) return "I opened the hotspot settings. Turn on my Accessibility service in Setup and I can flip the switch myself."
        Thread.sleep(1500)
        val found = svc.setSwitch(Regex("hotspot|tethering"), on)
        Thread.sleep(600)
        svc.perform(AccessibilityService.GLOBAL_ACTION_BACK)
        return if (found == null) "I opened the hotspot settings but couldn't find the switch. Please tap it." else "Hotspot is now ${if (on) "on" else "off"}."
    }

    private fun rotate(ctx: Context, on: Boolean): String {
        if (!Settings.System.canWrite(ctx)) {
            launch(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            return "Allow me to change system settings, then ask again."
        }
        Settings.System.putInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0)
        return "Auto rotate is ${if (on) "on" else "off"}."
    }

    private fun ring(ctx: Context, mode: String): String {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mode == "silent" && !nm.isNotificationPolicyAccessGranted) {
            launch(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return "Allow Do Not Disturb access for me, then ask again."
        }
        audio(ctx).ringerMode = when (mode) {
            "silent" -> AudioManager.RINGER_MODE_SILENT
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return "Phone is on $mode mode."
    }

    private fun openSettings(ctx: Context, page: String): String {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "date" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "privacy" -> Settings.ACTION_PRIVACY_SETTINGS
            "vpn" -> Settings.ACTION_VPN_SETTINGS
            "about phone" -> Settings.ACTION_DEVICE_INFO_SETTINGS
            "network", "mobile network", "sim", "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            "data usage" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        launch(ctx, Intent(action))
        return if (page == "main") "Opening Settings." else "Opening $page settings."
    }

    private fun camera(ctx: Context, video: Boolean): String {
        launch(ctx, Intent(if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE))
        return if (video) "Camera is ready. Press record." else "Camera is ready. Press the shutter."
    }

    private fun navigate(ctx: Context, place: String, search: Boolean): String {
        val uri = if (search) "geo:0,0?q=" + Uri.encode(place) else "google.navigation:q=" + Uri.encode(place)
        try {
            launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        } catch (e: Exception) {
            launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(place))))
        }
        return if (search) "Showing $place on the map." else "Starting navigation to $place."
    }

    private fun email(ctx: Context, who: String, body: String?): String {
        val addr = if (who.contains("@")) who.replace(" ", "") else Contacts.email(ctx, who)
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + (addr ?: "")))
            .putExtra(Intent.EXTRA_SUBJECT, body?.take(40) ?: "")
            .putExtra(Intent.EXTRA_TEXT, body ?: "")
        launch(ctx, i)
        return if (addr == null) "I opened a new email, but I couldn't find an address for $who. Please add it." else "I opened an email draft to $who. Tap send when you're ready."
    }

    // ---------------- reading and driving the screen ----------------
    private fun readScreen(summarize: Boolean): Brain.Reply {
        val svc = EdithAccessibilityService.instance ?: return reply("Turn on my Accessibility service in Setup so I can read the screen.")
        val t = svc.screenText(3500) ?: return reply("I'm looking at my own app. Open the page you want read, then say Hey ${Store.name}, read the screen.")
        if (t.isBlank()) return reply("I couldn't find any readable text on this screen.")
        return if (summarize) Brain.summarize(t) else reply(t)
    }

    private fun typeText(text: String): String {
        val svc = EdithAccessibilityService.instance ?: return "Turn on my Accessibility service in Setup so I can type for you."
        return if (svc.typeText(text)) "Typed it." else "I couldn't find a text box. Tap the box first, then ask again."
    }

    private fun tap(label: String): String {
        val svc = EdithAccessibilityService.instance ?: return "Turn on my Accessibility service in Setup so I can tap for you."
        return if (svc.clickMatching(Regex(Regex.escape(label.lowercase())))) "Tapped $label." else "I couldn't find $label on the screen."
    }

    private fun scroll(down: Boolean): String {
        val svc = EdithAccessibilityService.instance ?: return "Turn on my Accessibility service in Setup so I can scroll."
        return if (svc.scroll(down)) "Scrolled ${if (down) "down" else "up"}." else "There's nothing to scroll here."
    }

    // ---------------- small talk and fun ----------------
    private val HELP = "I can make and answer calls, send WhatsApp messages and texts, play songs, and control Wi-Fi, Bluetooth, torch, volume and brightness. " +
        "I keep named lists, notes and reminders, tell you the weather, do maths and unit conversions, read and summarise your screen, type and tap for you, and answer questions from the web. " +
        "Try: create a shopping list. Remind me to call mom at 5 pm. Play Believer on Spotify. What's the weather in Chennai? Or how is my phone."

    private fun chat(ctx: Context, kind: String): String = when (kind) {
        "morning" ->
            if (Store.routines().containsKey("good morning")) "Good morning! " + routine(ctx, "good morning") else "Good morning! How can I help?"
        "afternoon" -> "Good afternoon! How can I help?"
        "evening" -> "Good evening! How can I help?"
        "night" -> "Good night! Sleep well."
        "how" -> "I'm doing great, thanks for asking. What can I do for you?"
        "who" -> "I'm ${Store.name}, your personal AI on this phone. Say help to hear what I can do."
        "thanks" -> "You're welcome!"
        else -> "Hello! How can I help?"
    }

    private val jokes = listOf(
        "Why do programmers prefer dark mode? Because light attracts bugs.",
        "I told my phone I needed space. It showed me my storage.",
        "Why did the smartphone go to therapy? It had too many unresolved notifications.",
        "I would tell you a UDP joke, but you might not get it.",
        "Why was the computer cold? It left its Windows open."
    )

    private fun fun_(c: Cmd.Fun): String = when (c.kind) {
        "joke" -> jokes.random()
        "coin" -> "It's " + (if (kotlin.random.Random.nextBoolean()) "heads." else "tails.")
        "dice" -> "You rolled a " + (1..6).random() + "."
        else -> "Your number is " + (c.a..c.b).random() + "."
    }
}
