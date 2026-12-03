package com.vabugeode.app.data

import kotlin.math.roundToInt

private const val PACE_HALF_WINDOW_MS = 60_000L

internal data class PaceTracePoint(val timeMs: Long, val meters: Double, val secondsPerKm: Int)

internal data class PaceStopInterval(val startMs: Long, val endMs: Long, val meters: Double)

internal data class HikePaceTrace(val runs: List<List<PaceTracePoint>>, val stops: List<PaceStopInterval>)

internal fun hikePaceTrace(samples: List<ActivitySample>): HikePaceTrace {
    val runs = mutableListOf<List<PaceTracePoint>>()
    val stops = mutableListOf<PaceStopInterval>()
    var distance = 0.0
    var first = 0
    while (first < samples.size) {
        val moving = samples[first].meters > 0
        var next = first + 1
        while (next < samples.size && samples[next - 1].endMs == samples[next].startMs &&
            (samples[next].meters > 0) == moving
        ) next++
        if (moving) {
            val run = smoothPace(samples.subList(first, next), distance)
            runs += run
            distance = run.last().meters
        } else {
            stops += PaceStopInterval(samples[first].startMs, samples[next - 1].endMs, distance)
        }
        first = next
    }
    return HikePaceTrace(runs, stops)
}

private fun smoothPace(samples: List<ActivitySample>, startMeters: Double): List<PaceTracePoint> {
    val cumulative = DoubleArray(samples.size + 1)
    cumulative[0] = startMeters
    samples.forEachIndexed { index, sample -> cumulative[index + 1] = cumulative[index] + sample.meters }

    val start = samples.first().startMs
    val end = samples.last().endMs
    fun metersAt(timeMs: Long): Double {
        val match = samples.binarySearchBy(timeMs) { it.endMs }
        if (match >= 0) return cumulative[match + 1]
        val index = -match - 1
        val sample = samples[index]
        return cumulative[index] + sample.meters * (timeMs - sample.startMs) / (sample.endMs - sample.startMs)
    }

    val times = mutableSetOf<Long>()
    fun markBoundary(timeMs: Long) {
        times += timeMs
        if (timeMs - PACE_HALF_WINDOW_MS > start) times += timeMs - PACE_HALF_WINDOW_MS
        if (timeMs + PACE_HALF_WINDOW_MS < end) times += timeMs + PACE_HALF_WINDOW_MS
    }
    // A window starts responding to a new speed when either edge crosses a sample boundary.
    markBoundary(start)
    samples.forEach { markBoundary(it.endMs) }
    return times.sorted().map { timeMs ->
        val from = maxOf(start, timeMs - PACE_HALF_WINDOW_MS)
        val to = minOf(end, timeMs + PACE_HALF_WINDOW_MS)
        val pace = ((to - from) / (metersAt(to) - metersAt(from))).roundToInt().coerceAtLeast(1)
        PaceTracePoint(timeMs, metersAt(timeMs), pace)
    }
}
