package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource

internal data class WalkingStage(
    val startMs: Long,
    val endMs: Long,
    val metres: Double,
    val restAfterMs: Long?,
    val gapAfter: Boolean,
)

internal data class WalkingStages(val stages: List<WalkingStage>) {
    val rests = stages.count { it.restAfterMs != null }
    val gaps = stages.count { it.gapAfter }
}

// Derive consecutive walking stretches from the same measured intervals as
// the pace chart. Only a *bounded* stop counts. A gap always terminates a
// stretch, even if part of it overlaps a long period of apparent rest.
internal fun HikeReview.walkingStages(): WalkingStages? {
    if (paceSummarySamples.isNotEmpty() || startMs < 0) return null
    val result = mutableListOf<WalkingStage>()
    var first = 0L
    var lastMotion = 0L
    var lastSample = startMs
    var gap = false
    var metres = 0.0
    fun end(rest: Long? = null, interrupted: Boolean = false) {
        if (metres > 0.0) result += WalkingStage(first, lastMotion, metres, rest, interrupted)
        metres = 0.0
    }
    for (sample in activitySamples()) {
        if (sample.startMs < lastSample || sample.endMs > endMs || sample.endMs <= sample.startMs ||
            !sample.meters.isFinite() || sample.meters < 0) return null
        if (sample.startMs != lastSample) gap = true
        lastSample = sample.endMs
        if (sample.meters == 0.0) continue
        if (metres > 0.0) {
            val stopped = sample.startMs - lastMotion
            if (gap) end(interrupted = true) else if (stopped > 0L) end(rest = stopped)
        }
        if (metres == 0.0) first = sample.startMs
        lastMotion = sample.endMs
        gap = false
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
