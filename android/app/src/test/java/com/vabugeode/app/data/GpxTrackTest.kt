package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class GpxTrackTest {
    private val t = 1_798_761_600_000L

    private fun point(i: Int, lon: Double = 20.0 + i / 10000.0) = TrackPoint(
        tsUtcMs = t + i * 1000L, lat = 0.0, lon = lon, altGps = 36.0, sats = 6, hdop = 1.4,
        speedKmh = 4.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 26.0, tempCorr = 25.0, humidity = 50.0, pressureHpa = 1013.0,
        altBaro = 57.0, battV = 4.1, battMa = 15.0, battPercent = 80, steps = i,
        headingDeg = 110.0, src = PositionSource.GPS, markId = null,
    )

    private fun mark(lon: Double?, label: String = "Вода") = Mark(1, t, MarkType.TEXT, label, 0.0, lon)

    private fun GpxTrack.parse(): Element {
        val buffer = ByteArrayOutputStream()
        assertEquals(summary(), writeTo(buffer))
        val root = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(buffer.toByteArray().inputStream()).documentElement
        assertEquals("http://www.topografix.com/GPX/1/1", root.namespaceURI)
        assertEquals("1.1", root.getAttribute("version"))
        assertEquals(summary().points, root.getElementsByTagName("trkpt").length)
        assertEquals(summary().marks, root.getElementsByTagName("wpt").length)
        assertEquals(summary().segments, root.getElementsByTagName("trkseg").length)
        return root
    }

    @Test fun onlyRecordedLocationsWithNoConnectionsThroughPausesOrEstimates() {
        val fixes = (1..15).map { point(it) }.toMutableList()
        fixes[1] = fixes[1].copy(src = PositionSource.PAUSE)
        fixes[3] = fixes[3].copy(src = PositionSource.PDR)
        fixes[5] = fixes[5].copy(uncertain = true)
        fixes[7] = fixes[7].copy(spoof = true)
        fixes[9] = fixes[9].copy(lat = Double.NaN)
        fixes[11] = fixes[11].copy(breakBefore = true)
        fixes[12] = fixes[12].copy(measurementGap = true)
        val gpx = GpxTrack(fixes, listOf(mark(20.0)), GpxOptions())
        assertEquals(GpxSummary(10, 8, 0), gpx.summary())
        val result = gpx.parse()
        assertEquals("0.0000000", (result.getElementsByTagName("trkpt").item(0) as Element).getAttribute("lat"))
        assertEquals("36.0", result.getElementsByTagName("ele").item(0).textContent)
        assertEquals(java.time.Instant.ofEpochMilli(t + 1000), java.time.Instant.parse(
            result.getElementsByTagName("time").item(0).textContent))
    }

    @Test fun repetitionsRareFixesAndCounterResetsStartNewSegments() {
        val route = listOf(point(1), point(1), point(0), point(301), point(302).copy(steps = 0))
        val copy = GpxTrack(route, emptyList(), GpxOptions())
        assertEquals(GpxSummary(5, 5, 0), copy.summary())
        copy.parse()
    }

    @Test fun marksNeedBothCoordinatesAndKeepXmlTextAndRealZeroAxes() {
        val marks = listOf(mark(null), mark(0.0), mark(191.0), mark(Double.NaN),
            mark(0.0, "Мост < & > 🏕\u0000\uD800").copy(lat = 0.0000001),
            mark(180.0).copy(id = -2), mark(-0.0000001, ""))
        val copy = GpxTrack(emptyList(), marks, GpxOptions(marks = true))
        assertEquals(GpxSummary(0, 0, 3), copy.summary())
        val result = copy.parse()
        assertEquals(0, result.getElementsByTagName("trk").length)
        val list = result.getElementsByTagName("wpt")
        assertEquals("Мост < & > 🏕", list.item(0).textContent.substringAfter('Z'))
        assertEquals("0.0000001", (list.item(0) as Element).getAttribute("lat"))
        assertEquals("-180.0000000", (list.item(1) as Element).getAttribute("lon"))
        assertEquals("-0.0000001", (list.item(2) as Element).getAttribute("lon"))
        assertEquals(2, result.getElementsByTagName("time").length)
    }

    @Test fun maskedCopyAlsoSkipsReturnsNearHomeAndRemovesDates() {
        val points = listOf(10.0, 10.01, 10.011, 10.0, 9.99, 10.01, 10.02, 10.03)
            .mapIndexed { i, lon -> point(i, lon) }
        val copy = GpxTrack(points, listOf(mark(10.0, "Дом"), mark(10.029), mark(10.02)), GpxOptions(true, true))
        // Two separate visits to the starting circle. The jump from 9.99 to 10.01
        // crosses that circle even though the endpoints are both outside.
        assertEquals(GpxSummary(5, 3, 1), copy.summary())
        val result = copy.parse()
        assertEquals(0, result.getElementsByTagName("time").length)
        assertFalse(result.textContent.contains("Дом"))
        assertEquals("Вода", result.getElementsByTagName("wpt").item(0).textContent)
        assertEquals(8, points.size)
    }

    @Test fun maskDoesNotLeakAcrossTheDateLineOrWhenGpsIsMissing() {
        val copy = GpxTrack(listOf(point(0, 179.999), point(1, -179.999), point(2, 179.998)),
            listOf(mark(-179.9999)), GpxOptions(true, true))
        assertTrue(copy.summary().empty)
        assertTrue(GpxTrack(emptyList(), listOf(mark(1.0)), GpxOptions(true, true)).summary().empty)
    }

    @Test fun northward300mAtTheEquatorIsInsideEvenWithSphericalDistance() {
        val points = listOf(point(0, 1.0), point(1, 1.0).copy(lat = 0.002713),
            point(2, 1.0).copy(lat = 0.00275), point(3, 1.0))
        val marks = listOf(mark(1.0).copy(lat = 0.002713))
        // WGS84 northing 299.99 m, spherical distance 301.67 m.
        assertEquals(GpxSummary(1, 1, 0), GpxTrack(points, marks, GpxOptions(true, true)).summary())
    }

    @Test fun privacyExcludesTheStartEvenWhenFirstFixIsMuchLater() {
        val route = listOf(point(0, 10.0), point(1, 10.2), point(2, 10.5))
        val automatic = mark(9.8, "Старт").copy(id = START_MARK)
        assertEquals(0, GpxTrack(route, listOf(automatic), GpxOptions(true, true)).summary().marks)
        assertEquals(1, GpxTrack(route, listOf(automatic), GpxOptions(true, false)).summary().marks)
    }

    @Test fun onlyUsesTheCompletedHikeWindowForPositionsAndBothHiddenEdges() {
        val points = List(7) { i -> point(i, 10.0 + i / 100.0) }
        val interval = points[2].tsUtcMs..points[4].tsUtcMs
        val plain = GpxTrack(points, emptyList(), GpxOptions(), interval)
        val masked = GpxTrack(points, emptyList(), GpxOptions(hideEnds = true), interval)
        assertEquals(3, plain.summary().points)
        assertEquals(1, masked.summary().points)
        val middle = masked.parse().getElementsByTagName("trkpt").item(0) as Element
        assertEquals("10.0300000", middle.getAttribute("lon"))
    }

    @Test fun writeFailureAndCancellationPropagateToTheCaller() {
        val gpx = GpxTrack(List(2000) { point(it) }, emptyList(), GpxOptions())
        val disk = object : OutputStream() {
            override fun write(b: Int) = throw IOException("full")
        }
        assertThrows(IOException::class.java) { gpx.writeTo(disk) }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            gpx.writeTo(ByteArrayOutputStream()) { if (++checks > 2) throw CancellationException() }
        }
        assertEquals(3, checks)
    }
}
