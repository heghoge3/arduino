package com.vabugeode.app.data

import com.vabugeode.app.model.BlacklistPoint
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.store.StoreDao
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Сводка похода для списка */
data class HikeSummary(
    val device: String,
    val hike: Long,          // hike_start, Unix-с — он же ключ в базе
    val name: String?,       // своё название; null — показываем дату
    val startMs: Long,
    val endMs: Long,
    val km: Double,
    val tempMin: Double,
    val tempMax: Double,
    val marks: Int,
    val spoofPoints: Int,
    val points: Int,
    val phase: Int? = null,
    val completedAtMs: Long? = null,
    val preview: List<List<RoutePreviewPoint>> = emptyList(),
    val number: Int? = null,
    val remoteDeleted: Boolean = false,
    val contentRevision: Long = 0,
    val imprint: HikeImprint? = null,
) {
    val localOnly get() = remoteDeleted || device.startsWith("restored:")
    val demo get() = device == VIRTUAL_ID
}

/** Координаты, пригодные для нанесения на карту. */
fun TrackPoint.isRoutePoint(): Boolean = !uncertain && lat.isFinite() && lon.isFinite() &&
    lat in -90.0..90.0 && lon in -180.0..180.0 &&
    (src == PositionSource.START || src == PositionSource.PDR || (src == PositionSource.GPS && !spoof))

// Позиция и точки относятся к одному снимку. Даже после долгой потери GPS
// маркер доступен сразу, пока линии карты ещё рассчитываются.
internal class PublishedTrack(
    source: Collection<TrackPoint>,
    zones: List<BlacklistPoint> = emptyList(),
) : AbstractList<TrackPoint>(), RandomAccess {
    // Take ownership once, before deriving either index. No link to the mutable
    // map or to a previously published track survives a correction.
    private val samples = excludeBlacklisted(source.toList(), zones)
    override val size get() = samples.size
    override fun get(index: Int) = samples[index]
    val lastGps = samples.findGpsPoint()

    // STATUS changes every second. Cache only the latest suffix, never an
    // earlier view of the same hike, and do no work until a stop is requested.
    @Volatile private var stopIndex = -1
    internal fun latestStopIndex(): Int {
        if (samples.isEmpty()) return -1
        val known = stopIndex
        if (known >= 0) return known
        val computed = stopStartIndex(samples, samples.lastIndex)
        stopIndex = computed
        return computed
    }
}

private fun List<TrackPoint>.findGpsPoint() = lastOrNull { it.src == PositionSource.GPS && it.isRoutePoint() }

internal fun List<TrackPoint>.lastGpsPoint() = if (this is PublishedTrack) lastGps else findGpsPoint()

data class RouteSegment(val points: List<TrackPoint>, val source: PositionSource)
data class RoutePreviewPoint(val x: Float, val y: Float)

private fun routePreview(segments: List<RouteSegment>): List<List<RoutePreviewPoint>> {
    val visible = segments.filter { it.source != PositionSource.NONE }
        .sortedByDescending { it.points.size }.take(16)
    val origin = visible.firstOrNull()?.points?.first() ?: return emptyList()
    val longitudeScale = cos(Math.toRadians(origin.lat))
    val paths = visible.sortedBy { it.points.first().tsUtcMs }.map { segment ->
        val count = minOf(64, segment.points.size)
        List(count) { index ->
            val p = segment.points[(index * segment.points.lastIndex.toLong() / (count - 1)).toInt()]
            val longitude = (p.lon - origin.lon + 540) % 360 - 180
            RoutePreviewPoint((longitude * longitudeScale).toFloat(), (origin.lat - p.lat).toFloat())
        }
    }
    val all = paths.flatten()
    return if (all.any { it != all.first() }) paths else emptyList()
}

internal const val MAX_ROUTE_FIX_INTERVAL_MS = 120_000L

