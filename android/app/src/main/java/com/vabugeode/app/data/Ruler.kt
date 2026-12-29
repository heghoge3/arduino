package com.vabugeode.app.data

import kotlin.math.*

internal data class RulerPoint(val lat: Double, val lon: Double)
internal const val RULER_LIMIT = 128

// Temporary map taps are not recorded positions. (0,0) is a valid location here.
internal fun rulerPoint(lat: Double, lon: Double): RulerPoint? {
    if (lat !in -85.05112878..85.05112878 || !lon.isFinite()) return null
    val reduced = lon % 360.0
    return RulerPoint(lat, when {
        reduced < -180 -> reduced + 360.0
        reduced > 180 -> reduced - 360.0
        else -> reduced
    })
}

internal fun rulerMeters(points: List<RulerPoint>) =
    points.zipWithNext { a, b -> distanceM(a.lat, a.lon, b.lat, b.lon) }.sum()

// A short leg across the date line must not become a line through Europe in GeoJSON.
internal fun rulerSegments(points: List<RulerPoint>): List<Pair<RulerPoint, RulerPoint>> = buildList {
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        if (abs(b.lon - a.lon) <= 180.0) {
            add(a to b)
            continue
        }
        val seam = if (a.lon > 0) 180.0 else -180.0
        val span = longitudeDelta(a.lon, b.lon)
        if (span == 0.0) {
            add(a to b.copy(lon = a.lon))
            continue
        }
        val fraction = ((seam - a.lon) / span).coerceIn(0.0, 1.0)
        val y = mercatorY(a.lat) * (1 - fraction) + mercatorY(b.lat) * fraction
        val cut = RulerPoint(Math.toDegrees(atan(sinh(y))), seam)
        if (fraction > 0) add(a to cut)
        if (fraction < 1) add(cut.copy(lon = -seam) to b)
    }
}
