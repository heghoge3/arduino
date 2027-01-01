package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToLong

/** A GPX copy is for another map. The original measurements and estimates stay in ПОЛИМЕР. */
internal data class GpxOptions(val marks: Boolean = false, val hideEnds: Boolean = false)

internal data class GpxSummary(val points: Int, val segments: Int, val marks: Int) {
    val empty get() = points == 0 && marks == 0
}

private fun TrackPoint.recordedFix() =
    src == PositionSource.GPS && isRoutePoint() && (lat != 0.0 || lon != 0.0)

// distanceM uses a sphere. On WGS84 along the equator's meridian,
// 300 m can read as 301.69 m. Allow for this and GPX decimal rounding.
private const val MASK_M = 302.0

private class EndMask(val first: TrackPoint, val last: TrackPoint) {
    fun hides(lat: Double, lon: Double): Boolean =
        distanceM(lat, lon, first.lat, first.lon) <= MASK_M ||
            distanceM(lat, lon, last.lat, last.lon) <= MASK_M
}

/** [visibleMarks] must come from the same filtered list as the map, including local edits. */
internal class GpxTrack(
    private val track: List<TrackPoint>,
    private val visibleMarks: List<Mark>,
    val options: GpxOptions,
    private val interval: LongRange = Long.MIN_VALUE..Long.MAX_VALUE,
) {
    private fun TrackPoint.matches() = tsUtcMs in interval && recordedFix()

    // A long hike can start with hours without a fix. Defer the scan to the
    // worker doing the preview or export instead of scanning on a UI click.
    private val mask by lazy(LazyThreadSafetyMode.NONE) {
        if (!options.hideEnds) return@lazy null
        val first = track.firstOrNull { it.matches() }
        val last = track.lastOrNull { it.matches() }
        if (first != null && last != null) EndMask(first, last) else null
    }

    private fun include(mark: Mark): Boolean = options.marks && mark.canNavigate &&
        (!options.hideEnds || mark.id != START_MARK && mask?.hides(mark.lat!!, mark.lon!!) == false)

    private inline fun visit(check: () -> Unit, point: (TrackPoint, Boolean) -> Unit) {
        val mask = this.mask
        var previous: TrackPoint? = null
        var previousToStart = 0.0
        var previousToEnd = 0.0
        for ((index, current) in track.withIndex()) {
            if (index % 256 == 0) check()
            if (!current.matches()) {
                previous = null
                continue
            }
            val from = previous
            var start = from == null || current.breakBefore || current.measurementGap ||
                current.tsUtcMs - from.tsUtcMs !in 1..MAX_ROUTE_FIX_INTERVAL_MS ||
                !plausibleSteps(from, current)
            if (mask != null) {
                val toStart = distanceM(current.lat, current.lon, mask.first.lat, mask.first.lon)
                val toEnd = distanceM(current.lat, current.lon, mask.last.lat, mask.last.lon)
                if (toStart <= MASK_M || toEnd <= MASK_M) {
                    previous = null
                    continue
                }
                // Do not join infrequent samples across a hidden circle.
                // Any path via the circle must be at least d1 + d2 - 2r.
                if (!start && from != null) {
                    val limit = distanceM(current.lat, current.lon, from.lat, from.lon) + 2 * MASK_M
                    start = previousToStart + toStart <= limit || previousToEnd + toEnd <= limit
                }
                previousToStart = toStart
                previousToEnd = toEnd
            }
            point(current, start)
            previous = current
        }
    }

    fun summary(check: () -> Unit = {}): GpxSummary {
        var points = 0
        var segments = 0
        visit(check) { _, start ->
            points++
            if (start) segments++
        }
        var marks = 0
        if (options.marks) {
            for ((index, mark) in visibleMarks.withIndex()) {
                if (index % 256 == 0) check()
                if (include(mark)) marks++
            }
        }
        return GpxSummary(points, segments, marks)
    }

    /** The caller owns [stream]. No second in-memory copy of the encoded track. */
    fun writeTo(stream: OutputStream, check: () -> Unit = {}): GpxSummary {
        check()
        val out = stream.bufferedWriter(Charsets.UTF_8)
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write("<gpx version=\"1.1\" creator=\"ПОЛИМЕР\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        var marks = 0
        for ((index, mark) in visibleMarks.withIndex()) {
            if (index % 256 == 0) check()
            if (!include(mark)) continue
            out.location("wpt", mark.lat!!, mark.lon!!)
            if (!options.hideEnds && !mark.isPlanned) out.utc(mark.tsUtcMs)
            out.write("<name>")
            out.xmlText(mark.text.ifBlank { mark.type.title })
            out.write("</name></wpt>\n")
            marks++
        }
        var points = 0
        var segments = 0
        visit(check) { item, start ->
            if (start) {
                out.write(if (segments == 0) "<trk><name>ПОЛИМЕР</name>\n" else "</trkseg>\n")
                out.write("<trkseg>\n")
                segments++
            }
            out.location("trkpt", item.lat, item.lon)
            item.altGps?.takeIf { it.isFinite() && it in -1000.0..20000.0 }?.let {
                out.write("<ele>")
                out.write(java.math.BigDecimal.valueOf(it).toPlainString())
                out.write("</ele>")
            }
            if (!options.hideEnds) out.utc(item.tsUtcMs)
            out.write("</trkpt>\n")
            points++
        }
        if (segments > 0) out.write("</trkseg></trk>\n")
        out.write("</gpx>\n")
        out.flush()
        return GpxSummary(points, segments, marks)
    }
}

private fun Writer.utc(time: Long) {
    if (time !in 1L..4_294_967_295_999L) return
    write("<time>")
    write(Instant.ofEpochMilli(time).toString())
    write("</time>")
}

private fun Writer.location(tag: String, lat: Double, lon: Double) {
    write("<$tag lat=\"")
    coordinate(lat, longitude = false)
    write("\" lon=\"")
    coordinate(lon, longitude = true)
    write("\">")
}

// GPX 1.1 requires decimal degrees, no scientific notation and longitude strictly below +180.
private fun Writer.coordinate(value: Double, longitude: Boolean) {
    val scaled = (value * 10_000_000).roundToLong()
    if (scaled < 0 || (longitude && scaled == 1_800_000_000L)) append('-')
    val digits = abs(scaled).toString().padStart(8, '0')
    write(digits, 0, digits.length - 7)
    append('.')
    write(digits, digits.length - 7, 7)
}

private fun Writer.xmlText(text: String) {
    var i = 0
    while (i < text.length) {
        val code = text.codePointAt(i)
        when (code) {
            '&'.code -> write("&amp;")
            '<'.code -> write("&lt;")
            '>'.code -> write("&gt;")
            9, 10, 13, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF ->
                write(text, i, Character.charCount(code))
        }
        i += Character.charCount(code)
    }
}
