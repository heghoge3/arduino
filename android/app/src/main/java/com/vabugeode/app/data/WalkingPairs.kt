package com.vabugeode.app.data

import kotlin.math.roundToInt

internal const val MIN_PAIRS = 35
internal const val MAX_PAIRS = 120

/** A field estimate from a measured 100 m sample, separate from the PDR sensor settings. */
internal fun walkingPairs(metres: Double, perHundredMetres: Int): Int? {
    if (perHundredMetres !in MIN_PAIRS..MAX_PAIRS || !metres.isFinite() || metres <= 0) return null
    val count = metres / 100 * perHundredMetres
    return if (count > Int.MAX_VALUE) null else count.roundToInt().coerceAtLeast(1)
}
