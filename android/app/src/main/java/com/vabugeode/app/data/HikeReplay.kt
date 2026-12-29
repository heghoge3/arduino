package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

internal data class ReplayPoint(val tsMs: Long, val lat: Double, val lon: Double, val speedKmh: Double = 0.0) {
    fun interpolate(to: ReplayPoint, fraction: Double): ReplayPoint {
        val longitude = lon + longitudeDelta(lon, to.lon) * fraction
        return ReplayPoint(
            tsMs + ((to.tsMs - tsMs) * fraction).toLong(), lat + (to.lat - lat) * fraction,
            (longitude + 540) % 360 - 180, speedKmh + (to.speedKmh - speedKmh) * fraction,
        )
    }
}

internal data class ReplayLine(val points: List<ReplayPoint>, val source: PositionSource) {
    val estimated get() = source == PositionSource.NONE

    // A replay snapshot never mutates its points. Share its original prefix
    // and keep only the interpolated endpoint for the current cursor.
    private class Prefix(
        val line: ReplayLine, override val size: Int, val endpoint: ReplayPoint? = null,
    ) : AbstractList<ReplayPoint>(), RandomAccess {
        override fun get(index: Int): ReplayPoint {
            if (index !in indices) throw IndexOutOfBoundsException(index.toString())
            return if (index == lastIndex && endpoint != null) endpoint else line.points[index]
        }
    }

    fun until(timeMs: Long): ReplayLine? {
        if (timeMs <= points.first().tsMs) return null
        if (timeMs >= points.last().tsMs) return this
        val match = points.binarySearchBy(timeMs) { it.tsMs }
        if (match >= 0) return copy(points = Prefix(this, match + 1))
        val next = -match - 1
        val from = points[next - 1]
        val to = points[next]
        val fraction = (timeMs - from.tsMs).toDouble() / (to.tsMs - from.tsMs)
        val endpoint = from.interpolate(to, fraction).copy(tsMs = timeMs)
        return copy(points = Prefix(this, next + 1, endpoint))
    }

    /** Snap the display geometry in Web Mercator, retaining time and speed at the stair corners. */
    fun stepped(cell: Double): ReplayLine {
        val result = ArrayList<ReplayPoint>(points.size)
        fun add(point: ReplayPoint, x: Double, y: Double) {
            val lon = ((Math.toDegrees(x * cell) + 540) % 360) - 180
            val lat = Math.toDegrees(atan(sinh(y * cell)))
            if (result.lastOrNull()?.let { it.lat == lat && it.lon == lon } != true) {
                result += point.copy(lat = lat, lon = lon)
            }
        }
        val origin = points.first().lon
        fun x(point: ReplayPoint) = round(Math.toRadians(origin + longitudeDelta(origin, point.lon)) / cell)
        fun y(point: ReplayPoint) = round(mercatorY(point.lat) / cell)
        var previousX = x(points.first())
        var previousY = y(points.first())
        add(points.first(), previousX, previousY)
        for (i in 1 until points.size) {
            val from = points[i - 1]
            val to = points[i]
            val nextX = x(to)
            val nextY = y(to)
            val dx = nextX - previousX
            val dy = nextY - previousY
            val steps = minOf(abs(dx), abs(dy)).coerceIn(1.0, 24.0).roundToInt()
            val total = abs(dx) + abs(dy)
            if (total > 0.0) {
                for (step in 1..steps) {
                    val progress = step.toDouble() / steps
                    val xx = previousX + round(dx * progress)
                    val yy = previousY + round(dy * progress)
                    val cornerY = previousY + round(dy * (step - 1.0) / steps)
                    val fraction = (abs(xx - previousX) + abs(cornerY - previousY)) / total
                    add(from.interpolate(to, fraction), xx, cornerY)
                    add(from.interpolate(to, (abs(xx - previousX) + abs(yy - previousY)) / total), xx, yy)
                }
            }
            previousX = nextX
            previousY = nextY
        }
        return if (result.size < 2) this else copy(points = result)
    }

    private fun projectedDistance(a: ReplayPoint, b: ReplayPoint) =
        hypot(Math.toRadians(longitudeDelta(a.lon, b.lon)), mercatorY(b.lat) - mercatorY(a.lat))

