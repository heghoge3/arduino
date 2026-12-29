package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import kotlin.math.abs
import kotlin.math.ceil

/** All values in seconds per kilometre of movement, rounded as in the original pace graph. */
internal data class KilometerSplit(
    val number: Int,
    val seconds: Int?,
    val interrupted: Boolean,
    val breakBefore: Boolean,
    val previousDelta: Int?,
    val gpsTimeMs: Long?,
)

internal data class KilometerReview(
    val splits: List<KilometerSplit>,
    val counted: Int,
    val fastest: KilometerSplit?,
    val median: Int?,
    val spread: Int?,
    val remainingMeters: Double,
    // Visible in the distance list and on the map, never used for comparison.
    val partial: KilometerSplit?,
) {
    fun interval(index: Int): KilometerSplit? =
        if (index == splits.size) partial else splits.getOrNull(index)
}

/**
 * The recorded distance stays aligned with PaceHistory even across gaps. A missing interval
 * within a kilometre disqualifies that split. At a boundary it only interrupts the comparison
 * with the previous split. Recorded stops have a known duration and do neither.
 */
internal fun HikeReview.kilometerReview(route: HikeReplay? = null): KilometerReview? {
    val meters = activity.meters
    // Older hourly summaries do not tell us how fast any individual kilometre was.
    if (paceSummarySamples.isNotEmpty() || !meters.isFinite() || meters <= 0.0) return null
    val count = (meters / METERS_PER_KILOMETER).toInt()
    val interruptions = mutableSetOf<Int>()
    val boundaries = mutableSetOf<Int>()
    var end: Long? = null
    var distance = 0.0
    for (sample in activitySamples()) {
        if (sample.startMs >= sample.endMs || !sample.meters.isFinite() || sample.meters < 0 ||
            sample.startMs < (end ?: startMs) || sample.endMs > endMs
        ) return null
        if (end != null && sample.startMs != end && distance > 0.0) {
            val at = distance.alignKilometer()
            val index = (at / METERS_PER_KILOMETER).toInt()
            if (at % METERS_PER_KILOMETER == 0.0) boundaries += index else interruptions += index
        }
        end = sample.endMs
        distance += sample.meters
    }
    val anchors = route?.let { recordedTimes(it, kilometerCount) }
    val splits = buildList {
        var previous: Int? = null
        for (index in 0 until count) {
            val interrupted = index in interruptions
            val seconds = if (interrupted) null else kilometer(index).seconds
            val delta = if (index !in boundaries && previous != null && seconds != null) seconds - previous else null
            val time = if (seconds == null) null else anchors?.get(index + 1)
            add(KilometerSplit(index + 1, seconds, interrupted, index in boundaries, delta, time))
            previous = seconds
        }
    }
    val partial = if (count < kilometerCount) {
        val interrupted = count in interruptions
        val seconds = if (interrupted) null else kilometer(count).seconds
        KilometerSplit(count + 1, seconds, interrupted, count in boundaries, previousDelta = null,
            gpsTimeMs = if (seconds == null) null else anchors?.get(count + 1))
    } else null
    val times = splits.mapNotNull { it.seconds }.sorted()
    val median = if (times.size < 2) null else {
        val left = times[(times.size - 1) / 2]
        val right = times[times.size / 2]
        ((left.toLong() + right + 1) / 2).toInt()
    }
    return KilometerReview(
        splits, times.size, times.firstOrNull()?.let { best -> splits.first { it.seconds == best } }, median,
        if (times.size < 2) null else times.last() - times.first(), meters - count * METERS_PER_KILOMETER, partial,
    )
}

// Pick the recorded fix nearest the middle of each split, never a calculated boundary.
// ReplayLine.until() only renders a line after its first point, so skip that point too.
private fun HikeReview.recordedTimes(route: HikeReplay, count: Int): Map<Int, Long> {
    val fixes = route.lines.asSequence().filter { it.source == PositionSource.GPS }
        .flatMap { it.points.asSequence().drop(1) }.filter {
            it.lat in -90.0..90.0 && it.lon in -180.0..180.0 && (it.lat != 0.0 || it.lon != 0.0)
        }.iterator()
    val result = mutableMapOf<Int, Long>()
    var fix = fixes.nextOrNull()
    var distance = 0.0
    var best = Double.POSITIVE_INFINITY
    for (sample in activitySamples()) {
        if (sample.meters <= 0.0) continue
        distance += sample.meters
        val at = distance.alignKilometer()
        val number = ceil(at / METERS_PER_KILOMETER).toInt()
        if (number > count || fix == null) break
        while (fix != null && fix.tsMs < sample.endMs) fix = fixes.nextOrNull()
        if (fix?.tsMs != sample.endMs) continue
        val start = (number - 1) * METERS_PER_KILOMETER
        val end = minOf(number * METERS_PER_KILOMETER, activity.meters)
        val offset = abs(at - (start + end) / 2)
        if (number !in result || offset < best) {
            result[number] = sample.endMs
            best = offset
        }
    }
    return result
}

private fun Iterator<ReplayPoint>.nextOrNull(): ReplayPoint? = if (hasNext()) next() else null
