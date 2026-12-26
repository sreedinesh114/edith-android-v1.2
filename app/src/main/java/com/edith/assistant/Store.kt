package com.edith.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Small settings and data store (SharedPreferences). */
object Store {
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("edith", Context.MODE_PRIVATE)
        if (!prefs.contains("routines")) seedRoutines()
        Parser.assistantName = name
    }

    var name: String
        get() = prefs.getString("name", "Edith") ?: "Edith"
        set(v) { prefs.edit().putString("name", v).apply(); Parser.assistantName = v }

    var lang: String
        get() = prefs.getString("lang", "en-IN") ?: "en-IN"
        set(v) = prefs.edit().putString("lang", v).apply()

    var country: String
        get() = prefs.getString("country", "91") ?: "91"
        set(v) = prefs.edit().putString("country", v).apply()

    var confirm: Boolean
        get() = prefs.getBoolean("confirm", true)
        set(v) = prefs.edit().putBoolean("confirm", v).apply()

    var wake: Boolean
        get() = prefs.getBoolean("wake", false)
        set(v) = prefs.edit().putBoolean("wake", v).apply()

    var llmUrl: String
        get() = prefs.getString("llmUrl", "") ?: ""
        set(v) = prefs.edit().putString("llmUrl", v).apply()

    var llmKey: String
        get() = prefs.getString("llmKey", "") ?: ""
        set(v) = prefs.edit().putString("llmKey", v).apply()

    var llmModel: String
        get() = prefs.getString("llmModel", "") ?: ""
        set(v) = prefs.edit().putString("llmModel", v).apply()

    var music: String
        get() = prefs.getString("music", "auto") ?: "auto"
        set(v) = prefs.edit().putString("music", v).apply()

    var cloudStt: Boolean
        get() = prefs.getBoolean("cloudStt", false)
        set(v) = prefs.edit().putBoolean("cloudStt", v).apply()

    var sttModel: String
        get() = prefs.getString("sttModel", "") ?: ""
        set(v) = prefs.edit().putString("sttModel", v).apply()

    var speak: String
        get() = prefs.getString("speak", "normal") ?: "normal"
        set(v) = prefs.edit().putString("speak", v).apply()

    var city: String
        get() = prefs.getString("city", "") ?: ""
        set(v) = prefs.edit().putString("city", v).apply()

    // ---- named lists: name -> items. The unnamed list is called "my list". ----
    const val DEFAULT_LIST = "my list"

    fun lists(): LinkedHashMap<String, MutableList<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        val o = JSONObject(prefs.getString("lists", "{}") ?: "{}")
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val a = o.getJSONArray(k)
            out[k] = MutableList(a.length()) { i -> a.getString(i) }
        }
        // bring over items saved by the first version of the app
        val old = prefs.getString("items", null)
        if (old != null) {
            val a = JSONArray(old)
            if (a.length() > 0 && !out.containsKey(DEFAULT_LIST)) out[DEFAULT_LIST] = MutableList(a.length()) { i -> a.getString(i) }
            prefs.edit().remove("items").apply()
            saveLists(out)
        }
        return out
    }

    fun saveLists(m: Map<String, List<String>>) {
        val o = JSONObject()
        for ((k, v) in m) o.put(k, JSONArray(v))
        prefs.edit().putString("lists", o.toString()).apply()
    }

    // ---- memory: things you asked me to remember ----
    class Memo(val text: String, val ts: Long)

    fun memos(): MutableList<Memo> {
        val a = JSONArray(prefs.getString("memos", "[]") ?: "[]")
        return MutableList(a.length()) { i -> a.getJSONObject(i).let { Memo(it.getString("t"), it.optLong("ts")) } }
    }

    fun saveMemos(l: List<Memo>) {
        val a = JSONArray()
        for (m in l) a.put(JSONObject().put("t", m.text).put("ts", m.ts))
        prefs.edit().putString("memos", a.toString()).apply()
    }

    // ---- reminders ----
    class Rem(val id: Int, val text: String, val at: Long)

    fun reminders(): MutableList<Rem> {
        val a = JSONArray(prefs.getString("reminders", "[]") ?: "[]")
        return MutableList(a.length()) { i -> a.getJSONObject(i).let { Rem(it.getInt("id"), it.getString("t"), it.getLong("at")) } }
    }

    fun saveReminders(l: List<Rem>) {
        val a = JSONArray()
        for (r in l) a.put(JSONObject().put("id", r.id).put("t", r.text).put("at", r.at))
        prefs.edit().putString("reminders", a.toString()).apply()
    }

    fun nextId(): Int {
        val n = prefs.getInt("nextId", 100) + 1
        prefs.edit().putInt("nextId", n).apply()
        return n
    }

    // ---- routines: name -> one command per step ----
    fun routines(): LinkedHashMap<String, List<String>> {
        val o = JSONObject(prefs.getString("routines", "{}") ?: "{}")
        val out = LinkedHashMap<String, List<String>>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val a = o.getJSONArray(k)
            out[k] = List(a.length()) { i -> a.getString(i) }
        }
        return out
    }

    fun saveRoutine(name: String, steps: List<String>) {
        val o = JSONObject(prefs.getString("routines", "{}") ?: "{}")
        o.put(name.lowercase().trim(), JSONArray(steps))
        prefs.edit().putString("routines", o.toString()).apply()
    }

    fun deleteRoutine(name: String) {
        val o = JSONObject(prefs.getString("routines", "{}") ?: "{}")
        o.remove(name)
        prefs.edit().putString("routines", o.toString()).apply()
    }

    private fun seedRoutines() {
        saveRoutine("good morning", listOf("what time is it", "what is the battery", "what's the weather", "show my reminders"))
        saveRoutine("bedtime", listOf("turn on do not disturb", "turn off bluetooth", "set volume to 20"))
        saveRoutine("focus", listOf("turn on do not disturb", "mute"))
    }
}
