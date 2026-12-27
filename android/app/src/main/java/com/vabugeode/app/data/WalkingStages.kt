package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource

internal data class WalkingStage(
    val startMs: Long,
    val endMs: Long,
    val metres: Double,
    val movingMs: Long,
    val restAfterMs: Long?,
    val gapAfter: Boolean,
) {
    val shortStopsMs: Long get() = endMs - startMs - movingMs
}

internal data class WalkingStages(val stages: List<WalkingStage>) {
    val longest = stages.maxByOrNull { it.metres }
    val rests = stages.count { it.restAfterMs != null }
    val gaps = stages.count { it.gapAfter }
}

// Derive consecutive walking stretches from the same measured intervals as
// the pace chart. Only a *bounded* stop counts. A gap always terminates a
// stretch, even if part of it overlaps a long period of apparent rest.
internal fun HikeReview.walkingStages(restMinutes: Int): WalkingStages? {
    if (restMinutes !in 1..180 || paceSummarySamples.isNotEmpty() || startMs < 0) return null
    val threshold = restMinutes * 60_000L
    val result = mutableListOf<WalkingStage>()
    var first = 0L
    var lastMotion = 0L
    var lastSample = startMs
    var gap = false
    var metres = 0.0
    var moving = 0L
    fun end(rest: Long? = null, interrupted: Boolean = false) {
        if (moving > 0) result += WalkingStage(first, lastMotion, metres, moving, rest, interrupted)
        moving = 0
        metres = 0.0
    }
    for (sample in activitySamples()) {
        if (sample.startMs < lastSample || sample.endMs > endMs || sample.endMs <= sample.startMs ||
            !sample.meters.isFinite() || sample.meters < 0) return null
        if (sample.startMs != lastSample) gap = true
        lastSample = sample.endMs
        if (sample.meters == 0.0) continue
        if (moving > 0) {
            val stopped = sample.startMs - lastMotion
            if (gap) end(interrupted = true) else if (stopped >= threshold) end(rest = stopped)
        }
        if (moving == 0L) first = sample.startMs
        lastMotion = sample.endMs
        gap = false
        moving += sample.endMs - sample.startMs
        metres += sample.meters
        if (!metres.isFinite()) return null
    }
    end()
    return if (result.isEmpty()) null else WalkingStages(result)
}

// A break can open the map only at the exact end of a measured walk.
// Do not substitute the previous GPS, a step estimate or an interpolated line.
internal fun WalkingStages.restLocations(route: HikeReplay?): Set<Long> {
    if (route == null) return emptySet()
    val wanted = stages.mapNotNullTo(mutableSetOf()) { if (it.restAfterMs == null) null else it.endMs }
    if (wanted.isEmpty()) return emptySet()
    val found = mutableSetOf<Long>()
    for (line in route.lines) {
        if (line.source != PositionSource.GPS) continue
        // The first point alone does not draw a line at that time in the replay.
        for (index in 1 until line.points.size) {
            val point = line.points[index]
            if (point.tsMs in wanted && point.lat in -90.0..90.0 && point.lon in -180.0..180.0 &&
                (point.lat != 0.0 || point.lon != 0.0)) found.add(point.tsMs)
        }
    }
    return found
}
