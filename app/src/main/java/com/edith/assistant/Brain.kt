package com.edith.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Web search and (optional) AI model. Runs on a background thread only. */
object Brain {
    data class Source(val title: String, val url: String)
    /** [ask]: when set, the assistant listens for one more answer and passes it to this function. */
    data class Reply(val text: String, val sources: List<Source> = emptyList(), val ask: ((String) -> Reply)? = null)
    private data class Hit(val title: String, val snippet: String, val url: String)

    private val webWords = Regex(
        "\\b(news|latest|today|tonight|tomorrow|yesterday|current|currently|now|weather|score|price|stock|rate|exam|results?|release[d]?|schedule|trending|who won|who is|who's|when is|when does|when did|how many|how much|near me|open now|2025|2026|2027)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun http(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), readMs: Int = 40000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 12000
        c.readTimeout = readMs
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) EdithAssistant")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw java.io.IOException("HTTP $code ${text.take(120)}")
        return text
    }

    private fun strip(s: String): String = s.replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").trim()

    private fun ddg(q: String): List<Hit> {
        val html = http("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"))
        val opts = setOf(RegexOption.DOT_MATCHES_ALL)
        val links = Regex("<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", opts).findAll(html).toList()
        val snips = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", opts).findAll(html).toList()
        val out = mutableListOf<Hit>()
        for ((i, l) in links.withIndex()) {
            if (out.size >= 5) break
            var url = l.groupValues[1]
            val u = Regex("uddg=([^&]+)").find(url)
            if (u != null) url = URLDecoder.decode(u.groupValues[1], "UTF-8")
            if (url.startsWith("//")) url = "https:$url"
            out.add(Hit(strip(l.groupValues[2]), strip(snips.getOrNull(i)?.groupValues?.get(1) ?: ""), url))
        }
        return out
    }

    private fun instant(q: String): List<Hit> {
        val j = JSONObject(http("https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=" + URLEncoder.encode(q, "UTF-8")))
        val text = j.optString("AbstractText")
        return if (text.isNotBlank()) listOf(Hit(j.optString("Heading", q), text, j.optString("AbstractURL"))) else emptyList()
    }

    private fun searchHits(q: String): List<Hit> {
        val r = try { ddg(q) } catch (e: Exception) { emptyList() }
        if (r.isNotEmpty()) return r
        return try { instant(q) } catch (e: Exception) { emptyList() }
    }

    private val history = ArrayList<Pair<String, String>>()

    private fun remember(q: String, a: String) {
        history.add(q to a)
        while (history.size > 6) history.removeAt(0)
    }

    private fun llm(q: String, hits: List<Hit>, detail: Boolean = false, code: Boolean = false): Reply {
        val today = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date())
        val notes = Store.memos().takeLast(15).joinToString("; ") { it.text }
        val sys = "You are ${Store.name}, a voice assistant on the user's Android phone. " +
            (if (code) "The user wants code. Reply with complete, working code inside a fenced markdown code block (with the language name), then at most two plain sentences explaining it. "
            else if (detail) "Give a clear answer in at most 6 short sentences, plain text, no markdown, no emojis. "
            else "Answer in at most 2 short plain sentences, no markdown, no lists, no emojis. ") +
            "Today is $today. " +
            (if (notes.isNotBlank()) "Things the user asked you to remember: $notes. " else "") +
            "If web results are provided, use them and say when they don't answer the question."
        val ctx = if (hits.isEmpty()) q else q + "\n\nWeb results:\n" + hits.withIndex().joinToString("\n") { (i, h) -> "[${i + 1}] ${h.title}: ${h.snippet}" }
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
        for ((hq, ha) in history) {
            msgs.put(JSONObject().put("role", "user").put("content", hq))
            msgs.put(JSONObject().put("role", "assistant").put("content", ha))
        }
        msgs.put(JSONObject().put("role", "user").put("content", ctx))
        val body = JSONObject().put("model", Store.llmModel.ifBlank { "qwen2.5:3b" }).put("messages", msgs).put("stream", false).toString()
        val headers = mutableMapOf("Content-Type" to "application/json")
        if (Store.llmKey.isNotBlank()) headers["Authorization"] = "Bearer " + Store.llmKey
        val resp = http(Store.llmUrl.trimEnd('/') + "/chat/completions", "POST", body, headers, 120000)
        val text = JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
        remember(q, text)
        return Reply(text, hits.filter { it.url.isNotBlank() }.map { Source(it.title, it.url) })
    }

    /** Summarises text from the screen. Uses the AI model when set up, otherwise reads the first lines. */
    fun summarize(text: String): Reply {
        if (Store.llmUrl.isNotBlank()) {
            try { return llm("Summarise this in two sentences:\n" + text.take(3500), emptyList()) } catch (e: Exception) { /* fall through */ }
        }
        return Reply(Brief.split(text, 260).first)
    }

    private fun fromHits(hits: List<Hit>): Reply {
        val best = hits.first()
        return Reply(best.snippet.ifBlank { best.title }, hits.filter { it.url.isNotBlank() }.map { Source(it.title, it.url) })
    }

    fun search(q: String): Reply {
        val hits = searchHits(q)
        if (hits.isEmpty()) return Reply("I couldn't search the web right now. Check your internet connection.")
        if (Store.llmUrl.isNotBlank()) {
            try { return llm(q, hits) } catch (e: Exception) { /* fall back to the plain snippet */ }
        }
        return fromHits(hits)
    }

    private val codeWords = Regex("\\b(code|program|script|function|snippet|html|css|javascript|python|java|kotlin|sql|regex|c\\+\\+|api|class|algorithm|bash|powershell|json)\\b", RegexOption.IGNORE_CASE)
    private val codeVerbs = Regex("\\b(write|create|make|generate|give|show|build|code|fix|debug|convert|implement|how (?:do|to|can))\\b", RegexOption.IGNORE_CASE)

    fun isCodeRequest(q: String) = codeWords.containsMatchIn(q) && codeVerbs.containsMatchIn(q)

    const val NO_AI = "I can answer questions and write code directly once an AI model is connected. " +
        "Open Settings, AI model, choose Groq, OpenAI or My PC, paste the key, and tap Test AI. " +
        "Until then I can only show web links when you say search."

    /** Checks the AI settings and reports back on the main thread. */
    fun test(done: (String) -> Unit) {
        Thread {
            val msg = try {
                val r = llm("Reply with the single word OK.", emptyList(), false, false)
                history.clear()
                "AI works. It replied: " + r.text.take(60)
            } catch (e: Exception) {
                "Failed: " + (e.message ?: e.javaClass.simpleName).take(200)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { done(msg) }
        }.start()
    }

    fun answer(q: String, detail: Boolean = false): Reply {
        val code = isCodeRequest(q)
        val needsWeb = !code && webWords.containsMatchIn(q)
        val hits = if (needsWeb) searchHits(q) else emptyList()
        if (Store.llmUrl.isNotBlank()) {
            try {
                return llm(q, hits, detail || code, code)
            } catch (e: Exception) {
                if (hits.isNotEmpty()) return fromHits(hits)
                return Reply("I couldn't reach the AI model (" + (e.message ?: "no reply").take(120) + "). Check Settings, AI model, and tap Test AI.")
            }
        }
        if (hits.isNotEmpty()) return fromHits(hits)
        // No AI model: only a real question deserves an answer attempt, and links are not an answer.
        if (code || Parser.looksLikeQuestion(q)) {
            val quick = try { instant(q) } catch (e: Exception) { emptyList() }
            return if (quick.isNotEmpty()) fromHits(quick) else Reply(NO_AI)
        }
        return Reply("Sorry, I didn't understand \"" + q.take(60) + "\". Say help to hear what I can do.")
    }

    // ---------------------------------------------------------------- weather (Open-Meteo, no key needed)
    private fun weatherWords(code: Int): String = when (code) {
        0 -> "clear sky"
        1, 2 -> "mostly clear"
        3 -> "cloudy"
        45, 48 -> "foggy"
        in 51..57 -> "drizzle"
        in 61..67 -> "rain"
        in 71..77 -> "snow"
        in 80..82 -> "rain showers"
        in 95..99 -> "thunderstorms"
        else -> "mixed weather"
    }

    fun weather(place: String, tomorrow: Boolean): Reply {
        if (place.isBlank()) {
            return Reply("Which city?", ask = { city ->
                val c = city.trim().trimEnd('.')
                if (c.isNotEmpty()) Store.city = c
                weather(c, tomorrow)
            })
        }
        return try {
            val g = JSONObject(http("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + URLEncoder.encode(place, "UTF-8")))
            val res = g.optJSONArray("results") ?: return Reply("I couldn't find a place called $place.")
            val loc = res.getJSONObject(0)
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.getDouble("latitude")}&longitude=${loc.getDouble("longitude")}" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code&timezone=auto&forecast_days=2"
            val w = JSONObject(http(url))
            val d = w.getJSONObject("daily")
            val name = loc.optString("name", place)
            val src = listOf(Source("Open-Meteo", "https://open-meteo.com"))
            if (tomorrow) {
                val hi = Math.round(d.getJSONArray("temperature_2m_max").getDouble(1))
                val lo = Math.round(d.getJSONArray("temperature_2m_min").getDouble(1))
                val rain = d.getJSONArray("precipitation_probability_max").optInt(1)
                Reply("Tomorrow in $name: ${weatherWords(d.getJSONArray("weather_code").getInt(1))}, ${lo} to ${hi} degrees, $rain percent chance of rain.", src)
            } else {
                val c = w.getJSONObject("current")
                val now = Math.round(c.getDouble("temperature_2m"))
                val feels = Math.round(c.getDouble("apparent_temperature"))
                val hi = Math.round(d.getJSONArray("temperature_2m_max").getDouble(0))
                val lo = Math.round(d.getJSONArray("temperature_2m_min").getDouble(0))
                val rain = d.getJSONArray("precipitation_probability_max").optInt(0)
                Reply("It's $now degrees in $name with ${weatherWords(c.getInt("weather_code"))}, feels like $feels. Today ${lo} to ${hi}, $rain percent chance of rain.", src)
            }
        } catch (e: Exception) {
            Reply("I couldn't get the weather. Check your internet connection.")
        }
    }
}
