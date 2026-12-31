package com.vabugeode.app.ui.screens

import java.util.Locale

private val decimalDegrees = Regex("""[+-]?(?:\d+(?:[.,]\d*)?|[.,]\d+)""")

internal fun coordinate(input: String, limit: Int): Double? {
    val value = input.trim().replace('−', '-')
    if (!decimalDegrees.matches(value)) return null
    return value.replace(',', '.').toDoubleOrNull()?.takeIf { it in -limit.toDouble()..limit.toDouble() }
}

/** A comma without spaces is also the decimal separator in Russian.
 * Do not interpret a single number like 59,93 as two integer coordinates. */
internal fun coordinatePair(input: String): Pair<Double, Double>? {
    if (input.length > 2048) return null
    val text = input.trim()
    if (text.startsWith("https://", ignoreCase = true)) return mapPointLink(text)
    if (input.length > 128) return null
    if ('°' in text) return degreePair(text) ?: minutePair(text)
    if (text.startsWith("geo:", ignoreCase = true)) {
        val match = geoUri.matchEntire(text) ?: return null
        val lat = coordinate(match.groupValues[1], 90) ?: return null
        val lon = coordinate(match.groupValues[2], 180) ?: return null
        return lat to lon
    }
    val fields = when {
        ';' in text -> text.split(';')
        Regex(""",\s+""").containsMatchIn(text) -> text.split(Regex(""",\s+"""))
        text.any { it.isWhitespace() } -> text.split(Regex("""\s+"""))
        '.' in text -> text.split(',')
        else -> return null
    }
    if (fields.size != 2) return null
    val lat = coordinate(fields[0], 90) ?: return null
    val lon = coordinate(fields[1], 180) ?: return null
    return lat to lon
}

/** Decimal text usable by both the form and other map apps, including values near zero. */
internal fun Double.goalText() = String.format(Locale.US, "%.7f", this).trimEnd('0').trimEnd('.')

// A geo: URI can also carry a search query or select another datum. Only
// accept a literal WGS84 position with an optional zoom. Never resolve a URL.
private val geoUri = Regex("""geo:([+-]?\d{1,2}(?:\.\d+)?),([+-]?\d{1,3}(?:\.\d+)?)(?:\?z=\d{1,2})?""",
    RegexOption.IGNORE_CASE)
private const val degreePart = """(\d{1,3})\s*°\s*(\d{1,2})\s*['′]\s*(\d{1,2}(?:[.,]\d{1,6})?)\s*["″]"""
private const val betweenAngles = """(?:\s*[,;]\s*|\s+)"""
private val hemisphereFirst = Regex("""([NS])\s*$degreePart$betweenAngles([EW])\s*$degreePart""")
private val hemisphereLast = Regex("""$degreePart\s*([NS])$betweenAngles$degreePart\s*([EW])""")

private fun degreePair(text: String): Pair<Double, Double>? {
    val upper = text.uppercase(Locale.ROOT)
    val prefix = hemisphereFirst.matchEntire(upper)
    val parts = (prefix ?: hemisphereLast.matchEntire(upper) ?: return null).groupValues
    fun angle(start: Int, limit: Int): Double? {
        val i = start + if (prefix != null) 1 else 0
        val side = parts[if (prefix == null) start + 3 else start]
        val degrees = parts[i].toInt()
        val minutes = parts[i + 1].toInt()
        val seconds = parts[i + 2].replace(',', '.').toDouble()
        if (minutes >= 60 || seconds >= 60 || degrees > limit ||
            degrees == limit && (minutes != 0 || seconds != 0.0)) return null
        val value = degrees + (minutes + seconds / 60) / 60
        return if (side == "S" || side == "W") -value else value
    }
    return (angle(1, 90) ?: return null) to (angle(5, 180) ?: return null)
}

// Degrees and decimal minutes from the GPS screen. Requiring both hemispheres
// and both unit marks prevents treating half of a DMS input as a complete pair.
private const val minutePart = """(\d{1,3})\s*°\s*(\d{1,2}(?:[.,]\d{1,6})?)\s*['′]"""
private val minuteFirst = Regex("""([NS])\s*$minutePart$betweenAngles([EW])\s*$minutePart""")
private val minuteLast = Regex("""$minutePart\s*([NS])$betweenAngles$minutePart\s*([EW])""")

private fun minutePair(text: String): Pair<Double, Double>? {
    val upper = text.uppercase(Locale.ROOT)
    val prefix = minuteFirst.matchEntire(upper)
    val parts = (prefix ?: minuteLast.matchEntire(upper) ?: return null).groupValues
    fun angle(start: Int, limit: Int): Double? {
        val i = if (prefix == null) start else start + 1
        val side = parts[if (prefix == null) start + 2 else start]
        val degrees = parts[i].toInt()
        val minutes = parts[i + 1].replace(',', '.').toDouble()
        if (minutes >= 60 || degrees > limit || degrees == limit && minutes != 0.0) return null
        val value = degrees + minutes / 60
        return if (side == "S" || side == "W") -value else value
    }
    return (angle(1, 90) ?: return null) to (angle(4, 180) ?: return null)
}
