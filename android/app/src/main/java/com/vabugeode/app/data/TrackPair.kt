package com.vabugeode.app.data

import com.vabugeode.app.model.TrackPoint
import kotlin.math.cos
import kotlin.math.sin

/** Two north-up outlines in metres. No connection across missing or suspect fixes.
 * When the two trails would be tiny on a shared map, align the first visible
 * fixes instead. The caller must distinguish this from a geographic overlay. */
internal class TrackPair(
    val before: Outline, val now: Outline, val aligned: Boolean,
) {
    class Outline(val lines: List<List<RoutePreviewPoint>>) {
        val left = lines.minOf { line -> line.minOf { it.x } }
        val right = lines.maxOf { line -> line.maxOf { it.x } }
        val top = lines.minOf { line -> line.minOf { it.y } }
        val bottom = lines.maxOf { line -> line.maxOf { it.y } }
        val span get() = maxOf(right - left, bottom - top)
    }

    val left = minOf(before.left, now.left)
    val top = minOf(before.top, now.top)
    val width = maxOf(before.right, now.right) - left
    val height = maxOf(before.bottom, now.bottom) - top
}

private const val EARTH_M = 6_371_000.0
private typealias Fixes = List<List<TrackPoint>>

private fun fixes(track: List<TrackPoint>, time: LongRange): Fixes {
    val result = ArrayList<List<TrackPoint>>()
    var run = ArrayList<TrackPoint>()
    fun finish() {
        if (run.size > 1) result += run
        if (run.isNotEmpty()) run = ArrayList()
    }
    for ((i, p) in track.withIndex()) {
        if (!p.validReplayFix() || p.tsUtcMs !in time ||
            track.getOrNull(i - 1)?.tsUtcMs == p.tsUtcMs || track.getOrNull(i + 1)?.tsUtcMs == p.tsUtcMs) {
            finish()
            continue
        }
        val prev = run.lastOrNull()
        if (prev != null) {
            val dt = p.tsUtcMs - prev.tsUtcMs
            if (p.breakBefore || dt !in 1..MAX_ROUTE_FIX_INTERVAL_MS || !plausibleSteps(prev, p) ||
                distanceM(prev.lat, prev.lon, p.lat, p.lon) > maxOf(100.0, dt * .015)) finish()
        }
        run += p
    }
    finish()
    return result
}

// Orthographic projection centred on a measured fix. Reject distant outliers
// rather than folding an antipodal point onto the same spot.
private fun Fixes.outline(anchor: TrackPoint): TrackPair.Outline? {
    if (isEmpty()) return null
    val lat = Math.toRadians(anchor.lat)
    val c = cos(lat)
    val s = sin(lat)
    val local = cos(500_000 / EARTH_M)
    var moving = false
    val paths = map { segment ->
        val start = segment.first()
        segment.map { p ->
            val phi = Math.toRadians(p.lat)
            val delta = Math.toRadians(longitudeDelta(anchor.lon, p.lon))
            val meridian = cos(phi) * cos(delta)
            if (s * sin(phi) + c * meridian < local) return null
            val x = EARTH_M * cos(phi) * sin(delta)
            val y = EARTH_M * (s * meridian - c * sin(phi))
            if (!moving && distanceM(start.lat, start.lon, p.lat, p.lon) >= 5.0) moving = true
            RoutePreviewPoint(x.toFloat(), y.toFloat())
        }
    }
    return if (moving) TrackPair.Outline(paths) else null
}

internal fun trackPair(
    before: List<TrackPoint>, beforeRange: LongRange, now: List<TrackPoint>, nowRange: LongRange,
): TrackPair? {
    val first = fixes(before, beforeRange)
    val second = fixes(now, nowRange)
    val origin = first.firstOrNull()?.first() ?: return null
    val other = second.firstOrNull()?.first() ?: return null
    val previous = first.outline(origin) ?: return null
    second.outline(origin)?.let { latest ->
        val map = TrackPair(previous, latest, aligned = false)
        if (maxOf(map.width, map.height) <= 2 * maxOf(previous.span, latest.span)) return map
    }
    return TrackPair(previous, second.outline(other) ?: return null, aligned = true)
}
