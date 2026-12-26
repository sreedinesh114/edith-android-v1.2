package com.edith.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.sin

private val Cyan = Color(0xFF38D6FF)
private val Violet = Color(0xFF7C6CFF)
private val Green = Color(0xFF3DDC97)
private val Ink = Color(0xFFE8EEFA)
private val Muted = Color(0xFF8B97B0)
private val Panel = Color(0xFF11162A)

@Composable
fun EdithTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Cyan, secondary = Violet, background = Color(0xFF060810), surface = Panel,
            onPrimary = Color(0xFF00121A), onBackground = Ink, onSurface = Ink
        ),
        content = content
    )
}

@Composable
fun EdithRoot(tick: Int, requestPerms: (Array<String>) -> Unit, onMic: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Home" to "🎙", "Notes" to "📝", "Setup" to "✅", "Routines" to "⚡", "Settings" to "⚙")
    Scaffold(
        containerColor = Color(0xFF060810),
        bottomBar = {
            NavigationBar(containerColor = Panel) {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(icon) }, label = { Text(label) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(onMic)
                1 -> NotesScreen()
                2 -> SetupScreen(tick, requestPerms)
                3 -> RoutinesScreen()
                else -> SettingsScreen(requestPerms)
            }
        }
    }
}

// ---------------------------------------------------------------- Home
@Composable
fun Orb(state: Assistant.State, level: Float, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "orb")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val (c1, c2) = when (state) {
        Assistant.State.LISTENING -> Cyan to Violet
        Assistant.State.THINKING -> Violet to Color(0xFFB06CFF)
        Assistant.State.SPEAKING -> Green to Cyan
        else -> Cyan to Violet
    }
    Canvas(modifier) {
        val r = size.minDimension / 2
        val breathe = (sin(phase * 2 * PI).toFloat() * 0.04f)
        val core = r * (0.5f + breathe + level * 0.18f)
        drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = 0.35f), Color.Transparent), center, r), r, center)
        for (i in 0..2) {
            val p = (phase + i / 3f) % 1f
            drawCircle(c1.copy(alpha = (1f - p) * 0.28f), core * (1.05f + p * 0.7f), center, style = Stroke(width = 3f))
        }
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), c1, c2), Offset(center.x - core * 0.3f, center.y - core * 0.35f), core * 1.5f), core, center)
    }
}

