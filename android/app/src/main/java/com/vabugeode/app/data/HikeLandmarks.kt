package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint

internal data class HikeLandmarks(val farthestMs: Long?, val metersFromStart: Double, val returnMs: Long?)

/** Only actual GPS fixes can tell us that a walker came back near the start.
 * Never use the interpolated playback line or bridge a recording gap. */
internal fun hikeLandmarks(track: List<TrackPoint>, startMs: Long, endMs: Long): HikeLandmarks? {
    fun TrackPoint.usable() = tsUtcMs in startMs..endMs && src == PositionSource.GPS &&
        isRoutePoint() && hdop in .1..5.0 && sats >= 4
    fun TrackPoint.distanceTo(other: TrackPoint) = distanceM(lat, lon, other.lat, other.lon)

    // Don't turn the first GPS fix halfway through an imported hike into its start.
    val first = track.firstOrNull { it.tsUtcMs >= startMs } ?: return null
    val origin = track.firstOrNull { it.usable() } ?: return null
    if (origin.tsUtcMs - startMs > 60_000 || origin.steps != first.steps) return null
    var anchored = false
    var farthest = 0.0
    var farthestMs = startMs
    var away = false
    var returned: Long? = null
    var movedBack = false
    for (index in 1 until track.size) {
        val a = track[index - 1]
        val b = track[index]
        val dt = b.tsUtcMs - a.tsUtcMs
        if (!a.usable() || !b.usable() || dt !in 1..MAX_ROUTE_FIX_INTERVAL_MS ||
            b.measurementGap || b.breakBefore || b.steps < a.steps) continue
        // Allow a short positional wobble, reject isolated jumps on foot.
        if (a.distanceTo(b) > 15.0 + 6.0 * dt / 1000) continue
        if (!anchored && a != origin) return null
        anchored = true
        val from = origin.distanceTo(a)
        val to = origin.distanceTo(b)
        if (maxOf(from, to) > farthest) {
            farthest = maxOf(from, to)
            farthestMs = if (from >= to) a.tsUtcMs else b.tsUtcMs
            movedBack = false
        }
        if (to <= farthest - 100) movedBack = true
        if (from >= 250 && to >= 250) away = true
        if (returned == null && away && farthest >= 500 && from <= 50 && to <= 50) returned = a.tsUtcMs
    }
    // A one-way walk already has its finish. Highlight a distinct point along the way.
    if (!away || (!movedBack && returned == null)) return null
    return HikeLandmarks(farthestMs.takeIf { movedBack }, farthest, returned)
}
