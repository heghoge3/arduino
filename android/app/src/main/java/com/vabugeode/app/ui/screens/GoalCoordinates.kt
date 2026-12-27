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
    if (input.length > 128) return null
    val text = input.trim()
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
