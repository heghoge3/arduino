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
    for (index in track.lastIndex downTo 1) {
        val from = track[index - 1]
        val to = track[index]
        if (!continuousForPace(from, to)) continue
        val meters = movingSampleMeters(from, to, stride)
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
    var first = last
    for (index in lastIndex - 1 downTo 0) {
        val previous = track[index]
        if (previous.steps != steps || !continuousForPace(previous, first) || gpsMotionDistance(previous, first) != null) break
        first = previous
    }
    return nowMs - first.tsUtcMs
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

internal fun movingSampleMeters(from: TrackPoint, to: TrackPoint, stride: Double): Double {
    val steps = to.steps - from.steps
    return if (steps > 0) gpsDistance(from, to) ?: steps * stride
    else gpsMotionDistance(from, to) ?: 0.0
}

private fun gpsMotionDistance(from: TrackPoint, to: TrackPoint): Double? =
    if (from.speedKmh >= 1.0 && to.speedKmh >= 1.0) gpsDistance(from, to) else null

private fun gpsDistance(from: TrackPoint, to: TrackPoint): Double? {
    if (from.src != PositionSource.GPS || to.src != PositionSource.GPS || stepsOnly(from, to)) return null
    val hdop = maxOf(from.hdop, to.hdop)
    val meters = distanceM(from.lat, from.lon, to.lat, to.lon)
    return meters.takeIf { hdop in 0.0..25.4 && it > maxOf(5.0, hdop * 3) }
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

/** Null means an unmeasured interval. Zero needs evidence of a stop, just as in the hike review. */
internal fun recordedMeters(a: TrackPoint, b: TrackPoint, stride: Double, hasSteps: Boolean): Double? {
    if (!continuousForPace(a, b)) return null
    val meters = movingSampleMeters(a, b, stride)
    if (meters > 0 || hasSteps) return meters
    val stationary = a.src == PositionSource.GPS && b.src == PositionSource.GPS &&
        a.isRoutePoint() && b.isRoutePoint() && a.speedKmh in 0.0..<1.0 && b.speedKmh in 0.0..<1.0
    return if (stationary) 0.0 else null
}

/** Single pass for the Home summary and average speed, without constructing a full review. */
internal fun measuredActivity(track: List<TrackPoint>, start: Long, end: Long, strideMeters: Double): HikeActivity {
    val stride = validStride(strideMeters)
    val counter = StepEvidence(track, end)
    var distance = 0.0
    var movingMs = 0L
    var stoppedMs = 0L
    for (i in 1 until track.size) {
        val a = track[i - 1]
        val b = track[i]
        val duration = minOf(b.tsUtcMs, end) - maxOf(a.tsUtcMs, start)
        if (duration <= 0) continue
        val meters = recordedMeters(a, b, stride, counter.availableAt(i)) ?: continue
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