    // Only gradient lines need this index. Keep one Double per source point
    // while the snapshot is in use, never one array per cursor update.
    private val distances: DoubleArray by lazy {
        val lengths = DoubleArray(points.size)
        for (i in 1 until points.size) {
            lengths[i] = lengths[i - 1] + projectedDistance(points[i - 1], points[i])
        }
        lengths
    }

    /** MapLibre's line-progress is distance in the Mercator projection, not time. */
    fun gradientStops(): List<Pair<Double, Double>> {
        val prefix = points as? Prefix
        val lengths = (prefix?.line ?: this).distances
        val total = prefix?.endpoint?.let { endpoint ->
            val previous = points.lastIndex - 1
            lengths[previous] + projectedDistance(points[previous], endpoint)
        } ?: lengths[points.lastIndex]
        if (total <= 0) return listOf(0.0 to points.first().speedKmh, 1.0 to points.last().speedKmh)
        val stops = linkedMapOf<Double, Double>()
        val intervals = minOf(points.lastIndex, 256)
        for (index in 0..intervals) {
            val i = (index * points.lastIndex.toLong() / intervals).toInt()
            val length = if (i == points.lastIndex) total else lengths[i]
            stops[length / total] = points[i].speedKmh
        }
        return stops.toList()
    }
}

internal data class ReplayBounds(val south: Double, val west: Double, val north: Double, val east: Double)

private fun routeBounds(lines: List<ReplayLine>): ReplayBounds? {
    if (lines.isEmpty()) return null
    var south = Double.POSITIVE_INFINITY
    var west = Double.POSITIVE_INFINITY
    var north = Double.NEGATIVE_INFINITY
    var east = Double.NEGATIVE_INFINITY
    for (line in lines) for (point in line.points) {
        south = minOf(south, point.lat)
        west = minOf(west, point.lon)
        north = maxOf(north, point.lat)
        east = maxOf(east, point.lon)
    }
    return ReplayBounds(south, west, north, east)
}

// Снимок строится на рабочем потоке. Ключи Compose сравнивают экземпляры,
// не проходя все точки заново при каждом изменении времени воспроизведения.
internal class HikeReplay(val lines: List<ReplayLine>, val stops: List<HikeStop>) {
    val bounds = routeBounds(lines)
    val gradientIndices = lines.indices.filter { !lines[it].estimated }
        .sortedByDescending { lines[it].points.size }.take(64)
    fun linesUntil(timeMs: Long) = lines.mapNotNull { it.until(timeMs) }
    val startPoint = lines.minByOrNull { it.points.first().tsMs }?.points?.first()
    val endPoint = lines.maxByOrNull { it.points.last().tsMs }?.points?.last()
}

internal fun hikeReplay(track: List<TrackPoint>, stops: List<HikeStop>, strideMeters: Double = .75): HikeReplay {
    val lines = ArrayList<ReplayLine>()
    for (segment in routeSegments(track)) {
        if (segment.source != PositionSource.GPS && segment.source != PositionSource.PDR) continue
        val points = ArrayList<ReplayPoint>()
        for (i in 1 until segment.points.size) {
            val from = segment.points[i - 1]
            val to = segment.points[i]
            val time = to.tsUtcMs - from.tsUtcMs
            if (time <= 0) continue
            val speed = measuredSpeed(to, segment.source) ?: distanceM(from.lat, from.lon, to.lat, to.lon) * 3600 / time
            if (points.isEmpty()) points += ReplayPoint(from.tsUtcMs, from.lat, from.lon, measuredSpeed(from, segment.source) ?: speed)
            points += ReplayPoint(to.tsUtcMs, to.lat, to.lon, speed)
        }
        if (points.size >= 2) lines += ReplayLine(points, segment.source)
    }
    val stride = strideMeters.takeIf { it in .3..1.5 } ?: .75
    var anchor: Int? = null
    for ((index, point) in track.withIndex()) {
        val previous = track.getOrNull(index - 1)
        if (point.measurementGap || point.src == PositionSource.PAUSE ||
            previous != null && (point.tsUtcMs <= previous.tsUtcMs || !plausibleSteps(previous, point))
        ) anchor = null
        if (!point.isRoutePoint()) continue
        val from = anchor
        val gpsResumed = point.src == PositionSource.GPS && point.gpsPolicy >= 2 && point.breakBefore
        if (from != null && point.src != PositionSource.START &&
            (index - from > 1 || gpsResumed || point.tsUtcMs - track[from].tsUtcMs > MAX_ROUTE_FIX_INTERVAL_MS)
        ) {
            estimateReplayGap(track.subList(from, index + 1), stride)?.let(lines::add)
        }
        anchor = index
    }
    return HikeReplay(lines, stops.filter { it.position != null })
}

