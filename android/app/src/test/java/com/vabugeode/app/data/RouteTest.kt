package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.model.SpoofReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    @Test
    fun recoveryReasonUsesHighBitOfWireMask() {
        assertEquals(listOf(SpoofReason.RECOVERY), SpoofReason.fromMask(0x80))
    }
    private fun point(lat: Double, src: PositionSource = PositionSource.GPS, spoof: Boolean = false) = TrackPoint(
        tsUtcMs = 0, lat = lat, lon = 30.0, altGps = null, sats = 8, hdop = 1.0,
        speedKmh = 0.0, spoof = spoof, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = 0,
        headingDeg = 0.0, src = src, markId = null,
    )

    @Test
    fun publishedTrackHasTheLatestValidGpsWithoutWaitingForRouteGeometry() {
        val gps = point(1.0)
        val invalid = listOf(point(2.0, PositionSource.NONE), point(3.0, PositionSource.PDR),
            point(4.0, spoof = true), point(5.0).copy(uncertain = true))
        val list = listOf(gps) + invalid
        val published = PublishedTrack(list)
        assertEquals(list, published)
        assertTrue(published.lastGpsPoint() === gps)
        assertEquals(null, PublishedTrack(invalid).lastGpsPoint())
        assertEquals(null, PublishedTrack(emptyList()).lastGpsPoint())
    }

    @Test
    fun invalidPositionsBreakLineAndDistance() {
        val invalid = listOf(point(60.5, PositionSource.NONE), point(60.5, spoof = true),
            point(60.5, PositionSource.PAUSE), point(Double.NaN))
        for (p in invalid) {
            val track = listOf(point(60.0), point(60.001), p, point(61.0), point(61.001))
            val segments = routeSegments(track)
            assertEquals(2, segments.size)
            assertEquals(listOf(2, 2), segments.map { it.points.size })
            assertEquals(0.2224, trackKm(track), 0.001)
        }
    }

    @Test
    fun onlySpoofOrUnknownPositionsProduceNoRoute() {
        val track = listOf(point(60.0, PositionSource.NONE), point(60.1, spoof = true))
        assertTrue(routeSegments(track).isEmpty())
        assertEquals(0.0, trackKm(track), 0.0)
    }

    @Test
    fun historyIgnoresGpsNoiseBelowTheLiveDistanceThreshold() {
        val start = point(60.0).copy(hdop = 3.0)
        val noisyFix = start.copy(tsUtcMs = 5_000, lon = 30.00015)
        val finish = start.copy(tsUtcMs = 10_000, lat = 60.00009, steps = 13)
        val track = listOf(start, noisyFix, finish)

        val expectedKm = distanceM(start.lat, start.lon, finish.lat, finish.lon) / 1000
        assertEquals(expectedKm, summarize("gadget", 0, null, track, emptyList()).km, 0.000001)
        assertEquals(track, routeSegments(track).single().points)
    }

    @Test
    fun historyUsesFiveMeterFloorWhenHdopIsMissing() {
        val start = point(60.0).copy(hdop = 99.9)
        val nearbyFix = start.copy(tsUtcMs = 5_000, lat = 60.000035)
        val finish = start.copy(tsUtcMs = 10_000, lat = 60.00006)
        val expectedKm = distanceM(start.lat, start.lon, finish.lat, finish.lon) / 1000

        assertEquals(expectedKm, trackKm(listOf(start, nearbyFix, finish)), 0.000001)
    }

    @Test
    fun repeatedManualAnchorsCountStepsWithoutAddingTheChord() {
        val first = point(60.0, PositionSource.START)
        val second = first.copy(tsUtcMs = 60_000, lat = 60.00067, steps = 100)

        assertEquals(0.075, trackKm(listOf(first, second)), 0.000001)
    }
}
