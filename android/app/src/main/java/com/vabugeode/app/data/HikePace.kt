package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.roundToInt

// В критическом режиме между записями бывает пять минут плюс ожидание GPS.
internal const val MAX_SAMPLE_GAP_MS = 330_000L
private const val PACE_WINDOW_METERS = 3_000.0

internal data class HikePace(val distanceMeters: Double, val secondsPerKm: Int)

internal fun movingPace(track: List<TrackPoint>, strideMeters: Double): HikePace? {
    val stride = validStride(strideMeters)
    var distance = 0.0
    var movingMs = 0.0
    val motion = MotionCursor(track, stride, reverse = true)
    for (index in track.lastIndex downTo 1) {
        val from = track[index - 1]
        val to = track[index]
        if (!continuousForPace(from, to)) continue
        val meters = motion.meters(index)
        if (meters <= 0) continue
        val included = minOf(meters, PACE_WINDOW_METERS - distance)
        movingMs += (to.tsUtcMs - from.tsUtcMs) * (included / meters)
        distance += included
        if (distance >= PACE_WINDOW_METERS) break
    }
    if (distance == 0.0) return null
    return HikePace(distance, (movingMs / distance).roundToInt())
}

/** Время с первого замера с неизменным счётчиком шагов в текущей остановке. */
internal fun stoppedDurationMs(track: List<TrackPoint>, steps: Int, nowMs: Long): Long? {
    val lastIndex = track.indexOfLast { it.tsUtcMs <= nowMs }
    val last = track.getOrNull(lastIndex) ?: return null
    if (steps < 0 || last.steps != steps || nowMs - last.tsUtcMs > MAX_SAMPLE_GAP_MS || last.src == PositionSource.PAUSE) return null
    val start = if (track is PublishedTrack && lastIndex == track.lastIndex) track.latestStopIndex()
        else stopStartIndex(track, lastIndex)
    return nowMs - track[start].tsUtcMs
}

internal fun stopStartIndex(track: List<TrackPoint>, lastIndex: Int): Int {
    val motion = MotionCursor(track, 0.0, reverse = true, fixedCounter = true)
    var first = track[lastIndex]
    for (index in lastIndex - 1 downTo 0) {
        val previous = track[index]
        if (previous.steps != first.steps || !continuousForPace(previous, first) || motion.meters(index + 1) > 0.0)
            return index + 1
        first = previous
    }
    return 0
}

// В POINT время указано в целых секундах. Сохраняем запас в одну секунду
// и консервативный предел 6 шагов/с из статистики достижений. Детектор прибора
// ждёт не меньше 280 мс и может зачесть первые два шага разом.
private fun plausibleSteps(from: Int, to: Int, elapsedMs: Long): Boolean =
    from >= 0 && to >= from && elapsedMs >= 0 && (to - from) * 1000L <= 6 * (elapsedMs + 1000L)

internal fun plausibleSteps(from: TrackPoint, to: TrackPoint): Boolean =
    plausibleSteps(from.steps, to.steps, to.tsUtcMs - from.tsUtcMs)

internal fun continuousForPace(from: TrackPoint, to: TrackPoint): Boolean =
    !to.measurementGap && from.src != PositionSource.PAUSE && to.src != PositionSource.PAUSE &&
        plausibleSteps(from, to) && (!to.breakBefore || to.steps > from.steps) &&
        to.tsUtcMs - from.tsUtcMs in 1..MAX_SAMPLE_GAP_MS

// Разрыв линии GPS сам по себе не прерывает счёт шагов. Явная пауза измерений прерывает.
internal fun stepsOnly(from: TrackPoint, to: TrackPoint): Boolean =
    to.breakBefore || to.tsUtcMs - from.tsUtcMs > MAX_ROUTE_FIX_INTERVAL_MS ||
        from.src == PositionSource.START || to.src == PositionSource.START ||
        !from.isRoutePoint() || !to.isRoutePoint()

internal fun validStride(meters: Double) = meters.takeIf { it in .3..1.5 } ?: .75

/**
 * Walk the measured pairs in order (or backwards for the last three kilometres).
 * A one-second fix can be shorter than the GPS noise floor. Look ahead to the first
 * confirmed displacement and divide it across its actual time, without adding the
 * step estimate a second time. No bridging stops, pauses or missing observations.
 */