/** Display only. Both ends are recorded positions, while the curve between them is illustrative. */
private fun estimateReplayGap(samples: List<TrackPoint>, stride: Double): ReplayLine? {
    val start = samples.first()
    val end = samples.last()
    val elapsed = end.tsUtcMs - start.tsUtcMs
    val steps = end.steps - start.steps
    val chord = distanceM(start.lat, start.lon, end.lat, end.lon)
    val noise = maxOf(start.hdop, end.hdop).takeIf { it in 0.0..25.4 }?.times(3) ?: 0.0
    // Reject GPS jitter and implausible jumps across an otherwise unanchored gap.
    val distanceLimit = if (steps > 0) steps * 1.5 + 50 else elapsed * (20.0 / 3600) + 50
    if (chord <= maxOf(5.0, noise) || chord > distanceLimit) return null

    // GPS может отсутствовать долго. Сквозь пропуск самих измерений
    // не прокладываем даже приблизительный путь.
    var movingMs = 0L
    for (i in 1 until samples.size) {
        val dt = samples[i].tsUtcMs - samples[i - 1].tsUtcMs
        if (dt !in 1..MAX_SAMPLE_GAP_MS) return null
        if (steps == 0 || samples[i].steps > samples[i - 1].steps) movingMs += dt
    }
    if (movingMs <= 0) return null
    val speed = (if (steps > 0) steps * stride else chord) * 3600 / movingMs
    val dx = Math.toRadians(longitudeDelta(start.lon, end.lon))
    val startY = mercatorY(start.lat)
    val dy = mercatorY(end.lat) - startY
    val bend = minOf(.09, 75 / chord)
    fun progress(point: TrackPoint): Double =
        if (steps > 0) (point.steps - start.steps).toDouble() / steps
        else (point.tsUtcMs - start.tsUtcMs).toDouble() / elapsed

    val curve = buildList {
        add(ReplayPoint(start.tsUtcMs, start.lat, start.lon, speed))
        for (i in 1 until samples.size) {
            val a = samples[i - 1]
            val b = samples[i]
            val from = progress(a)
            val to = progress(b)
            val duration = b.tsUtcMs - a.tsUtcMs
            val slices = ceil((to - from) * 24).toLong().coerceIn(1, duration).toInt()
            for (slice in 1..slices) {
                val fraction = slice.toDouble() / slices
                val t = from + (to - from) * fraction
                val offset = 4 * t * (1 - t) * bend
                val longitude = start.lon + Math.toDegrees(dx * t - dy * offset)
                val latitude = Math.toDegrees(atan(sinh(startY + dy * t + dx * offset)))
                val time = a.tsUtcMs + duration * slice / slices
                add(when (t) {
                    0.0 -> ReplayPoint(time, start.lat, start.lon, speed)
                    1.0 -> ReplayPoint(time, end.lat, end.lon, speed)
                    else -> ReplayPoint(time, latitude, (longitude + 540) % 360 - 180, speed)
                })
            }
        }
    }
    return ReplayLine(curve, PositionSource.NONE)
}

private fun measuredSpeed(point: TrackPoint, source: PositionSource): Double? =
    point.speedKmh.takeIf { source == PositionSource.GPS && it.isFinite() && it > 0 }

internal fun longitudeDelta(from: Double, to: Double): Double = (to - from + 540) % 360 - 180

internal fun mercatorY(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878)) / 2))
