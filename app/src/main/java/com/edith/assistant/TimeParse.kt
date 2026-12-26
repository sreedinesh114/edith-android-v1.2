package com.edith.assistant

import java.util.Calendar

/** Finds a date/time in a spoken phrase ("in 10 minutes", "tomorrow at 9 am", "on january 4"). Pure Kotlin. */
object TimeParse {
    data class Result(val whenMs: Long, val rest: String, val hasDate: Boolean)

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val weekdays = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    private val numWords = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
        "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "fifteen" to 15.0,
        "twenty" to 20.0, "thirty" to 30.0, "forty" to 40.0, "half an" to 0.5, "half a" to 0.5
    )

    private fun remove(s: String, m: MatchResult): String = s.replaceRange(m.range.first, m.range.last + 1, " ")

    private fun tidy(raw: String): String {
        var s = " " + raw.replace(Regex("""\s+"""), " ").trim() + " "
        var prev: String
        do {
            prev = s
            s = s.replace(Regex("""\s(?:at|on|by|for|around|this|next|the|in|after|and|to)\s*$"""), " ")
            s = s.replace(Regex("""^\s*(?:at|on|by|for|around|and)\s"""), " ")
        } while (s != prev)
        return s.trim().trim(',', '.', ' ')
    }

    fun extract(text: String, now: Long = System.currentTimeMillis()): Result? {
        var s = " " + text.lowercase().trim() + " "

        // ---- relative: "in 10 minutes", "in an hour", "in half an hour"
        val rel = Regex("""\b(?:in|after)\s+(\d+(?:\.\d+)?|half an|half a|an|a|one|two|three|four|five|six|seven|eight|nine|ten|fifteen|twenty|thirty|forty)\s*(second|sec|minute|min|hour|hr|day|week)s?\b""").find(s)
        if (rel != null) {
            val g = rel.groupValues[1]
            val n = g.toDoubleOrNull() ?: numWords[g] ?: 1.0
            val u = rel.groupValues[2]
            val ms = when {
                u.startsWith("sec") -> 1000.0
                u.startsWith("min") -> 60_000.0
                u.startsWith("h") -> 3_600_000.0
                u.startsWith("d") -> 86_400_000.0
                else -> 7 * 86_400_000.0
            }
            return Result(now + (n * ms).toLong(), tidy(remove(s, rel)), false)
        }

        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        var dayOffset = -1
        var hasDate = false
        var month = -1
        var dom = -1
        var hour = -1
        var minute = 0
        var tonight = false

        // ---- month + day
        val md1 = Regex("""\b(?:on |the )?(\d{1,2})(?:st|nd|rd|th)?(?: of)? (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\b""").find(s)
        val md2 = Regex("""\b(?:on )?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* (\d{1,2})(?:st|nd|rd|th)?\b""").find(s)
        if (md1 != null) {
            dom = md1.groupValues[1].toInt(); month = months.indexOf(md1.groupValues[2]); s = remove(s, md1)
        } else if (md2 != null) {
            dom = md2.groupValues[2].toInt(); month = months.indexOf(md2.groupValues[1]); s = remove(s, md2)
        }
        if (month >= 0 && dom in 1..31) hasDate = true else { month = -1; dom = -1 }

        // ---- day words
        if (!hasDate) {
            val dat = Regex("""\bday after tomorrow\b""").find(s)
            val tom = Regex("""\btomorrow\b""").find(s)
            val ton = Regex("""\b(?:tonight|this evening)\b""").find(s)
            val tod = Regex("""\btoday\b""").find(s)
            val wd = Regex("""\b(?:on |next |this )?(sunday|monday|tuesday|wednesday|thursday|friday|saturday)\b""").find(s)
            when {
                dat != null -> { dayOffset = 2; hasDate = true; s = remove(s, dat) }
                tom != null -> { dayOffset = 1; hasDate = true; s = remove(s, tom) }
                ton != null -> { dayOffset = 0; tonight = true; s = remove(s, ton) }
                tod != null -> { dayOffset = 0; s = remove(s, tod) }
                wd != null -> {
                    val target = weekdays.indexOf(wd.groupValues[1]) + 1
                    var d = target - cal.get(Calendar.DAY_OF_WEEK)
                    if (d <= 0) d += 7
                    dayOffset = d; hasDate = true; s = remove(s, wd)
                }
            }
        }

        // ---- clock
        val mer = Regex("""\b(?:at |by |around )?(\d{1,2})(?::(\d{2}))?\s*([ap])\.?\s?m\b\.?""").find(s)
        val h24 = Regex("""\b(?:at|by|around) (\d{1,2})(?::(\d{2}))?\b""").find(s)
        val colon = Regex("""\b(\d{1,2}):(\d{2})\b""").find(s)
        val noon = Regex("""\b(?:at )?noon\b""").find(s)
        val midnight = Regex("""\b(?:at )?midnight\b""").find(s)
        when {
            mer != null -> {
                var h = mer.groupValues[1].toInt() % 12
                if (mer.groupValues[3] == "p") h += 12
                hour = h; minute = mer.groupValues[2].ifEmpty { "0" }.toInt(); s = remove(s, mer)
            }
            colon != null && (h24 == null || h24.range.first <= colon.range.first) -> {
                hour = colon.groupValues[1].toInt(); minute = colon.groupValues[2].toInt(); s = remove(s, colon)
                if (hour in 1..6) hour += 12
            }
            h24 != null -> {
                var h = h24.groupValues[1].toInt()
                minute = h24.groupValues[2].ifEmpty { "0" }.toInt()
                if (h in 1..6) h += 12 else if (tonight && h < 12) h += 12
                hour = h; s = remove(s, h24)
            }
            noon != null -> { hour = 12; s = remove(s, noon) }
            midnight != null -> { hour = 0; if (dayOffset < 0) dayOffset = 1; s = remove(s, midnight) }
        }
        if (hour < 0 || hour > 23 || minute > 59) {
            if (hour > 23 || minute > 59) return null
        }
        if (hour < 0) {
            val part = Regex("""\bin the (morning|afternoon|evening)\b|\b(morning|afternoon|evening)\b""").find(s)
            if (part != null) {
                val w = part.groupValues[1].ifEmpty { part.groupValues[2] }
                hour = when (w) { "morning" -> 8; "afternoon" -> 15; else -> 18 }
                s = remove(s, part)
            }
        }

        if (!hasDate && dayOffset < 0 && hour < 0) return null
        if (dayOffset == 0 && !tonight && hour < 0) return null // just "today"
        if (hour < 0) hour = if (tonight) 20 else 9

        val t = Calendar.getInstance()
        t.timeInMillis = now
        t.set(Calendar.SECOND, 0)
        t.set(Calendar.MILLISECOND, 0)
        t.set(Calendar.HOUR_OF_DAY, hour)
        t.set(Calendar.MINUTE, minute)
        if (month >= 0) {
            t.set(Calendar.MONTH, month)
            t.set(Calendar.DAY_OF_MONTH, dom)
            if (t.timeInMillis <= now) t.add(Calendar.YEAR, 1)
        } else if (dayOffset >= 0) {
            t.add(Calendar.DAY_OF_YEAR, dayOffset)
            if (t.timeInMillis <= now && dayOffset == 0) t.add(Calendar.DAY_OF_YEAR, 1)
        } else if (t.timeInMillis <= now) {
            t.add(Calendar.DAY_OF_YEAR, 1)
        }
        return Result(t.timeInMillis, tidy(s), hasDate)
    }
}
