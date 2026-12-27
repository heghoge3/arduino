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
    return GoalFix(timeUtcMs, lat ?: return null, lon ?: return null, statusSequence).takeIf { it.valid }
}

internal val GoalFix.valid get() = timeMs > 0 && lat in -90.0..90.0 && lon in -180.0..180.0

internal data class GoalDirection(val metres: Double, val trueBearing: Int?)

/** Initial great-circle bearing, clockwise from geographic north. Unstable at the poles,
 * at antipodes and inside the arrival radius, so only show the distance there. */
internal fun GoalFix.directionTo(goal: HikeGoal): GoalDirection? {
    return if (valid) directionBetween(lat, lon, goal.lat, goal.lon) else null
}

internal fun directionBetween(lat: Double, lon: Double, targetLat: Double, targetLon: Double): GoalDirection? {
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
        targetLat !in -90.0..90.0 || targetLon !in -180.0..180.0) return null
    val distance = distanceM(lat, lon, targetLat, targetLon)
    val from = Math.toRadians(lat)
    val to = Math.toRadians(targetLat)
    val delta = Math.toRadians(targetLon - lon)
    val y = sin(delta) * cos(to)
    val x = cos(from) * sin(to) - sin(from) * cos(to) * cos(delta)
    val bearing = if (distance <= GOAL_RADIUS_M || abs(lat) == 90.0 || hypot(x, y) < 1e-10) null
        else (Math.toDegrees(atan2(y, x)).roundToInt() + 360) % 360
    return GoalDirection(distance, bearing)
}