private fun continuous(a: TrackPoint, b: TrackPoint): Boolean {
    if (b.breakBefore || b.measurementGap || !plausibleSteps(a, b) || b.tsUtcMs - a.tsUtcMs !in 0..MAX_ROUTE_FIX_INTERVAL_MS) return false
    if (a.src == PositionSource.PDR && b.src == PositionSource.PDR) {
        val steps = b.steps - a.steps
        if (steps < 0 || distanceM(a.lat, a.lon, b.lat, b.lon) > steps * 1.6 + 5) return false
    }
    return true
}

internal fun TrackPoint.validReplayFix() = tsUtcMs > 0 && src == PositionSource.GPS &&
    isRoutePoint() && !measurementGap && sats >= 4 && hdop in .1..5.0 && (lat != 0.0 || lon != 0.0)

/** Archive pins use a recorded fix, never an interpolation or the phone's current position.
 * The review receives the chronological track. Require unambiguous endpoints on both sides
 * of a fractional seek. A gap, pause or a change of position source blocks the shortcut. */
internal fun List<TrackPoint>.replayFix(at: Long, start: Long, end: Long): TrackPoint? {
    if (at <= 0L || at !in start..end) return null
    fun fix(i: Int): TrackPoint? {
        val point = getOrNull(i) ?: return null
        return point.takeIf {
            it.validReplayFix() && it.tsUtcMs in start..end &&
                it.tsUtcMs != getOrNull(i - 1)?.tsUtcMs && it.tsUtcMs != getOrNull(i + 1)?.tsUtcMs
        }
    }
    val index = binarySearchBy(at) { it.tsUtcMs }
    if (index >= 0) return fix(index)
    val left = fix(-index - 2) ?: return null
    val right = fix(-index - 1) ?: return null
    if (right.tsUtcMs - left.tsUtcMs !in 1..30_000L || !continuous(left, right) ||
        distanceM(left.lat, left.lon, right.lat, right.lon) > 50.0) return null
    return if (at - left.tsUtcMs <= right.tsUtcMs - at) left else right
}

/** Только представление: SD и исходные POINT не меняются. Коррекция — лишь к чистому GPS. */
fun correctedRoute(track: List<TrackPoint>): List<TrackPoint> {
    if (track.none { it.src == PositionSource.PDR }) return track
    val out = track.toMutableList()
    var i = 0
    while (i < track.size) {
        if (track[i].src != PositionSource.PDR || !track[i].isRoutePoint()) { i++; continue }
        val start = i
        while (i + 1 < track.size && track[i + 1].src == PositionSource.PDR &&
            track[i + 1].isRoutePoint() && continuous(track[i], track[i + 1])) i++
        val end = i++
        // После сброса счётчика нельзя трактовать участок как привязанный телефоном.
        if (start > 0 && !plausibleSteps(track[start - 1], track[start])) continue
        val gps = track.getOrNull(end + 1) ?: continue
        if (gps.src != PositionSource.GPS || !gps.isRoutePoint() || !continuous(track[end], gps)) continue
        val anchor = track.getOrNull(start - 1)?.takeIf {
            it.src == PositionSource.GPS && it.isRoutePoint() && continuous(it, track[start])
        }
        val firstSteps = anchor?.steps ?: track[start].steps
        val steps = track[end].steps - firstSteps
        if (steps < 0 || (anchor != null && steps == 0) || (start..end).any { track[it].steps < firstSteps }) continue
        val error = distanceM(track[end].lat, track[end].lon, gps.lat, gps.lon)
        // Грубый скачок не растягивает пройденный путь через весь город.
        val limit = if (anchor == null) 2000.0 else minOf(2000.0, maxOf(100.0, steps * 0.75 * 1.5))
        if (error > limit) continue
        val dLat = gps.lat - track[end].lat
        val dLon = ((gps.lon - track[end].lon + 540.0) % 360.0) - 180.0
        for (j in start..end) {
            val weight = if (anchor == null) 1.0 else (track[j].steps - firstSteps).toDouble() / steps
            if (weight !in 0.0..1.0) continue
            val lat = track[j].lat + dLat * weight
            val lon = ((track[j].lon + dLon * weight + 540.0) % 360.0) - 180.0
            if (lat in -90.0..90.0) out[j] = track[j].copy(lat = lat, lon = lon)
        }
    }
    return out
}

