package com.vabugeode.app.data

import kotlin.math.roundToLong

internal data class FastFive(val startMs: Long, val endMs: Long) {
    val elapsedMs get() = endMs - startMs
}

private const val FIVE_KM = 5 * METERS_PER_KILOMETER

/**
 * Shortest elapsed time over a rolling 5 km. Interior stops count, stops
 * before departure or after arrival don't. Time is linear within each sample.
 *
 * While both ends slide inside the same pair of samples the elapsed time
 * varies linearly, so a minimum has at least one end on a sample boundary.
 * Scan both directions to cover both ends. Two cursors, no array of points.
 */
internal fun HikeReview.fastFive(): FastFive? {
    if (paceSummarySamples.isNotEmpty() || activity.meters < FIVE_KM) return null
    val samples = activitySamples()
    var previous = startMs
    for (s in samples) {
        if (s.startMs < previous || s.endMs <= s.startMs || s.endMs > endMs ||
            !s.meters.isFinite() || s.meters < 0.0) return null
        previous = s.endMs
    }
    var best: FastFive? = null
    fun scan(direction: Int) {
        val order = if (direction > 0) samples.indices else samples.indices.reversed()
        var left = order.first
        var distance = 0.0
        for (right in order) {
            val edge = samples[right]
            if (right != order.first) {
                val prior = samples[right - direction]
                val gap = if (direction > 0) prior.endMs != edge.startMs else prior.startMs != edge.endMs
                if (gap) {
                    left = right
                    distance = 0.0
                }
            }
            if (edge.meters == 0.0) continue
            distance += edge.meters
            if (distance.alignKilometer() < FIVE_KM) continue
            while (left != right && (distance - samples[left].meters).alignKilometer() >= FIVE_KM) {
                distance -= samples[left].meters
                left += direction
            }
            val other = samples[left]
            val trim = ((distance - FIVE_KM) / other.meters).coerceIn(0.0, 1.0)
            val cutMs = ((other.endMs - other.startMs) * trim).roundToLong()
            val a = if (direction > 0) other.startMs + cutMs else edge.startMs
            val b = if (direction > 0) edge.endMs else other.endMs - cutMs
            val current = best
            if (b > a && (current == null || b - a < current.elapsedMs ||
                    b - a == current.elapsedMs && a < current.startMs)) best = FastFive(a, b)
        }
    }
    scan(1)
    scan(-1)
    return best
}
