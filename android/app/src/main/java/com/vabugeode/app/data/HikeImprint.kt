package com.vabugeode.app.data

import com.vabugeode.app.astro.SunCalc
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A compact, chronological signature. No raw track, device identity or current preferences. */
data class HikeImprint internal constructor(
    val km: Double,
    val sectors: List<Sector>,
    val axis: Double,
    val elongation: Double,
    val path: List<List<RoutePreviewPoint>>,
) {
    // Frequent milestones on short walks, wider intervals for multi-day treks.
    val rings = 2 + ringThresholds.count { km >= it }

    data class Sector(
        val fromMs: Long,
        val untilMs: Long,
        val observedMs: Long,
        val movingMs: Long,
        val restingMs: Long,
        val steps: Double,
        val elevation: Double?,
        val temperature: Double?,
        val light: Double?,
    ) {
        val duration get() = untilMs - fromMs
        val rhythm get() = if (movingMs > 0) steps * 60_000.0 / movingMs else 0.0
    }
}

private val ringThresholds = doubleArrayOf(1.0, 3.0, 5.0, 8.0, 12.0, 17.0, 24.0, 35.0, 50.0, 75.0, 110.0, 165.0)

private class Slice {
    var observed = 0L
    var moving = 0L
    var resting = 0L
    var steps = 0.0
    var elevation = 0.0
    var elevationMs = 0L
    var temperature = 0.0
    var temperatureMs = 0L
}

/** Use the same breaks as the review. An interval crossing sector boundaries contributes
 * only the intersecting duration to each, even with irregular sampling in economy mode. */
internal fun hikeImprint(
    track: List<TrackPoint>, startMs: Long, path: List<List<RoutePreviewPoint>>, km: Double,
): HikeImprint? {
    val first = track.indexOfFirst { it.tsUtcMs >= startMs }
    if (first < 0 || first >= track.lastIndex) return null
    val start = track[first].tsUtcMs
    val span = track.last().tsUtcMs - start
    if (span <= 0) return null
    val count = minOf(72, track.lastIndex - first, span.coerceAtMost(72).toInt())
    val edges = LongArray(count + 1) { start + span * it / count }
    val parts = Array(count) { Slice() }
    val pressure = hikeStartPressure(track, startMs)
    val motion = MotionCursor(track, .75)
    val counter = StepEvidence(track, track.last().tsUtcMs)
    var cursor = 0
    for (i in first + 1 until track.size) {
        val a = track[i - 1]
        val b = track[i]
        val dt = b.tsUtcMs - a.tsUtcMs
        if (dt !in 1..MAX_SAMPLE_GAP_MS || b.measurementGap || b.steps < a.steps ||
            a.src == PositionSource.PAUSE || b.src == PositionSource.PAUSE) continue
        // Only the movement classification is used, never a distance based on a mutable stride.
        val movement = motion.recorded(i, counter.availableAt(i))
        val heightA = a.relativeAltitudeM ?: altitudeFromStart(a.pressureHpa, pressure)
        val heightB = b.relativeAltitudeM ?: altitudeFromStart(b.pressureHpa, pressure)
        while (cursor < count && edges[cursor + 1] <= a.tsUtcMs) cursor++
        var j = cursor
        while (j < count && edges[j] < b.tsUtcMs) {
            val left = max(a.tsUtcMs, edges[j])
            val right = min(b.tsUtcMs, edges[j + 1])
            val part = parts[j++]
            val time = right - left
            if (time <= 0) continue
            val middle = ((left - a.tsUtcMs) + (right - a.tsUtcMs)) / (2.0 * dt)
            part.observed += time
            if (movement != null) {
                if (movement > 0) part.moving += time else part.resting += time
                part.steps += (b.steps.toLong() - a.steps) * (time.toDouble() / dt)
            }
            if (heightA.isFinite() && heightB.isFinite() && a.sameAltitudeSource(b)) {
                part.elevation += (heightA + (heightB - heightA) * middle) * time
                part.elevationMs += time
            }
            if (a.tempRaw.isFinite() && b.tempRaw.isFinite()) {
                part.temperature += (a.tempRaw + (b.tempRaw - a.tempRaw) * middle) * time
                part.temperatureMs += time
            }
        }
    }
    if (parts.none { it.observed > 0 }) return null
    val anchor = track.firstOrNull { it.tsUtcMs >= start && it.isRoutePoint() }
    val sectors = parts.mapIndexed { i, part ->
        val light = if (anchor == null || part.observed == 0L) null else {
            val utc = Instant.ofEpochMilli((edges[i] + edges[i + 1]) / 2).atZone(ZoneOffset.UTC)
            SunCalc.altitudeAt(utc, anchor.lat, anchor.lon).takeIf(Double::isFinite)
        }
        HikeImprint.Sector(
            edges[i], edges[i + 1], part.observed, part.moving, part.resting, part.steps,
            if (part.elevationMs == 0L) null else part.elevation / part.elevationMs,
            if (part.temperatureMs == 0L) null else part.temperature / part.temperatureMs, light,
        )
    }

    // Principal axis of the route, independent of the origin and geographic scale.
    val points = path.flatten()
    if (points.isEmpty()) return HikeImprint(km, sectors, 0.0, 0.0, path)
    val cx = points.sumOf { it.x.toDouble() } / points.size
    val cy = points.sumOf { it.y.toDouble() } / points.size
    var xx = 0.0
    var xy = 0.0
    var yy = 0.0
    for (p in points) {
        val dx = p.x - cx
        val dy = p.y - cy
        xx += dx * dx
        xy += dx * dy
        yy += dy * dy
    }
    val axis = atan2(2 * xy, xx - yy) / 2
    val stretch = if (xx + yy > 0) hypot(xx - yy, 2 * xy) / (xx + yy) else 0.0
    return HikeImprint(km, sectors, axis, stretch, path)
}
