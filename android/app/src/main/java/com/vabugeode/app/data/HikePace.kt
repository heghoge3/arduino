package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.roundToInt

// В критическом режиме между записями бывает пять минут плюс ожидание GPS.
internal const val MAX_SAMPLE_GAP_MS = 330_000L
private const val PACE_WINDOW_METERS = 3_000.0

internal data class HikePace(val distanceMeters: Double, val secondsPerKm: Int)

internal fun movingPace(track: List<TrackPoint>, strideMeters: Double): HikePace? {
    val stride = strideMeters.takeIf { it in .3..1.5 } ?: .75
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
    if (last.steps != steps || nowMs - last.tsUtcMs > MAX_SAMPLE_GAP_MS || last.src == PositionSource.PAUSE) return null
    var first = last
    for (index in lastIndex - 1 downTo 0) {
        val previous = track[index]
        if (previous.steps != steps || !continuousForPace(previous, first) || gpsMotionDistance(previous, first) != null) break
        first = previous
    }
    return nowMs - first.tsUtcMs
}

internal fun continuousForPace(from: TrackPoint, to: TrackPoint): Boolean =
    !to.breakBefore && !to.measurementGap && from.src != PositionSource.PAUSE &&
        to.src != PositionSource.PAUSE && to.steps >= from.steps && to.tsUtcMs - from.tsUtcMs in 1..MAX_SAMPLE_GAP_MS

internal fun movingSampleMeters(from: TrackPoint, to: TrackPoint, stride: Double): Double {
    val steps = to.steps - from.steps
    return if (steps > 0) gpsDistance(from, to) ?: steps * stride
    else gpsMotionDistance(from, to) ?: 0.0
}

private fun gpsMotionDistance(from: TrackPoint, to: TrackPoint): Double? =
    if (from.speedKmh >= 1.0 && to.speedKmh >= 1.0) gpsDistance(from, to) else null

private fun gpsDistance(from: TrackPoint, to: TrackPoint): Double? {
    if (from.src != PositionSource.GPS || to.src != PositionSource.GPS || !from.isRoutePoint() || !to.isRoutePoint()) return null
    val hdop = maxOf(from.hdop, to.hdop)
    val meters = distanceM(from.lat, from.lon, to.lat, to.lon)
    return meters.takeIf { hdop in 0.0..25.4 && it > maxOf(5.0, hdop * 3) }
}

/** Average over measured motion, including GPS segments without step data. */
internal fun averageMovingKmh(track: List<TrackPoint>, start: Long, end: Long, strideMeters: Double): Double? {
    val stride = strideMeters.takeIf { it in .3..1.5 } ?: .75
    var distance = 0.0
    var movingMs = 0L
    for (i in 1 until track.size) {
        val a = track[i - 1]
        val b = track[i]
        if (a.tsUtcMs < start || b.tsUtcMs > end || !continuousForPace(a, b)) continue
        val meters = movingSampleMeters(a, b, stride)
        if (meters <= 0) continue
        distance += meters
        movingMs += b.tsUtcMs - a.tsUtcMs
    }
    return if (movingMs > 0) distance * 3600 / movingMs else null
}

/** Latest continuous minute, with at least fifteen seconds of samples. */
internal fun cadencePerMinute(track: List<TrackPoint>, start: Long, now: Long, steps: Int): Int? {
    val last = track.lastOrNull() ?: return null
    if (last.tsUtcMs < start || last.src == PositionSource.PAUSE ||
        now - last.tsUtcMs !in 0L..60_000L || steps < last.steps) return null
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
