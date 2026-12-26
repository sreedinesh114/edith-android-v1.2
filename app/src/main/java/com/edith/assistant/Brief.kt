package com.edith.assistant

/** Keeps spoken answers short: the full text stays on screen, only the first sentences are read aloud. */
object Brief {
    /** Strips markdown, links and citation marks so text-to-speech doesn't read symbols. */
    fun speechClean(text: String): String {
        var s = text
        s = s.replace(Regex("""https?://\S+"""), "")
        s = s.replace(Regex("""\[\d+]"""), "")
        s = s.replace(Regex("""[*#_`>~|]"""), "")
        s = s.replace(Regex("""(?m)^\s*[-•]\s+"""), "")
        s = s.replace(Regex("""\s+"""), " ").trim()
        return s
    }

    private fun sentences(s: String): List<String> =
        s.split(Regex("""(?<=[.!?])\s+""")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Returns (what to say now, what is left). [limit] is a character budget. */
    fun split(text: String, limit: Int): Pair<String, String> {
        val clean = speechClean(text)
        if (clean.length <= limit) return clean to ""
        val parts = sentences(clean)
        val out = StringBuilder()
        var used = 0
        for ((i, p) in parts.withIndex()) {
            if (i > 0 && out.length + p.length + 1 > limit) break
            if (i == 0 && p.length > limit + limit / 2) {
                val cut = p.lastIndexOf(' ', limit).let { if (it < 20) limit else it }
                val first = p.substring(0, cut).trimEnd(',', ';', ':') + "."
                val rest = (p.substring(cut).trim() + " " + parts.drop(1).joinToString(" ")).trim()
                return first to rest
            }
            if (out.isNotEmpty()) out.append(' ')
            out.append(p)
            used = i + 1
        }
        return out.toString() to parts.drop(used).joinToString(" ")
    }

    fun limitFor(mode: String, detail: Boolean): Int = when {
        detail -> 700
        mode == "short" -> 140
        mode == "long" -> 520
        else -> 250
    }
}
