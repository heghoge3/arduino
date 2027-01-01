package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.PACE_WINDOW_MS
import com.vabugeode.app.data.PaceTrace
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.data.routeSegments
import com.vabugeode.app.data.sameAltitudeSource
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.chartHasGap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/** The interval clips the existing trail. Corrections of steps still use the full recorded route. */
internal data class ChartFix(
    val time: Long, val east: Float, val north: Float,
    val bySteps: Boolean, val beginsSection: Boolean,
)

internal class ChartRoute(val fixes: List<ChartFix>) {
    val west = fixes.minOfOrNull { it.east } ?: 0f
    val east = fixes.maxOfOrNull { it.east } ?: 0f
    val north = fixes.maxOfOrNull { it.north } ?: 0f
    val south = fixes.minOfOrNull { it.north } ?: 0f
    fun at(time: Long) = fixes.getOrNull(fixes.binarySearchBy(time) { it.time })
}

internal fun chartRoute(track: List<TrackPoint>, from: Long, until: Long): ChartRoute {
    // A segment can include a copy of the preceding GPS fix as the start of a PDR
    // line. Use its recorded source for the caption. Synthetic NONE bridges do not count.
    val points = mutableMapOf<Long, TrackPoint>()
    val incoming = mutableMapOf<Long, Long>()
    for (segment in routeSegments(track)) {
        if (segment.source != PositionSource.GPS && segment.source != PositionSource.PDR) continue
        segment.points.forEachIndexed { index, p ->
            if (p.tsUtcMs in from..until) {
                points[p.tsUtcMs] = p
                if (index > 0) incoming[p.tsUtcMs] = segment.points[index - 1].tsUtcMs
            }
        }
    }
    val fixes = mutableListOf<ChartFix>()
    var origin: TrackPoint? = null
    var longitudeScale = 0.0
    val metres = 111_194.93
    for ((index, sample) in track.withIndex()) {
        val time = sample.tsUtcMs
        if (time !in from..until || !sample.isRoutePoint() || sample.spoof ||
            (sample.src != PositionSource.GPS && sample.src != PositionSource.PDR) ||
            track.getOrNull(index - 1)?.tsUtcMs == time || track.getOrNull(index + 1)?.tsUtcMs == time
        ) continue
        // A single trusted GPS fix may be outside all polylines. Display it as an isolated point.
        val p = points[time] ?: sample
        if (origin == null) {
            origin = p
            longitudeScale = cos(Math.toRadians(p.lat)) * metres
        }
        val lonDelta = (p.lon - origin.lon + 540.0) % 360.0 - 180.0
        fixes += ChartFix(time, (lonDelta * longitudeScale).toFloat(), ((p.lat - origin.lat) * metres).toFloat(),
            bySteps = sample.src == PositionSource.PDR,
            beginsSection = fixes.isEmpty() || incoming[time] != fixes.last().time)
    }
    return ChartRoute(fixes)
}

internal fun chartIntervals(duration: Long, selected: Int): List<Int> {
    val base = if (duration <= 15 * 60_000L) listOf(0, 1, 5) else listOf(0, 15, 60, 180)
    // Keep an inspected sub-15-minute range available while incoming fixes extend the hike.
    return (base + selected).distinct().sorted().filter { it == 0 || it * 60_000L < duration }
}

internal typealias ChartSamples = List<Pair<Long, Double>>

/** Same timestamps, separate scales. Do not mix e.g. Celsius and metres. */
internal fun ChartSamples.relativeScale(): ChartSamples {
    val low = minOfOrNull { it.second } ?: return emptyList()
    val span = maxOf { it.second } - low
    return map { (t, value) -> t to if (span > 0) (value - low) / span else .5 }
}

internal fun ChartSamples.inWindow(from: Long, until: Long): ChartSamples {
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

internal fun ChartSamples.exactAt(time: Long) = getOrNull(binarySearchBy(time) { it.first })?.second

internal data class PlotVertex(val time: Long, val value: Float, val move: Boolean)

/** Keep missing values, restart boundaries and changed altitude references out of the stroke. */
internal fun plotVertices(
    track: List<TrackPoint>, normalized: ChartSamples, breaks: List<Long>, altitude: Boolean,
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

internal fun Metric.reading(value: Double?): String = when {
    value == null || !value.isFinite() -> "—"
    this == Metric.PACE -> Fmt.pace(value.roundToInt())
    else -> Fmt.num(value, digits)
}

/** Use the full series, even when only a 15-minute chart interval is visible. */
internal fun PaceTrace.changeAt(time: Long): String? {
    val index = starts.binarySearch(time).let { if (it >= 0) it else -it - 2 }
    val start = starts.getOrNull(index) ?: return null
    val target = time - PACE_WINDOW_MS
    val current = samples.exactAt(time) ?: return null
    val i = samples.binarySearchBy(target) { it.first }.let { if (it >= 0) it else -it - 2 }
    val previous = samples.getOrNull(i) ?: return null
    if (previous.first < start || target - previous.first > 30_000L) return null
    val delta = (current - previous.second).roundToInt()
    return when {
        abs(delta) < 60 -> "Темп ровный"
        delta > 0 -> "Медленнее на " + Fmt.pace(delta)
        else -> "Быстрее на " + Fmt.pace(-delta)
    }
}
