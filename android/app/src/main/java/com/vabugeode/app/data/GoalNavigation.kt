package com.vabugeode.app.data

import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.Proto
import kotlin.math.*

internal const val GOAL_RADIUS_M = 25.0

/** Caller checks the link and age. Never substitute a replay, PDR or an unverified fix. */
internal fun DeviceStatus.navigationFix(): GoalFix? {
    if (timeUtcMs <= 0L || positionSource != PositionSource.GPS ||
        gps.fix != GpsFix.FIX_2D && gps.fix != GpsFix.FIX_3D ||
        gps.spoof || gps.recovering || alerts and Proto.AL_SPOOF != 0
    ) return null
    // HDOP describes satellite geometry, not an accuracy in metres. Only suggest
    // a coarse direction for a 3D solution with good geometry and enough satellites.
    val guide = gps.fix == GpsFix.FIX_3D && gps.satsUsed >= 6 && gps.hdop in .1..1.5
    return GoalFix(timeUtcMs, lat ?: return null, lon ?: return null, statusSequence, guide).takeIf { it.valid }
}

internal val GoalFix.valid get() = timeMs > 0 && lat in -90.0..90.0 && lon in -180.0..180.0

internal data class GoalDirection(val metres: Double, val trueBearing: Int?, val nearbyOctant: Int? = null)

/** Initial great-circle bearing, clockwise from geographic north. Unstable at the poles,
 * at antipodes and inside the arrival radius, so only show the distance there. */
internal fun GoalFix.directionTo(goal: HikeGoal): GoalDirection? {
    return if (valid) direction(lat, lon, goal.lat, goal.lon, nearbyGuide) else null
}

internal fun directionBetween(lat: Double, lon: Double, targetLat: Double, targetLon: Double) =
    direction(lat, lon, targetLat, targetLon, false)

private fun direction(
    lat: Double, lon: Double, targetLat: Double, targetLon: Double, nearbyGuide: Boolean,
): GoalDirection? {
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
        targetLat !in -90.0..90.0 || targetLon !in -180.0..180.0) return null
    val distance = distanceM(lat, lon, targetLat, targetLon)
    val from = Math.toRadians(lat)
    val to = Math.toRadians(targetLat)
    val delta = Math.toRadians(targetLon - lon)
    val y = sin(delta) * cos(to)
    val x = cos(from) * sin(to) - sin(from) * cos(to) * cos(delta)
    val close = distance <= GOAL_RADIUS_M
    // Follow the LCD's 10 m cut-off for direction. Arrival still needs two fixes
    // within 25 m. Avoid a precise angle anywhere inside the arrival radius.
    if (distance <= 10.0 || close && !nearbyGuide || abs(lat) == 90.0 || hypot(x, y) < 1e-10) {
        return GoalDirection(distance, null)
    }
    val bearing = (Math.toDegrees(atan2(y, x)).roundToInt() + 360) % 360
    return if (close) GoalDirection(distance, null, ((bearing + 22) / 45) % 8)
        else GoalDirection(distance, bearing)
}