internal class MotionCursor(
    private val track: List<TrackPoint>,
    private val stride: Double,
    private val reverse: Boolean = false,
    private val fixedCounter: Boolean = false,
) {
    private var first = 1
    private var last = 0
    private var metersPerMs = 0.0
    private var lastStride = stride
    private var estimate = stride

    private fun measure(index: Int) {
        // An unresolved tail still has real steps. Use the adjacent measured
        // stride only within the same uninterrupted GPS run. Never persist it.
        val adjacent = if (reverse) index == first - 1 else index == last + 1
        val recent = if (adjacent) lastStride else stride
        estimate = stride
        lastStride = stride
        first = index
        last = index
        metersPerMs = 0.0
        val origin = track[if (reverse) index else index - 1]
        var i = index
        while (i in 1 until track.size) {
            val from = track[i - 1]
            val to = track[i]
            if ((fixedCounter && from.steps != to.steps) || !continuousForPace(from, to) || stepsOnly(from, to) ||
                from.src != PositionSource.GPS || to.src != PositionSource.GPS ||
                from.hdop !in 0.0..25.4 || to.hdop !in 0.0..25.4 ||
                (to.steps == from.steps && !(from.speedKmh >= 1.0 && to.speedKmh >= 1.0))
            ) return
            val point = if (reverse) from else to
            val elapsed = if (reverse) origin.tsUtcMs - point.tsUtcMs else point.tsUtcMs - origin.tsUtcMs
            if (elapsed > MAX_ROUTE_FIX_INTERVAL_MS) return
            if (reverse) first = i else last = i
            val distance = distanceM(origin.lat, origin.lon, point.lat, point.lon)
            estimate = recent
            if (distance > maxOf(5.0, maxOf(origin.hdop, point.hdop) * 3.0)) {
                val steps = kotlin.math.abs(point.steps - origin.steps)
                if (steps == 0 && distance * 3600 < elapsed) return
                // Allow centimetre rounding of the two stored coordinates.
                if (steps > 0 && distance in (steps * .3 - .02)..(steps * 1.5 + .02)) {
                    lastStride = (distance / steps).coerceIn(.3, 1.5)
                }
                metersPerMs = distance / elapsed
                return
            }
            if (reverse) i-- else i++
        }
    }

    fun meters(index: Int): Double {
        val a = track[index - 1]
        val b = track[index]
        // A stationary pair always cuts a span. Skip lookahead and trigonometry.
        if (b.steps == a.steps && !(a.speedKmh >= 1.0 && b.speedKmh >= 1.0)) return 0.0
        if (index !in first..last) measure(index)
        return if (metersPerMs > 0) metersPerMs * (b.tsUtcMs - a.tsUtcMs)
        else (b.steps - a.steps) * estimate
    }

    /** NaN means unknown. Keep a primitive result for long recordings with frequent fixes. */
    fun recorded(index: Int, counter: StepEvidence): Double {
        val a = track[index - 1]
        val b = track[index]
        if (!continuousForPace(a, b)) return Double.NaN
        val distance = meters(index)
        if (distance > 0 || b.steps > 0) return distance
        val stationary = a.src == PositionSource.GPS && b.src == PositionSource.GPS &&
            a.isRoutePoint() && b.isRoutePoint() && a.speedKmh in 0.0..<1.0 && b.speedKmh in 0.0..<1.0
        return if (stationary || counter.availableAt(index)) 0.0 else Double.NaN
    }
}

/**
 * Нулевой счётчик без GPS подтверждает стоянку только если дальше на том же
 * непрерывном участке есть шаги. Просматриваем каждый нулевой участок один раз.
 */
internal class StepEvidence(private val track: List<TrackPoint>, private val endMs: Long) {
    private var through = -1

    /** Вызовы идут в порядке записи. */
    fun availableAt(index: Int): Boolean {
        if (track[index].steps > 0) return true
        if (index > through) {
            through = index
            while (through < track.lastIndex && track[through].steps == 0) {
                val next = track[through + 1]
                if (next.tsUtcMs > endMs || !continuousForPace(track[through], next)) break
                through++
            }
        }
        return track[through].steps > 0
    }
}

/** Single pass for the Home summary and average speed, without constructing a full review. */
internal fun measuredActivity(track: List<TrackPoint>, start: Long, end: Long, strideMeters: Double): HikeActivity {
    val stride = validStride(strideMeters)
    val motion = MotionCursor(track, stride)
    val counter = StepEvidence(track, end)
    var distance = 0.0
    var movingMs = 0L
    var stoppedMs = 0L
    for (i in 1 until track.size) {
        val a = track[i - 1]
        val b = track[i]
        val duration = minOf(b.tsUtcMs, end) - maxOf(a.tsUtcMs, start)
        if (duration <= 0) continue
        val meters = motion.recorded(i, counter)
        if (!meters.isFinite()) continue
        if (meters > 0) {
            movingMs += duration
            distance += meters * duration / (b.tsUtcMs - a.tsUtcMs)
        } else stoppedMs += duration
    }
    return HikeActivity(movingMs, stoppedMs, distance.alignKilometer())
}

/** Latest continuous minute, with at least fifteen seconds of samples. */
internal fun cadencePerMinute(track: List<TrackPoint>, start: Long, now: Long, steps: Int): Int? {
    val last = track.lastOrNull() ?: return null
    if (last.tsUtcMs < start || last.src == PositionSource.PAUSE ||
        now - last.tsUtcMs !in 0L..60_000L || !plausibleSteps(last.steps, steps, now - last.tsUtcMs)) return null
    var elapsed = now - last.tsUtcMs
    var count = (steps - last.steps).toDouble()
    for (i in track.lastIndex downTo 1) {
        val a = track[i - 1]
        val b = track[i]
        val dt = b.tsUtcMs - a.tsUtcMs
        if (elapsed >= 60_000L || a.tsUtcMs < start || dt > 60_000L || !continuousForPace(a, b)) break
        val part = minOf(dt, 60_000L - elapsed)
        count += (b.steps - a.steps) * (part.toDouble() / dt)
        elapsed += part
    }
    return if (elapsed >= 15_000L) (count * 60_000 / elapsed).roundToInt() else null
}
