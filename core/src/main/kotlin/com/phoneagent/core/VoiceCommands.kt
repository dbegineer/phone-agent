package com.phoneagent.core

data class SpokenItem(val name: String, val qty: Double?)

sealed class Command {
    object Missed : Command()
    object Need : Command()
    data class Bought(val items: List<SpokenItem>) : Command()
    data class RanOutEarly(val item: String) : Command()
    data class Away(val days: Int) : Command()
    data class Unknown(val text: String) : Command()
}

/**
 * Turns a spoken sentence into a command with plain rules. No model, no network.
 * Anything it does not recognise becomes Unknown and nothing happens.
 */
object VoiceCommands {
    private val NUM = mapOf(
        "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0, "six" to 6.0,
        "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "twelve" to 12.0, "couple" to 2.0,
    )
    private val UNITS = setOf(
        "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms", "l", "litre", "litres", "liter", "liters",
        "pack", "packs", "packet", "packets", "loaf", "loaves", "box", "boxes", "dozen",
    )
    private val SKIP = setOf("today", "just", "some", "also", "now")
    private val ARTICLES = setOf("the", "our", "my")

    private val MISSED = listOf(
        "what did i miss", "what have i missed", "anything new", "any new message", "any message",
        "catch me up", "my digest", "what s new",
    )
    private val NEED = listOf(
        "what do i need", "what do we need", "what should i order", "what am i running out",
        "what s running out", "what is running out", "running low",
    )
    private val AWAY = Regex("\\b(?:away|travelling|traveling|out of town) (?:for )?(\\w+) days?")
    private val RAN_OUT_OF = Regex("\\bran out of (.+?)(?: early| already)?$")
    private val ITEM_RAN_OUT = Regex("^(.+?) (?:ran out|finished|is finished|are finished)(?: early| already)?$")
    private val BOUGHT = Regex(
        "^(?:(?:i|we)(?: have| ve)? )?(?:just )?(?:bought|got|picked up|ordered|received) (.+)$"
    )

    private fun num(tok: String): Double? = tok.toDoubleOrNull() ?: NUM[tok]

    fun parse(raw: String): Command {
        val t = raw.lowercase().replace(Regex("[^a-z0-9., ]"), " ").replace(Regex("\\s+"), " ")
            .trim().trimEnd('.', ',', ' ')
        if (t.isEmpty()) return Command.Unknown(raw)
        if (MISSED.any { t.contains(it) }) return Command.Missed
        if (NEED.any { t.contains(it) }) return Command.Need

        AWAY.find(t)?.let { m ->
            val n = num(m.groupValues[1])?.toInt() ?: 0
            if (n in 1..60) return Command.Away(n)
        }
        RAN_OUT_OF.find(t)?.let { m -> cleanName(m.groupValues[1])?.let { return Command.RanOutEarly(it) } }
        ITEM_RAN_OUT.find(t)?.let { m -> cleanName(m.groupValues[1])?.let { return Command.RanOutEarly(it) } }

        BOUGHT.find(t)?.let { m ->
            val items = m.groupValues[1].split(Regex(",| and ")).mapNotNull { parseItem(it) }
            if (items.isNotEmpty()) return Command.Bought(items)
        }
        return Command.Unknown(raw)
    }

    private fun cleanName(s: String): String? {
        val tokens = s.trim().split(" ").filter { it.isNotEmpty() && it !in SKIP }
        val name = tokens.dropWhile { it in ARTICLES }.joinToString(" ")
        return name.ifBlank { null }
    }

    internal fun parseItem(s: String): SpokenItem? {
        val tokens = s.trim().split(" ").filter { it.isNotEmpty() && it !in SKIP }
        var i = 0
        var qty: Double? = null
        if (i < tokens.size) {
            val tok = tokens[i]
            when {
                num(tok) != null -> { qty = num(tok); i++ }
                tok == "a" || tok == "an" -> { qty = 1.0; i++ }
                tok == "half" -> {
                    qty = 0.5; i++
                    if (i < tokens.size && (tokens[i] == "a" || tokens[i] == "an")) i++
                }
            }
        }
        if (i < tokens.size && tokens[i] in UNITS) {
            qty = (qty ?: 1.0) * (if (tokens[i] == "dozen") 12.0 else 1.0)
            i++
        }
        if (i < tokens.size && tokens[i] == "of") i++
        while (i < tokens.size && tokens[i] in ARTICLES) i++
        val name = tokens.drop(i).joinToString(" ")
        return if (name.isBlank()) null else SpokenItem(name, qty)
    }
}
