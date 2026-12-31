package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.hikeAltitude
import com.vabugeode.app.data.sameAltitudeSource
import com.vabugeode.app.ui.components.chartHasGap
import com.vabugeode.app.data.distanceM
import com.vabugeode.app.data.hikeStartPressure
import com.vabugeode.app.data.routeSegments
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.abs
import kotlin.math.cos

/** Local north-up projection. Distances for the ruler use geodesic coordinates instead. */
internal data class TrailFix(
    val point: TrackPoint,
    val east: Float,
    val north: Float,
    val height: Double,
    val beginsSection: Boolean,
    val bySteps: Boolean,
    val section: Int,
    val sectionMetres: Double,
    val stepLegs: Int,
) {
    val time get() = point.tsUtcMs
    val speed get() = point.speedKmh.takeIf { it.isFinite() && it >= 0.0 && !bySteps } ?: Double.NaN
}

internal class TerrainRoute(val fixes: List<TrailFix>) {
    val west = fixes.minOfOrNull { it.east } ?: 0f
    val east = fixes.maxOfOrNull { it.east } ?: 0f
    val north = fixes.maxOfOrNull { it.north } ?: 0f
    val south = fixes.minOfOrNull { it.north } ?: 0f
    val gaps = (fixes.count { it.beginsSection } - 1).coerceAtLeast(0)
    val hasSteps = fixes.any { it.bySteps }
    val start = fixes.firstOrNull()?.time ?: 0L
    val end = fixes.lastOrNull()?.time ?: 0L
    fun fraction(time: Long): Float = ((time - start).toFloat() / (end - start).coerceAtLeast(1L)).coerceIn(0f, 1f)

    /** Snap to a known fix. Never interpolate in the missing parts of a route. */
    fun nearest(time: Long): Int {
        val index = fixes.binarySearchBy(time) { it.time }
        if (index >= 0) return index
        val after = -index - 1
        if (after == 0) return 0
        if (after == fixes.size) return fixes.lastIndex
        return if (time - fixes[after - 1].time < fixes[after].time - time) after - 1 else after
    }
}

internal fun terrainRoute(track: List<TrackPoint>, start: Long?): TerrainRoute {
    val pressure = hikeStartPressure(track, start)
    val fixes = mutableListOf<TrailFix>()
    // Reuse the app's trusted routes. NONE is only a connector in the base map.
    for (segment in routeSegments(track)) {
        if (segment.source != PositionSource.GPS && segment.source != PositionSource.PDR) continue
        val last = fixes.lastOrNull()
        val first = segment.points.first()
        val shared = last != null && first.tsUtcMs == last.time && first.lat == last.point.lat && first.lon == last.point.lon
        for ((i, point) in segment.points.withIndex()) {
            if (i == 0 && shared) continue
            if (fixes.isNotEmpty() && point.tsUtcMs <= fixes.last().time) continue
            val origin = fixes.firstOrNull()?.point ?: point
            val metres = 111_194.93
            val delta = (point.lon - origin.lon + 540.0) % 360.0 - 180.0
            val previous = fixes.lastOrNull()
            val bySteps = segment.source == PositionSource.PDR
            val distance = if (i == 0 || previous == null) 0.0 else previous.sectionMetres +
                distanceM(previous.point.lat, previous.point.lon, point.lat, point.lon)
            fixes += TrailFix(
                point, (delta * cos(Math.toRadians(origin.lat)) * metres).toFloat(),
                ((point.lat - origin.lat) * metres).toFloat(),
                point.hikeAltitude(pressure),
                beginsSection = i == 0, bySteps = bySteps,
                section = (previous?.section ?: 0) + if (i == 0) 1 else 0,
                sectionMetres = distance,
                stepLegs = (previous?.stepLegs ?: 0) + if (bySteps) 1 else 0,
            )
        }
    }
    return TerrainRoute(fixes)
}

internal class TrailMeasurement(a: TrailFix, b: TrailFix) {
    val metres = distanceM(a.point.lat, a.point.lon, b.point.lat, b.point.lon)
    val duration = abs(b.time - a.time)
    // Length of the visible polyline, not a reconstruction of gaps or a filtered odometer.
    val along = abs(b.sectionMetres - a.sectionMetres).takeIf { a.section == b.section }
    val altitudeChange = (b.height - a.height).takeIf { it.isFinite() && a.point.sameAltitudeSource(b.point) }
    val approximate = a.bySteps || b.bySteps
    val pathApproximate = approximate || a.stepLegs != b.stepLegs
}

internal typealias TerrainSeries = List<Pair<Long, Double>>

/** Same timestamps, separate scales. Do not mix e.g. Celsius and metres. */
internal fun TerrainSeries.relativeScale(): TerrainSeries {
    val low = minOfOrNull { it.second } ?: return emptyList()
    val span = maxOf { it.second } - low
    return map { (t, value) -> t to if (span > 0) (value - low) / span else .5 }
}

internal fun TerrainSeries.inWindow(from: Long, until: Long): TerrainSeries {
    if (from > until) return emptyList()
    fun bound(ts: Long, inclusive: Boolean): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (get(mid).first < ts || (inclusive && get(mid).first == ts)) low = mid + 1 else high = mid
        }
        return low
    }
    return subList(bound(from, false), bound(until, true))
}

internal fun TerrainSeries.exactAt(time: Long) = getOrNull(binarySearchBy(time) { it.first })?.second

internal data class PlotVertex(val time: Long, val value: Float, val move: Boolean)

/** Keep missing values, restart boundaries and changed altitude references out of the stroke. */
internal fun plotVertices(
    track: List<TrackPoint>, normalized: TerrainSeries, breaks: List<Long>, altitude: Boolean,
): List<PlotVertex> = buildList {
    var previous: TrackPoint? = null
    var index = 0
    for (sample in track) {
        while (index < normalized.size && normalized[index].first < sample.tsUtcMs) index++
        val value = normalized.getOrNull(index)?.takeIf { it.first == sample.tsUtcMs }?.second
        if (value == null) {
            previous = null
            continue
        }
        index++
        val prev = previous
        val move = prev == null || sample.measurementGap || sample.tsUtcMs <= prev.tsUtcMs ||
            chartHasGap(prev.tsUtcMs, sample.tsUtcMs, breaks) || (altitude && !sample.sameAltitudeSource(prev))
        add(PlotVertex(sample.tsUtcMs, value.toFloat(), move))
        previous = sample
    }
}
