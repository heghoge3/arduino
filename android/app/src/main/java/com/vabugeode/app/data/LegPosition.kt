package com.vabugeode.app.data

import kotlin.math.*

internal enum class LegZone { BEFORE, ALONG, AFTER }

internal data class LegPosition(
    val zone: LegZone,
    // Perpendicular distance to the great circle, positive to the right when facing the end.
    val rightMetres: Double,
    val fraction: Double,
    val startMetres: Double,
    val endMetres: Double,
)

private const val EARTH_RADIUS = 6_371_000.0

// Work in the tangent plane of the first point. Components give an unrounded
// course even when the longitude wraps, without subtracting two rounded bearings.
private fun course(lat: Double, lon: Double, otherLat: Double, otherLon: Double): Double {
    val a = Math.toRadians(lat)
    val b = Math.toRadians(otherLat)
    val d = Math.toRadians(otherLon - lon)
    return atan2(sin(d) * cos(b), cos(a) * sin(b) - sin(a) * cos(b) * cos(d))
}

internal fun GoalLeg.positionOf(fix: GoalFix): LegPosition? {
    if (!fix.valid || fix.lat == 0.0 && fix.lon == 0.0) return null
    val length = directionBetween(from.lat, from.lon, to.lat, to.lon)?.metres ?: return null
    // Overlapping arrival zones and routes on the far side of the globe make
    // a "before/after" readout misleading. A pole has no local north.
    val horizon = Math.PI / 2 * EARTH_RADIUS
    if (length <= 2 * GOAL_RADIUS_M || length >= horizon || abs(from.lat) == 90.0 || abs(to.lat) == 90.0) return null
    val start = distanceM(from.lat, from.lon, fix.lat, fix.lon)
    val end = distanceM(to.lat, to.lon, fix.lat, fix.lon)
    if (max(start, end) >= horizon) return null
    val delta = course(from.lat, from.lon, fix.lat, fix.lon) - course(from.lat, from.lon, to.lat, to.lon)
    val arc = start / EARTH_RADIUS
    val offset = asin((sin(arc) * sin(delta)).coerceIn(-1.0, 1.0)) * EARTH_RADIUS
    val along = atan2(sin(arc) * cos(delta), cos(arc)) * EARTH_RADIUS
    val zone = when {
        along < -GOAL_RADIUS_M -> LegZone.BEFORE
        along > length + GOAL_RADIUS_M -> LegZone.AFTER
        else -> LegZone.ALONG
    }
    return LegPosition(zone, offset, (along / length).coerceIn(0.0, 1.0), start, end)
}

// Difference between two lines of sight from a single fix. A positive
// rotation is clockwise. Do not use rounded absolute bearings to compute it.
internal fun GoalLeg.sightAngle(fix: GoalFix): Int? {
    val point = positionOf(fix) ?: return null
    if (min(point.startMetres, point.endMetres) < 100.0 || abs(fix.lat) == 90.0) return null
    val turn = course(fix.lat, fix.lon, to.lat, to.lon) - course(fix.lat, fix.lon, from.lat, from.lon)
    return Math.toDegrees(atan2(sin(turn), cos(turn))).roundToInt()
}

/** Turn at the shared vertex, in the tangent plane there. The bearing on
 * arrival points away from the previous point. It may differ substantially
 * from the initial course of that leg, particularly at high latitude. */
internal fun GoalLeg.turnAtEnd(next: GoalLeg): Int? {
    if (to != next.from || abs(to.lat) == 90.0) return null
    for (leg in listOf(this, next)) {
        val length = directionBetween(leg.from.lat, leg.from.lon, leg.to.lat, leg.to.lon)?.metres ?: return null
        if (length <= 2 * GOAL_RADIUS_M || length >= Math.PI / 2 * EARTH_RADIUS) return null
    }
    val entering = course(to.lat, to.lon, from.lat, from.lon) + Math.PI
    val leaving = course(to.lat, to.lon, next.to.lat, next.to.lon)
    val difference = leaving - entering
    val signed = Math.toDegrees(atan2(sin(difference), cos(difference))).roundToInt()
    return if (signed == -180) 180 else signed
}
