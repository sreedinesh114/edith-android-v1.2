package com.edith.assistant

/**
 * Forgiving "Hey Edith" matcher. Speech recognisers rarely write the name exactly,
 * so this accepts sound-alikes and checks every alternative the recogniser offered.
 */
object WakeWord {
    class Hit(val rest: String)

    private val greetings = setOf("hey", "hi", "ok", "okay", "hello", "hay", "he", "a", "ay", "yo", "oh")
    private val soundAlikes = setOf(
        "edith", "edit", "edits", "edis", "eddy", "eddie", "edie", "edy", "edict", "adith", "aditi", "idith",
        "eadith", "heedith", "hedith", "edeth", "edif", "eddith", "edithe", "ethith", "adit", "edd", "ed"
    )
    private val twoWord = setOf(
        "adish", "eddish", "itwith", "headit", "edith", "adith", "idith", "edit", "eadith", "edis", "aditi",
        "edithe", "ehdith", "etith", "ahdith", "adeth", "aditya"
    )

    fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun norm(s: String): List<String> =
        s.lowercase().replace(Regex("""[^a-z0-9' ]"""), " ").replace("'", "").split(' ').filter { it.isNotEmpty() }

    private fun nameLike(w: String, own: String): Boolean {
        if (w in soundAlikes) return true
        if (own.length >= 4 && (w == own || lev(w, own) <= 1)) return true
        return w.length >= 4 && lev(w, "edith") <= 1
    }

    fun match(heard: List<String>, name: String): Hit? {
        val own = name.lowercase().replace(Regex("""[^a-z0-9]"""), "")
        for (h in heard) {
            val t = norm(h)
            if (t.isEmpty()) continue
            val orig = h.trim().split(Regex("""\s+"""))
            fun restAfter(n: Int): String = (if (orig.size == t.size) orig else t).drop(n).joinToString(" ")
            for (i in 0..minOf(2, t.size - 1)) {
                if (!t.subList(0, i).all { it in greetings }) break
                val w = t[i]
                val greeted = i > 0
                if (nameLike(w, own)) {
                    // "edit" on its own is a common word: only accept it after "hey"/"ok" or when it is all that was said
                    val risky = w == "edit" || w == "edits" || w == "ed" || w == "edd"
                    if (risky && !greeted && t.size > 1) continue
                    return Hit(restAfter(i + 1))
                }
                if (i + 1 < t.size) {
                    val j = w + t[i + 1]
                    if (j in twoWord || (j.length >= 5 && lev(j, "edith") <= 1)) {
                        return Hit(restAfter(i + 2))
                    }
                }
            }
        }
        return null
    }
}
