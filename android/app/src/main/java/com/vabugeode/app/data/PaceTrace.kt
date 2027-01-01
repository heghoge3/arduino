package com.vabugeode.app.data

import com.vabugeode.app.model.TrackPoint
import kotlin.math.roundToInt

internal const val PACE_WINDOW_MS = 120_000L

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
        val a = track[i - 1]
        val b = track[i]
        val dt = b.tsUtcMs - a.tsUtcMs
        val meters = if (continuousForPace(a, b)) motion.meters(i) else 0.0
        // Discard isolated jumps beyond the walking model. A lost fix with valid steps
        // still yields the configured stride estimate through MotionCursor.
        if (!meters.isFinite() || meters <= 0.0 || meters > dt * .009 + 1.5) {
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
