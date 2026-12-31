package com.vabugeode.app.data

import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.roundToInt

private const val HOUR_MS = 3_600_000L
private const val STOP_MARK_MS = 10 * 60_000L
internal const val METERS_PER_KILOMETER = 1000.0

// 1250 шагов по 0,8 м дают ровно километр. В Double результат суммирования
// может чуть отклониться в обе стороны. Не округляем замеры и реальные остатки.
internal fun Double.alignKilometer(): Double {
    val boundary = round(this / METERS_PER_KILOMETER) * METERS_PER_KILOMETER
    return if (boundary > 0 && abs(this - boundary) <= 1e-6) boundary else this
}

internal data class HikeActivity(val movingMs: Long, val stoppedMs: Long, val meters: Double) {
    val paceSeconds: Int? get() = if (movingMs > 0 && meters > 0) (movingMs / meters).roundToInt() else null
    val speedKmh: Double get() = if (movingMs > 0) meters * 3600 / movingMs else 0.0
    val knownMs get() = movingMs + stoppedMs

    /** Распределяем остаток округления между самыми большими дробными частями. */
    fun shares(unknownMs: Long): Triple<Int, Int, Int> {
        val total = knownMs + unknownMs
        if (total <= 0) return Triple(0, 0, 0)
        val exact = listOf(movingMs, stoppedMs, unknownMs).map { 100.0 * it / total }
        val rounded = exact.map { it.toInt() }.toMutableList()
        for (i in exact.indices.sortedByDescending { exact[it] - rounded[it] }.take(100 - rounded.sum())) {
            rounded[i]++
        }
        return Triple(rounded[0], rounded[1], rounded[2])
    }
}

internal data class HikeHour(val startMs: Long, val endMs: Long, val activity: HikeActivity) {
    val isFullStop: Boolean get() = endMs > startMs && activity.stoppedMs == endMs - startMs
}

internal data class HikeStop(val startMs: Long, val endMs: Long, val position: TrackPoint?)

internal data class Climb(val endMs: Long, val durationMs: Long, val gain: Double)

internal data class Descent(val endMs: Long, val durationMs: Long, val drop: Double)

internal data class AltitudeReview(
    val samples: List<Pair<Long, Double>>,
    val ascentM: Double?,
    val descentM: Double?,
    val longestClimb: Climb? = null,
    val longestDescent: Descent? = null,
    val breaks: Set<Long> = emptySet(),
)

internal data class ActivitySample(val startMs: Long, val endMs: Long, val meters: Double)

internal data class PaceStopInterval(val startMs: Long, val endMs: Long, val meters: Double)

internal data class KilometerPace(
    val fromMeters: Double, val toMeters: Double, val seconds: Int?, val interrupted: Boolean = false,
)