/** GPS — сплошной; оценка по шагам, включая стыки с GPS, — пунктир. */
fun routeSegments(track: List<TrackPoint>): List<RouteSegment> {
    val out = ArrayList<RouteSegment>()
    var cur = ArrayList<TrackPoint>()
    fun flush() {
        if (cur.size > 1) out += RouteSegment(cur.toList(), cur.first().src)
        cur = ArrayList()
    }
    for ((index, p) in correctedRoute(track).withIndex()) {
        if(p.breakBefore)flush()
        if (!p.isRoutePoint()) { flush(); continue }
        val prev = cur.lastOrNull()
        if (prev != null && !continuous(track[index - 1], track[index])) flush()
        else if (prev != null && prev.src != p.src) {
            val d = distanceM(prev.lat, prev.lon, p.lat, p.lon)
            if (prev.src == PositionSource.GPS && p.src == PositionSource.PDR &&
                p.steps >= prev.steps && d <= maxOf(100.0, (p.steps - prev.steps) * 1.5)) {
                flush(); cur += prev.copy(src = PositionSource.PDR)
            } else {
                // Совмещённый конец приблизительного участка после коррекции.
                if (prev.src == PositionSource.PDR && d < 3) cur += p.copy(src = PositionSource.PDR)
                flush()
            }
        }
        cur += p
    }
    flush()
    out += gapSegments(track)
    return out
}

/** Пунктир — только связь известных привязок, а не измеренные промежуточные координаты. */
fun gapSegments(track: List<TrackPoint>): List<RouteSegment> {
    val out=ArrayList<RouteSegment>()
    var anchor: TrackPoint?=null
    var previous: TrackPoint?=null
    var missing=false
    for (p in track) {
        val prev=previous
        if (p.measurementGap || p.breakBefore || p.src==PositionSource.PAUSE || (prev!=null &&
            (p.tsUtcMs-prev.tsUtcMs !in 0..180_000 || !plausibleSteps(prev, p)))) { anchor=null; missing=false }
        previous=p
        if (p.src==PositionSource.START && p.isRoutePoint()) { anchor=p; missing=true; continue }
        if (p.src==PositionSource.GPS && p.isRoutePoint()) {
            val a=anchor
            if (a!=null && missing && p.steps>=a.steps &&
                distanceM(a.lat,a.lon,p.lat,p.lon)<=(p.steps-a.steps)*1.5+50) {
                out+=RouteSegment(listOf(a,p),PositionSource.NONE)
            }
            anchor=p; missing=false
        } else if (p.src==PositionSource.NONE || p.spoof) missing=true
        else if (p.src==PositionSource.PDR) { anchor=null; missing=false }
    }
    return out
}

/** Оценка по сохранённым точкам и шагам между достоверными участками. */
fun trackKm(track: List<TrackPoint>, strideM: Double = .75): Double = trackKm(track, routeSegments(track), strideM)

/**
 * A brief burst of GPS can end before displacement exceeds receiver noise.
 * Only real steps since the last confirmed span can fill this small remainder.
 * A following NONE sample ends the fix, so a later position cannot also use it.
 */
