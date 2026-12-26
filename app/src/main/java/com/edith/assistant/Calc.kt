package com.edith.assistant

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Spoken-maths calculator and unit converter. Pure Kotlin so it can be tested off-device. */
object Calc {
    private class P(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length && s[i] == ' ') i++
        }

        fun peek(): Char {
            ws()
            return if (i < s.length) s[i] else '\u0000'
        }

        fun expr(): Double {
            var v = term()
            while (true) {
                when (peek()) {
                    '+' -> { i++; v += term() }
                    '-' -> { i++; v -= term() }
                    else -> return v
                }
            }
        }

        fun term(): Double {
            var v = power()
            while (true) {
                when (peek()) {
                    '*' -> { i++; v *= power() }
                    '/' -> {
                        i++
                        val d = power()
                        if (d == 0.0) throw ArithmeticException("divide by zero")
                        v /= d
                    }
                    '%' -> {
                        i++
                        val d = power()
                        if (d == 0.0) throw ArithmeticException("divide by zero")
                        v %= d
                    }
                    else -> return v
                }
            }
        }

        fun power(): Double {
            val b = unary()
            if (peek() == '^') {
                i++
                return b.pow(power())
            }
            return b
        }

        fun unary(): Double {
            return when (peek()) {
                '-' -> { i++; -unary() }
                '+' -> { i++; unary() }
                else -> atom()
            }
        }

        fun atom(): Double {
            val c = peek()
            if (c == '(') {
                i++
                val v = expr()
                if (peek() != ')') throw IllegalArgumentException("missing )")
                i++
                return v
            }
            if (s.startsWith("sqrt", i)) {
                i += 4
                if (peek() != '(') throw IllegalArgumentException("sqrt needs (")
                i++
                val v = expr()
                if (peek() != ')') throw IllegalArgumentException("missing )")
                i++
                if (v < 0) throw ArithmeticException("negative root")
                return sqrt(v)
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i) throw IllegalArgumentException("number expected")
            return s.substring(start, i).toDouble()
        }
    }

    fun eval(expr: String): Double? = try {
        val p = P(expr)
        val v = p.expr()
        p.ws()
        if (p.i != expr.length || v.isNaN() || v.isInfinite()) null else v
    } catch (e: Exception) {
        null
    }

    fun format(v: Double): String {
        if (v == Math.rint(v) && abs(v) < 1e15) return v.toLong().toString()
        return String.format(Locale.ENGLISH, "%.6f", v).trimEnd('0').trimEnd('.')
    }

    private val lead = Regex("""^(?:what(?:'s| is)|whats|calculate|compute|how much is|solve|evaluate|work out|tell me)\s+""")

    /** Turns "what is 25 times 4" or "15 percent of 200" into an expression the evaluator understands, or null. */
    fun normalize(phrase: String): String? {
        var s = phrase.lowercase().trim().trimEnd('?', '.', '!')
        s = lead.replace(s, "")
        s = s.replace(Regex("""(?<=\d),(?=\d{3})"""), "")
        s = Regex("""(\d+(?:\.\d+)?)\s*(?:%|percent|per cent)\s*of\s*(\d+(?:\.\d+)?)""").replace(s) { m ->
            "(" + m.groupValues[1] + "*" + m.groupValues[2] + "/100)"
        }
        s = Regex("""square root of (\d+(?:\.\d+)?)""").replace(s) { m -> "sqrt(" + m.groupValues[1] + ")" }
        s = Regex("""(\d+(?:\.\d+)?)\s*squared""").replace(s) { m -> "(" + m.groupValues[1] + "^2)" }
        s = Regex("""(\d+(?:\.\d+)?)\s*cubed""").replace(s) { m -> "(" + m.groupValues[1] + "^3)" }
        s = s.replace(Regex("""\bplus\b|\band\b(?=\s*\d)"""), "+")
        s = s.replace(Regex("""\bminus\b|\bsubtract(?:ed)?\b"""), "-")
        s = s.replace(Regex("""multiplied by|\btimes\b|\binto\b|×"""), "*")
        s = s.replace(Regex("""(?<=\d)\s*x\s*(?=\d)"""), "*")
        s = s.replace(Regex("""divided by|\bover\b|÷"""), "/")
        s = s.replace(Regex("""to the power of|power of|raised to|to the power"""), "^")
        s = s.replace(Regex("""\bmodulo\b|\bmod\b"""), "%")
        s = s.replace(Regex("""\s+"""), " ").trim()
        // only maths characters may remain
        if (!Regex("""^(?:[0-9+\-*/^%().\s]|sqrt)+$""").matches(s)) return null
        if (!s.any { it.isDigit() }) return null
        if (!Regex("""[+\-*/^%]|sqrt""").containsMatchIn(s)) return null
        return s
    }

    /** "what is 25 times 4" -> "25 times 4 is 100", or null if it isn't maths. */
    fun answer(phrase: String): String? {
        val e = normalize(phrase) ?: return null
        val v = eval(e) ?: return null
        return "The answer is " + format(v) + "."
    }

    // ---------------------------------------------------------------- unit conversion
    private data class U(val kind: String, val f: Double, val label: String)

    private val units: Map<String, U> = buildMap {
        fun add(kind: String, f: Double, label: String, vararg names: String) {
            for (n in names) put(n, U(kind, f, label))
        }
        add("len", 1.0, "meters", "m", "meter", "meters", "metre", "metres")
        add("len", 1000.0, "kilometers", "km", "kilometer", "kilometers", "kilometre", "kilometres", "kms")
        add("len", 0.01, "centimeters", "cm", "centimeter", "centimeters", "centimetre", "centimetres")
        add("len", 0.001, "millimeters", "mm", "millimeter", "millimeters")
        add("len", 1609.344, "miles", "mi", "mile", "miles")
        add("len", 0.3048, "feet", "ft", "foot", "feet")
        add("len", 0.0254, "inches", "inch", "inches")
        add("len", 0.9144, "yards", "yd", "yard", "yards")
        add("mass", 1.0, "kilograms", "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms")
        add("mass", 0.001, "grams", "g", "gram", "grams")
        add("mass", 0.45359237, "pounds", "lb", "lbs", "pound", "pounds")
        add("mass", 0.0283495, "ounces", "oz", "ounce", "ounces")
        add("vol", 1.0, "liters", "l", "liter", "liters", "litre", "litres")
        add("vol", 0.001, "milliliters", "ml", "milliliter", "milliliters", "millilitre", "millilitres")
        add("vol", 3.78541, "gallons", "gallon", "gallons")
        add("vol", 0.24, "cups", "cup", "cups")
        add("speed", 1.0, "kilometers per hour", "kmph", "kph", "km/h", "kmh")
        add("speed", 1.609344, "miles per hour", "mph")
        add("temp", 0.0, "degrees Celsius", "c", "celsius", "centigrade")
        add("temp", 0.0, "degrees Fahrenheit", "f", "fahrenheit")
        add("temp", 0.0, "kelvin", "k", "kelvin")
    }

    private fun unit(raw: String): U? {
        val u = raw.lowercase().trim().replace("°", "").replace("degrees ", "").replace("degree ", "")
        return units[u] ?: units[u.removeSuffix("s")]
    }

    private fun toC(v: Double, from: String) = when (from) {
        "degrees Fahrenheit" -> (v - 32) * 5 / 9
        "kelvin" -> v - 273.15
        else -> v
    }

    private fun fromC(c: Double, to: String) = when (to) {
        "degrees Fahrenheit" -> c * 9 / 5 + 32
        "kelvin" -> c + 273.15
        else -> c
    }

    private fun fmt4(v: Double): String = String.format(Locale.ENGLISH, "%.4f", v).trimEnd('0').trimEnd('.')

    fun convert(phrase: String): String? {
        val s = phrase.lowercase().trim().trimEnd('?', '.', '!').replace(Regex("""^(?:convert|what(?:'s| is)|how much is)\s+"""), "")
        var n: Double
        var from: String
        var to: String
        val a = Regex("""^(-?\d+(?:\.\d+)?)\s*([a-z°/]+(?: [a-z]+)?)\s+(?:to|in|into|equals?)\s+([a-z°/]+(?: [a-z]+)?)$""").find(s)
        val b = Regex("""^how many ([a-z°/]+) (?:are |is )?(?:there )?in (-?\d+(?:\.\d+)?)\s*([a-z°/]+)$""").find(s)
        if (a != null) {
            n = a.groupValues[1].toDouble(); from = a.groupValues[2]; to = a.groupValues[3]
        } else if (b != null) {
            n = b.groupValues[2].toDouble(); from = b.groupValues[3]; to = b.groupValues[1]
        } else return null
        val uf = unit(from) ?: return null
        val ut = unit(to) ?: return null
        if (uf.kind != ut.kind) return null
        val out = if (uf.kind == "temp") fromC(toC(n, uf.label), ut.label) else n * uf.f / ut.f
        return format(n) + " " + uf.label + " is " + fmt4(out) + " " + ut.label + "."
    }
}
