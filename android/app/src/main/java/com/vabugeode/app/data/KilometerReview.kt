package com.vabugeode.app.data

/** All values in seconds per kilometre of movement, rounded as in the original pace graph. */
internal data class KilometerSplit(
    val number: Int,
    val seconds: Int?,
    val interrupted: Boolean,
    val breakBefore: Boolean,
    val previousDelta: Int?,
)

internal data class KilometerReview(
    val splits: List<KilometerSplit>,
    val counted: Int,
    val fastest: KilometerSplit?,
    val median: Int?,
    val spread: Int?,
    val remainingMeters: Double,
)

/**
 * The recorded distance stays aligned with PaceHistory even across gaps. A missing interval
 * within a kilometre disqualifies that split. At a boundary it only interrupts the comparison
 * with the previous split. Recorded stops have a known duration and do neither.
 */
internal fun HikeReview.kilometerReview(): KilometerReview? {
    val meters = activity.meters
    // Older hourly summaries do not tell us how fast any individual kilometre was.
    if (paceSummarySamples.isNotEmpty() || !meters.isFinite() || meters < METERS_PER_KILOMETER) return null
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
            val index = (distance / METERS_PER_KILOMETER).toInt()
            if (distance % METERS_PER_KILOMETER == 0.0) boundaries += index else interruptions += index
        }
        end = sample.endMs
        distance += sample.meters
    }
    val splits = buildList {
        var previous: Int? = null
        for (index in 0 until count) {
            val interrupted = index in interruptions
            val seconds = if (interrupted) null else kilometer(index).seconds
            val delta = if (index !in boundaries && previous != null && seconds != null) seconds - previous else null
            add(KilometerSplit(index + 1, seconds, interrupted, index in boundaries, delta))
            previous = seconds
        }
    }
    val times = splits.mapNotNull { it.seconds }.sorted()
    val median = if (times.size < 2) null else {
        val left = times[(times.size - 1) / 2]
        val right = times[times.size / 2]
        ((left.toLong() + right + 1) / 2).toInt()
    }
    return KilometerReview(
        splits, times.size, times.firstOrNull()?.let { best -> splits.first { it.seconds == best } }, median,
        if (times.size < 2) null else times.last() - times.first(), meters - count * METERS_PER_KILOMETER,
    )
}
