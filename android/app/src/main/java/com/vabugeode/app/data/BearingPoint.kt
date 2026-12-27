package com.vabugeode.app.data

import kotlin.math.*

/** Forward great-circle solution on the same sphere as distanceM. The origin is a
 * saved waypoint, never the phone position or a live magnetic heading. */
internal fun HikeGoal.pointAt(azimuth: Int, metres: Int): Pair<Double, Double>? {
    if (!lat.isFinite() || abs(lat) >= 90.0 || lon !in -180.0..180.0 ||
        azimuth !in 0..360 || metres !in 1..99_999) return null
    val phi = Math.toRadians(lat)
    val angle = Math.toRadians((azimuth % 360).toDouble())
    val arc = metres / 6_371_000.0
    val x = cos(phi) * cos(arc) - sin(phi) * sin(arc) * cos(angle)
    val y = sin(angle) * sin(arc)
    val z = sin(phi) * cos(arc) + cos(phi) * sin(arc) * cos(angle)
    if (hypot(x, y) < 1e-12) return null
    val latitude = Math.toDegrees(atan2(z, hypot(x, y)))
    val longitude = (lon + Math.toDegrees(atan2(y, x)) + 540.0) % 360.0 - 180.0
    return latitude to longitude
}