@Composable
fun HomeScreen(onMic: () -> Unit) {
    val ctx = LocalContext.current
    val st = Assistant.state.value
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(Assistant.messages.size) {
        if (Assistant.messages.isNotEmpty()) list.animateScrollToItem(Assistant.messages.size - 1)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Text(Store.name.uppercase(), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text("Your Personal AI. Your Digital World.", color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Box(Modifier.fillMaxWidth().height(170.dp).clickable { onMic() }, contentAlignment = Alignment.Center) {
            Orb(st, Assistant.level.value, Modifier.size(170.dp))
        }
        Text(
            when (st) {
                Assistant.State.LISTENING -> Assistant.partial.value.ifBlank { "Listening…" }
                Assistant.State.THINKING -> "Thinking…"
                Assistant.State.SPEAKING -> "Speaking… tap the orb to stop"
                else -> "Tap the orb or say \"Hey ${Store.name}\""
            },
            color = if (st == Assistant.State.IDLE) Muted else Cyan, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
        )
        if (Store.wake && Assistant.lastHeard.value.isNotBlank()) {
            Text(Assistant.lastHeard.value, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        val chips = listOf(
            "What can you do" to "help", "Weather" to "what's the weather", "Phone status" to "how is my phone",
            "My lists" to "show my lists", "Reminders" to "show my reminders", "Torch on" to "turn on the torch",
            "Torch off" to "turn off the torch", "Wi-Fi on" to "turn on wifi", "Bluetooth on" to "turn on bluetooth",
            "Pause" to "pause", "Play" to "play", "Latest news" to "search latest news today"
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(chips) { (label, say) -> AssistChip(onClick = { Assistant.quick(say) }, label = { Text(label) }) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Assistant.messages) { m -> Bubble(m) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Ask ${Store.name} anything…") }, singleLine = true, shape = RoundedCornerShape(28.dp)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { if (text.isNotBlank()) { Assistant.handleText(text); text = "" } }) { Text("Send") }
        }
    }
}

@Composable
fun Bubble(m: Assistant.Msg) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.clip(RoundedCornerShape(16.dp)).background(if (m.fromUser) Cyan.copy(alpha = 0.18f) else Panel).padding(12.dp).fillMaxWidth(0.88f)
        ) {
            SelectionContainer {
                Column {
                    m.text.split("```").forEachIndexed { i, part ->
                        if (i % 2 == 0) {
                            if (part.isNotBlank()) Text(part.trim(), color = Ink, fontSize = 15.sp)
                        } else {
                            val code = part.substringAfter('\n', part).trimEnd()
                            Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF0B1220)).padding(10.dp)) {
                                Text(code, color = Cyan, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            }
                            OutlinedButton(onClick = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("code", code))
                            }) { Text("Copy code") }
                        }
                    }
                }
            }
            if (m.sources.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("WEB SOURCES", color = Muted, fontSize = 10.sp)
                m.sources.take(4).forEachIndexed { i, s ->
                    Text(
                        "${i + 1}. ${s.title}", color = Cyan, fontSize = 13.sp, maxLines = 1,
                        modifier = Modifier.padding(top = 3.dp).clickable {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Notes (lists, memory, reminders)
@Composable
fun NotesScreen() {
    val ctx = LocalContext.current
    var v by remember { mutableIntStateOf(0) }
    val lists = remember(v) { Store.lists().toList() }
    val memos = remember(v) { Store.memos() }
    val rems = remember(v) { Store.reminders().sortedBy { it.at } }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Lists, notes and reminders", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("Say \"create a shopping list\", \"add milk to my shopping list\", \"remember my exam is on January 4\" or \"remind me to call mom at 5 pm\".", color = Muted, fontSize = 13.sp)
            OutlinedButton(onClick = { v++ }) { Text("Refresh") }
        }
        item { Text("Reminders", color = Ink, fontWeight = FontWeight.Medium) }
        if (rems.isEmpty()) item { Text("None yet.", color = Muted, fontSize = 12.sp) }
        items(rems) { r ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.text, color = Ink)
                    Text(Reminders.whenText(r.at), color = Muted, fontSize = 12.sp)
                }
                OutlinedButton(onClick = { Reminders.cancel(ctx, r.id); v++ }) { Text("Delete") }
            }
        }
        item { Text("Things I remember", color = Ink, fontWeight = FontWeight.Medium) }
        if (memos.isEmpty()) item { Text("Nothing yet.", color = Muted, fontSize = 12.sp) }
        items(memos) { m ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.text, color = Ink, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { Store.saveMemos(Store.memos().filter { it.ts != m.ts }); v++ }) { Text("Delete") }
            }
        }
        item { Text("Lists", color = Ink, fontWeight = FontWeight.Medium) }
        if (lists.isEmpty()) item { Text("No lists yet.", color = Muted, fontSize = 12.sp) }
        items(lists) { (name, entries) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp)) {
                Text(name, color = Ink, fontWeight = FontWeight.Medium)
                Text(if (entries.isEmpty()) "(empty)" else entries.joinToString("\n") { "• $it" }, color = Muted, fontSize = 13.sp)
                OutlinedButton(onClick = { val a = Store.lists(); a.remove(name); Store.saveLists(a); v++ }, modifier = Modifier.padding(top = 8.dp)) { Text("Delete list") }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------------------------------------------------------- Setup
private class PermRow(val title: String, val why: String, val ok: Boolean, val action: () -> Unit)

private fun granted(ctx: Context, vararg p: String) = p.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private fun open(ctx: Context, intent: Intent) {
    try { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { /* settings page missing on this phone */ }
}

@Composable
fun SetupScreen(tick: Int, requestPerms: (Array<String>) -> Unit) {
    val ctx = LocalContext.current
    val rows = remember(tick) {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        listOf(
            PermRow("Microphone", "To hear you.", granted(ctx, Manifest.permission.RECORD_AUDIO)) { requestPerms(arrayOf(Manifest.permission.RECORD_AUDIO)) },
            PermRow("Phone", "Make, answer and end calls, and announce who's calling.",
                granted(ctx, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)) {
                requestPerms(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG))
            },
            PermRow("Contacts", "Find people by name.", granted(ctx, Manifest.permission.READ_CONTACTS)) { requestPerms(arrayOf(Manifest.permission.READ_CONTACTS)) },
            PermRow("SMS", "Send text messages (optional).", granted(ctx, Manifest.permission.SEND_SMS)) { requestPerms(arrayOf(Manifest.permission.SEND_SMS)) },
            PermRow("Notifications", "Shows the \"listening\" notice for the wake word.", android.os.Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                requestPerms(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            },
            PermRow("Accessibility service", "Press Send in WhatsApp, pick and play songs, flip Wi-Fi and Bluetooth, read the screen, type and tap, Home, Back, screenshot. Find E.D.I.T.H under Installed apps and turn it on.",
                enabled.contains(ctx.packageName) && enabled.contains("EdithAccessibilityService")) { open(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            PermRow("Display over other apps", "Lets me start calls and apps while you're in another app.", Settings.canDrawOverlays(ctx)) {
                open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
            },
            PermRow("Modify system settings", "Brightness.", Settings.System.canWrite(ctx)) {
                open(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            },
            PermRow("Do Not Disturb access", "Turn Do Not Disturb on and off.", nm.isNotificationPolicyAccessGranted) {
                open(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            },
            PermRow("Exact alarms", "So reminders ring exactly on time.",
                android.os.Build.VERSION.SDK_INT < 31 || (ctx.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms()) {
                open(ctx, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            },
            PermRow("Unrestricted battery", "Keeps the wake word alive in the background.", pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                open(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
            }
        )
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Setup", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("Turn each item on once. Green means done.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "If Accessibility is greyed out: Settings > Apps > E.D.I.T.H > ⋮ (top right) > Allow restricted settings, then try again.",
                color = Color(0xFFFFB84D), fontSize = 12.sp
            )
        }
        items(rows) { r ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(if (r.ok) Green else Color(0xFFFF6B6B)))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(r.title, color = Ink, fontWeight = FontWeight.Medium)
                    Text(r.why, color = Muted, fontSize = 12.sp)
                }
                if (!r.ok) OutlinedButton(onClick = r.action) { Text("Allow") }
            }
        }
    }
}

// ---------------------------------------------------------------- Routines
@Composable
fun RoutinesScreen() {
    var version by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf("") }
    val routines = remember(version) { Store.routines().toList() }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Routines", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("A routine is a list of voice commands, one per line. Say \"run my <name> routine\".", color = Muted, fontSize = 13.sp)
        }
        items(routines) { (n, s) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp)) {
                Text(n, color = Ink, fontWeight = FontWeight.Medium)
                Text(s.joinToString("\n"), color = Muted, fontSize = 12.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { Assistant.quick("run $n routine") }) { Text("Run") }
                    OutlinedButton(onClick = { Store.deleteRoutine(n); version++ }) { Text("Delete") }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("New routine", color = Ink, fontWeight = FontWeight.Medium)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name (e.g. leaving home)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = steps, onValueChange = { steps = it }, label = { Text("Commands, one per line") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                Button(
                    onClick = {
                        val list = steps.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        if (name.isNotBlank() && list.isNotEmpty()) { Store.saveRoutine(name, list); name = ""; steps = ""; version++ }
                    },
                    colors = ButtonDefaults.buttonColors()
                ) { Text("Save routine") }
                Text("Routines can't place calls or send messages.", color = Muted, fontSize = 11.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- Settings
@Composable
fun SettingsScreen(requestPerms: (Array<String>) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(Store.name) }
    var lang by remember { mutableStateOf(Store.lang) }
    var country by remember { mutableStateOf(Store.country) }
    var confirm by remember { mutableStateOf(Store.confirm) }
    var wake by remember { mutableStateOf(Store.wake && ListenService.running) }
    var url by remember { mutableStateOf(Store.llmUrl) }
    var model by remember { mutableStateOf(Store.llmModel) }
    var key by remember { mutableStateOf(Store.llmKey) }
    var music by remember { mutableStateOf(Store.music) }
    var speak by remember { mutableStateOf(Store.speak) }
    var city by remember { mutableStateOf(Store.city) }
    var testMsg by remember { mutableStateOf("") }
    var cloud by remember { mutableStateOf(Store.cloudStt) }
    var sttModel by remember { mutableStateOf(Store.sttModel) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Always listen for \"Hey ${Store.name}\"", color = Ink)
                    Text("Runs in the background with a notification. Uses battery. If the switch won't stay on, allow the microphone in Setup, then switch it again.", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = wake, onCheckedChange = { on ->
                    if (on) {
                        if (!granted(ctx, Manifest.permission.RECORD_AUDIO)) { requestPerms(arrayOf(Manifest.permission.RECORD_AUDIO)); return@Switch }
                        Store.wake = true
                        ContextCompat.startForegroundService(ctx, Intent(ctx, ListenService::class.java))
                    } else {
                        Store.wake = false
                        ctx.stopService(Intent(ctx, ListenService::class.java))
                    }
                    wake = on
                })
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ask before calling or messaging", color = Ink)
                    Text("Strongly recommended: voice recognition can mishear names.", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = confirm, onCheckedChange = { confirm = it; Store.confirm = it })
            }
        }
        item { Field("Assistant name", name) { name = it; if (it.isNotBlank()) Store.name = it } }
        item { Field("Language (e.g. en-IN, en-US, ta-IN, hi-IN)", lang) { lang = it; Store.lang = it; Voice.applyLang() } }
        item { Field("Country code for numbers without one", country) { country = it.filter { c -> c.isDigit() }; Store.country = country } }
        item { Field("Music app: auto, spotify, youtube music, youtube", music) { music = it; Store.music = it.lowercase().trim() } }
        item { Field("Spoken answer length: short, normal or long", speak) { speak = it; Store.speak = it.lowercase().trim().ifEmpty { "normal" } } }
        item { Field("Default city for weather (optional)", city) { city = it; Store.city = it.trim() } }
        item {
            Text("AI model: needed for direct answers and code", color = Ink, fontWeight = FontWeight.Medium)
            Text("Without it I can only search the web and show links. Pick a provider, paste its API key, then tap Test AI. Groq has offered a free tier (console.groq.com); check current limits. \"My PC\" uses Ollama on your computer: start it with OLLAMA_HOST=0.0.0.0 and put your PC's Wi-Fi address in the URL.", color = Muted, fontSize = 12.sp)
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    url = "https://api.groq.com/openai/v1"; model = "llama-3.3-70b-versatile"
                    Store.llmUrl = url; Store.llmModel = model
                }) { Text("Groq") }
                OutlinedButton(onClick = {
                    url = "https://api.openai.com/v1"; model = "gpt-4o-mini"
                    Store.llmUrl = url; Store.llmModel = model
                }) { Text("OpenAI") }
                OutlinedButton(onClick = {
                    url = "http://192.168.1.10:11434/v1"; model = "qwen2.5:3b"; key = ""
                    Store.llmUrl = url; Store.llmModel = model; Store.llmKey = ""
                }) { Text("My PC") }
            }
        }
        item { Field("Base URL", url) { url = it; Store.llmUrl = it.trim() } }
        item { Field("Model (change it if Test says the model isn't found)", model) { model = it; Store.llmModel = it.trim() } }
        item { Field("API key (leave blank for Ollama)", key) { key = it; Store.llmKey = it.trim() } }
        item {
            Button(onClick = { testMsg = "Testing…"; Brain.test { testMsg = it } }) { Text("Test AI") }
            if (testMsg.isNotEmpty()) Text(testMsg, color = if (testMsg.startsWith("AI works")) Green else Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Better voice recognition (cloud Whisper)", color = Ink)
                    Text("Far more accurate for names and song titles, like your desktop. Needs a Groq or OpenAI key above, and sends the short voice clip to that provider. Not for the Hey wake word.", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = cloud, onCheckedChange = { cloud = it; Store.cloudStt = it })
            }
        }
        item { Field("Whisper model (blank = automatic)", sttModel) { sttModel = it; Store.sttModel = it.trim() } }
        item { Text("Version 1.2", color = Muted, fontSize = 12.sp) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}