internal class HikeReview(
    val startMs: Long,
    val endMs: Long,
    private val samples: List<ActivitySample>,
    val stops: List<HikeStop>,
    val altitude: AltitudeReview,
    val zone: ZoneId,
    fromTrack: Boolean = false,
) {
    val durationMs = endMs - startMs
    val activity = activityBetween(startMs, endMs)
    val paceSummarySamples: List<ActivitySample> = if (fromTrack) emptyList() else samples
    val paceStops = buildList<PaceStopInterval> {
        var distance = 0.0
        var i = 0
        while (i < samples.size) {
            val sample = samples[i++]
            if (sample.meters > 0) {
                distance += sample.meters
                continue
            }
            var end = sample.endMs
            while (i < samples.size && samples[i].startMs == end && samples[i].meters == 0.0) {
                end = samples[i++].endMs
            }
            add(PaceStopInterval(sample.startMs, end, distance.alignKilometer()))
        }
    }
    private val nextHour = Instant.ofEpochMilli(startMs).atZone(zone).truncatedTo(ChronoUnit.HOURS)
        .plusHours(1).toInstant().toEpochMilli()
    val hourCount = if (durationMs <= 0) 0 else
        (1 + ((endMs - nextHour + HOUR_MS - 1).coerceAtLeast(0) / HOUR_MS)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val recordedHours by lazy {
        samples.asSequence()
            .flatMap { sequenceOf(hourIndex(it.startMs), hourIndex(it.endMs - 1)) }
            .distinct().map(::hour).toList()
    }
    val kilometerCount = ceil(activity.meters / METERS_PER_KILOMETER).toInt()
    fun activitySamples(): List<ActivitySample> = samples

    // A data gap inside a kilometer makes its pace unreliable, even when both ends are recorded.
    val interruptedKilometers: Set<Int> by lazy {
        var covered = 0.0
        var end = startMs
        val broken = mutableSetOf<Int>()
        for (sample in samples) {
            if (sample.startMs != end) {
                val at = covered.alignKilometer()
                if (at % METERS_PER_KILOMETER > 0) broken += (at / METERS_PER_KILOMETER).toInt()
            }
            covered += sample.meters
            end = sample.endMs
        }
        broken
    }

    val fastestKilometer by lazy {
        (0 until (activity.meters / METERS_PER_KILOMETER).toInt()).asSequence().filterNot { it in interruptedKilometers }
            .mapNotNull { i -> kilometer(i).seconds?.let { i to it } }
            .minByOrNull { it.second }
    }

    fun kilometer(index: Int): KilometerPace {
        val from = index * METERS_PER_KILOMETER
        val to = minOf(from + METERS_PER_KILOMETER, activity.meters)
        return KilometerPace(from, to, paceBetweenDistances(from, to))
    }

    // Отдельные массивы исключают создание пары и упаковку двух чисел
    // на каждом замере. Нулевой элемент задаёт начало движения.
    private val movingTimeByDistance by lazy {
        val size = samples.count { it.meters > 0 } + 1
        val distances = DoubleArray(size)
        val times = LongArray(size)
        var distance = 0.0
        var i = 0
        for (sample in samples) {
            if (!(sample.meters > 0)) continue
            distance += sample.meters
            i++
            distances[i] = distance.alignKilometer()
            times[i] = times[i - 1] + (sample.endMs - sample.startMs)
        }
        distances to times
    }

    fun paceBetweenDistances(fromMeters: Double, toMeters: Double): Int? {
        val distance = toMeters - fromMeters
        if (fromMeters < 0 || toMeters > activity.meters || !distance.isFinite() || distance <= 0.0) return null
        val elapsed = movingTimeAt(toMeters) - movingTimeAt(fromMeters)
        // Milliseconds per meter are numerically equal to seconds per kilometer.
        return (elapsed / distance).roundToInt().takeIf { it > 0 }
    }

    private fun movingTimeAt(meters: Double): Double {
        val (distances, times) = movingTimeByDistance
        if (meters >= distances.last()) return times.last().toDouble()
        val index = distances.binarySearch(meters)
        if (index >= 0) return times[index].toDouble()
        val next = -index - 1
        val prev = next - 1
        val fraction = (meters - distances[prev]) / (distances[next] - distances[prev])
        return times[prev] + (times[next] - times[prev]) * fraction
    }

    fun hourIndex(timeMs: Long): Int = if (timeMs < nextHour) 0 else ((timeMs - nextHour) / HOUR_MS + 1).toInt()

    fun hour(index: Int): HikeHour {
        val from = if (index == 0) startMs else nextHour + (index - 1) * HOUR_MS
        val to = minOf(endMs, nextHour + index * HOUR_MS)
        return HikeHour(from, to, activityBetween(from, to))
    }

    internal fun activityBetween(from: Long, to: Long): HikeActivity {
        var moving = 0L
        var stopped = 0L
        var meters = 0.0
        val match = samples.binarySearchBy(from) { it.endMs }
        val first = if (match < 0) -match - 1 else match + 1
        for (i in first until samples.size) {
            val sample = samples[i]
            if (sample.startMs >= to) break
            val duration = minOf(to, sample.endMs) - maxOf(from, sample.startMs)
            if (sample.meters > 0) {
                moving += duration
                meters += sample.meters * duration / (sample.endMs - sample.startMs)
            } else stopped += duration
        }
        return HikeActivity(moving, stopped, meters.alignKilometer())
    }
}

internal fun reviewHike(
    track: List<TrackPoint>, startMs: Long, endMs: Long, strideMeters: Double, zone: ZoneId = ZoneId.systemDefault(),
): HikeReview {
    val samples = ArrayList<ActivitySample>()
    val stops = ArrayList<HikeStop>()
    val stride = validStride(strideMeters)
    val motion = MotionCursor(track, stride)
    val counter = StepEvidence(track, endMs)
    var stop: HikeStop? = null
    fun finishStop() {
        stop?.takeIf { it.endMs - it.startMs > STOP_MARK_MS }?.let(stops::add)
        stop = null
    }
    for (i in 1 until track.size) {
        val from = track[i - 1]
        val to = track[i]
        val meters = motion.recorded(i, counter)
        val a = maxOf(from.tsUtcMs, startMs)
        val b = minOf(to.tsUtcMs, endMs)
        if (b <= a || !meters.isFinite()) {
            finishStop()
            continue
        }
        samples += ActivitySample(a, b, meters * (b - a) / (to.tsUtcMs - from.tsUtcMs))
        if (meters > 0) {
            finishStop()
            continue
        }
        // Значок относится к началу стоянки. Последняя точка до перехода или паузы
        // может быть далеко от привала, даже если ей всего несколько секунд.
        stop = stop?.copy(endMs = b) ?: HikeStop(a, b, from.takeIf { it.tsUtcMs == a && it.isRoutePoint() })
    }
    finishStop()
    return HikeReview(
        startMs, endMs.coerceAtLeast(startMs), samples, stops, reviewAltitude(track, startMs, endMs), zone,
        fromTrack = true,
    )
}

internal fun reviewAltitude(
    track: List<TrackPoint>, startMs: Long, endMs: Long, includeSamples: Boolean = true,
): AltitudeReview {
    val pressure = hikeStartPressure(track, startMs)
    val samples = ArrayList<Pair<Long, Double>>()
    var ascent = 0.0
    var descent = 0.0
    var anchor = Double.NaN
    var extreme = Double.NaN
    var direction = 0
    var compared = false

    var anchorTime = 0L
    var extremeTime = 0L
    var longest: Climb? = null
    var longestDescent: Descent? = null
    val breaks = mutableSetOf<Long>()
    fun finishClimb() {
        val duration = extremeTime - anchorTime
        if (duration > (longest?.durationMs ?: 0L)) longest = Climb(extremeTime, duration, extreme - anchor)
        ascent += extreme - anchor
    }
    fun finishDescent() {
        val duration = extremeTime - anchorTime
        if (duration > (longestDescent?.durationMs ?: 0L)) {
            longestDescent = Descent(extremeTime, duration, anchor - extreme)
        }
        descent += anchor - extreme
    }
    fun endSegment() {
        if (direction > 0) finishClimb()
        if (direction < 0) finishDescent()
        anchor = Double.NaN
        direction = 0
    }
    for ((i, point) in track.withIndex()) {
        if (point.tsUtcMs !in startMs..endMs) continue
        val altitude = point.hikeAltitude(pressure)
        val gap = i > 0 && (point.measurementGap || !point.sameAltitudeSource(track[i - 1]) ||
            point.tsUtcMs - track[i - 1].tsUtcMs !in 1..MAX_SAMPLE_GAP_MS)
        if (gap || !altitude.isFinite()) endSegment()
        if (!altitude.isFinite()) continue
        if (includeSamples) {
            if (anchor.isNaN() && samples.isNotEmpty()) breaks += point.tsUtcMs
            samples += point.tsUtcMs to altitude
        }
        if (anchor.isNaN()) {
            anchorTime = point.tsUtcMs
            anchor = altitude
            extremeTime = point.tsUtcMs
            extreme = altitude
            continue
        }
        compared = true
        // Не суммируем шум датчика около вершины или подножия.
        when {
            direction == 0 && abs(altitude - anchor) >= 3.0 -> {
                direction = if (altitude > anchor) 1 else -1
                extremeTime = point.tsUtcMs
                extreme = altitude
            }
            direction > 0 && altitude > extreme || direction < 0 && altitude < extreme -> {
                extremeTime = point.tsUtcMs
                extreme = altitude
            }
            direction > 0 && extreme - altitude >= 3.0 -> {
                finishClimb()
                anchorTime = extremeTime
                anchor = extreme
                extremeTime = point.tsUtcMs
                extreme = altitude
                direction = -1
            }
            direction < 0 && altitude - extreme >= 3.0 -> {
                finishDescent()
                anchorTime = extremeTime
                anchor = extreme
                extremeTime = point.tsUtcMs
                extreme = altitude
                direction = 1
            }
        }
    }
    endSegment()
    return AltitudeReview(samples, ascent.takeIf { compared }, descent.takeIf { compared }, longest, longestDescent, breaks)
}