internal fun stepsBeforeSignalLoss(
    anchor: TrackPoint, last: TrackPoint, next: TrackPoint?, stride: Double,
): Double {
    if (next?.src != PositionSource.NONE || next.spoof || next.uncertain ||
        (next.gpsPolicy < 2 && com.vabugeode.app.model.GpsEvidence.recoveryOnly(next.spoofMask)) ||
        !continuousForPace(last, next) ||
        last.steps <= anchor.steps || anchor.steps < 0 ||
        last.tsUtcMs - anchor.tsUtcMs !in 1..MAX_ROUTE_FIX_INTERVAL_MS ||
        !plausibleSteps(anchor, last)) return 0.0
    val walked = (last.steps - anchor.steps) * stride
    val hdop = last.hdop.takeIf { it in 0.0..25.4 } ?: 0.0
    // Allow 10 micrometres at the fixed point HDOP boundary, as in the firmware.
    return walked.takeIf { it <= maxOf(5.0, hdop * 3) + stride + 1e-5 } ?: 0.0
}

private fun trackKm(track: List<TrackPoint>, segments: List<RouteSegment>, strideM: Double): Double {
    val stride = validStride(strideM)
    var at = 0
    var meters=0.0
    for (segment in segments) {
        if (segment.source != PositionSource.GPS && segment.source != PositionSource.PDR) continue
        var prev = segment.points.first()
        for (i in 1 until segment.points.size) {
            val p = segment.points[i]
            val distance = distanceM(prev.lat, prev.lon, p.lat, p.lon)
            val moved = if (segment.source == PositionSource.GPS) {
                // Как в walking::Distance. Диапазон POINT исключает подстановку 99,9 при отсутствии HDOP.
                val hdop = p.hdop.takeIf { it in 0.0..25.4 } ?: 0.0
                distance > maxOf(5.0, hdop * 3.0)
            } else {
                distance >= 3.0
            }
            if (moved) {
                meters += distance
                prev = p
            }
        }
        val last = segment.points.last()
        if (segment.source == PositionSource.GPS && last.steps > prev.steps && last !== track.last()) {
            // GPS samples are shared with the source in chronological order.
            while (at < track.size && track[at] != last) at++
            meters += stepsBeforeSignalLoss(prev, last, track.getOrNull(at + 1), stride)
        }
    }
    for (i in 1 until track.size) {
        val a = track[i - 1]
        val b = track[i]
        if (continuousForPace(a, b) && stepsOnly(a, b)) meters += (b.steps - a.steps) * stride
    }
    return meters.alignKilometer() / METERS_PER_KILOMETER
}

fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
    return 2 * r * asin(sqrt(a.coerceIn(0.0,1.0)))
}

fun summarize(device: String, hike: Long, name: String?, track: List<TrackPoint>, marks: List<Mark>, strideM: Double = .75): HikeSummary {
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    var spoofPoints = 0
    for (p in track) {
        if (p.tempRaw.isFinite()) {
            low = minOf(low, p.tempRaw)
            high = maxOf(high, p.tempRaw)
        }
        if (p.spoof) spoofPoints++
    }
    val segments = routeSegments(track)
    val preview = routePreview(segments)
    val km = trackKm(track, segments, strideM)
    return HikeSummary(
        device = device, hike = hike, name = name,
        startMs = hike * 1000,
        // Конец не раньше начала (старые записи по неверным часам)
        endMs = maxOf(track.lastOrNull()?.tsUtcMs ?: 0L, hike * 1000),
        km = km,
        tempMin = low.takeIf { it.isFinite() } ?: Double.NaN,
        tempMax = high.takeIf { it.isFinite() } ?: Double.NaN,
        marks = marks.size,
        spoofPoints = spoofPoints,
        points = track.size,
        preview = preview,
        imprint = hikeImprint(track, hike * 1000, preview, km),
    )
}

/** Трек похода из базы (сырые POINT → точки) */
suspend fun StoreDao.loadTrack(device: String, hike: Long): List<TrackPoint> =
    points(device, hike).mapNotNull { row ->
        (runCatching { Codec.decodeMsg(row.data) }.getOrNull() as? PointMsg)?.toTrackPoint()
    }

suspend fun StoreDao.loadMarks(device: String, hike: Long): List<Mark> =
    marks(device, hike).mapNotNull { row ->
        (runCatching { Codec.decodeMsg(row.data) }.getOrNull() as? MarkMsg)?.toMark()
    }
