package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.roundToInt

internal const val PACE_MINUTES = 30
internal const val PACE_WINDOW_MS = PACE_MINUTES * 60_000L

/** Values in seconds per kilometre at actual POINT timestamps. Starts split disconnected runs. */
internal data class PaceTrace(val samples: List<Pair<Long, Double>>, val starts: List<Long>)

/** One pass over recorded movement. Clip the leading interval proportionally for irregular GPS cadence. */
internal fun paceTrace(track: List<TrackPoint>, strideMeters: Double): PaceTrace {
    val result = ArrayList<Pair<Long, Double>>()
    val starts = ArrayList<Long>()
    val stride = validStride(strideMeters)
    val motion = MotionCursor(track, stride)
    val recent = ArrayDeque<Double>()
    var distance = 0.0
    var first = 1
    var drawing = false
    for (i in 1 until track.size) {
        val b = track[i]
        val meters = walkingMeters(track, i, motion)
        if (meters <= 0.0) {
            recent.clear()
            first = i + 1
            distance = 0.0
            drawing = false
            continue
        }
        recent.addLast(meters)
        distance += meters
        val cutoff = b.tsUtcMs - PACE_WINDOW_MS
        while (track[first].tsUtcMs <= cutoff) {
            distance -= recent.removeFirst()
            first++
        }
        val left = track[first - 1].tsUtcMs
        val trim = (cutoff - left).coerceAtLeast(0)
        val elapsed = b.tsUtcMs - left - trim
        val covered = distance - recent.first() * trim / (track[first].tsUtcMs - left)
        // Avoid displaying an unstable result from the first few steps.
        if (elapsed < 30_000L || covered < 15.0) {
            drawing = false
            continue
        }
        if (!drawing) starts += b.tsUtcMs
        drawing = true
        // ms/m and s/km have the same numeric value.
        result += b.tsUtcMs to (elapsed / covered).roundToInt().toDouble()
    }
    return PaceTrace(result, starts)
}

/** Beginning of the current walk, independent of the pace averaging window. */
internal fun walkStartMs(track: List<TrackPoint>, strideMeters: Double): Long? {
    val motion = MotionCursor(track, validStride(strideMeters), reverse = true)
    var first = track.lastIndex
    while (first > 0 && walkingMeters(track, first, motion) > 0.0) first--
    return if (first < track.lastIndex) track[first].tsUtcMs else null
}

private fun walkingMeters(track: List<TrackPoint>, i: Int, motion: MotionCursor): Double {
    val a = track[i - 1]
    val b = track[i]
    if (!continuousForPace(a, b)) return 0.0
    val dt = b.tsUtcMs - a.tsUtcMs
    val meters = motion.meters(i)
    if (!meters.isFinite() || meters <= 0.0 || meters > dt * .009 + 1.5) return 0.0

    // Older recordings can include the end of a walk and a long stop in one
    // POINT interval. Only reject a mixed interval next to confirmed stationary
    // steps, with GPS switching off/on and a much lower step-based speed.
    if (a.src != b.src) {
        fun TrackPoint.idle() = src == PositionSource.NONE && sats == 0 && speedKmh == 0.0
        val speed = when {
            a.src == PositionSource.GPS && b.idle() &&
                track.getOrNull(i + 1)?.let { it.idle() && it.steps == b.steps } == true -> a.speedKmh
            b.src == PositionSource.GPS && a.idle() &&
                track.getOrNull(i - 2)?.let { it.idle() && it.steps == a.steps } == true -> b.speedKmh
            else -> 0.0
        }
        if (speed >= 1.0 && meters * 3600 / dt < speed * .65) return 0.0
    }
    return meters
}
