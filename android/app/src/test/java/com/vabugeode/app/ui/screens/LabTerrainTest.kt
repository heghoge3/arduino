package com.vabugeode.app.ui.screens

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class LabTerrainTest {
    private fun point(seconds: Int) = TrackPoint(
        tsUtcMs = seconds * 1000L, lat = 60.0, lon = 30.0 + seconds * .00001, altGps = null, sats = 8, hdop = 1.0,
        speedKmh = 4.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = seconds,
        headingDeg = 0.0, src = PositionSource.GPS, markId = null, relativeAltitudeM = seconds.toDouble(),
    )

    @Test fun noConnectorAcrossUntrustedOrMissingFixes() {
        for (middle in listOf(
            point(3).copy(uncertain = true), point(3).copy(spoof = true),
            point(3).copy(src = PositionSource.NONE), point(3).copy(src = PositionSource.PAUSE),
            point(3).copy(lon = 181.0), point(3).copy(lat = Double.NaN),
        )) {
            val route = terrainRoute(listOf(point(1), point(2), middle, point(4), point(5)), 1000L)
            assertEquals(1, route.gaps)
            assertEquals(listOf(1000L, 2000L, 4000L, 5000L), route.fixes.map { it.time })
            assertNull(TrailMeasurement(route.fixes.first(), route.fixes.last()).along)
            assertEquals(1, route.nearest(2_900L))
            assertEquals(2, route.nearest(3_100L))
        }
    }

    @Test fun recordedRouteBreaksRemainVisible() {
        for (after in listOf(point(4).copy(breakBefore = true), point(4).copy(measurementGap = true), point(3600))) {
            val route = terrainRoute(listOf(point(1), point(2), after, point(after.steps + 1)), 1000L)
            assertEquals(1, route.gaps)
            assertTrue(route.fixes[2].beginsSection)
        }
    }

    @Test fun projectionNearDateLineIsLocal() {
        val route = terrainRoute(listOf(point(1).copy(lon = 179.9999), point(2).copy(lon = -179.9999)), 1000L)
        assertEquals(11.12, (route.east - route.west).toDouble(), .02)
        assertEquals(11.12, TrailMeasurement(route.fixes.first(), route.fixes.last()).metres, .02)
    }

    @Test fun rulerSeparatesDirectDistanceFromPolylineAndPreservesEndpointOrder() {
        val route = terrainRoute(listOf(point(1), point(11).copy(lat = 60.0001), point(21)), 1000L)
        val a = route.fixes.first()
        val b = route.fixes.last()
        val span = TrailMeasurement(a, b)
        val reversed = TrailMeasurement(b, a)
        assertTrue(span.along!! > span.metres * 2)
        assertEquals(span.along, reversed.along)
        assertEquals(20_000L, reversed.duration)
        assertEquals(-20.0, reversed.altitudeChange!!, .001)
        assertFalse(span.pathApproximate)
        assertNull(TrailMeasurement(a, b.copy(point = b.point.copy(relativeAltitudeM = null))).altitudeChange)
    }

    @Test fun stepsAreNotGpsAndDontInheritInstantaneousSpeed() {
        val route = terrainRoute(listOf(point(1), point(2), point(3).copy(src = PositionSource.PDR),
            point(4).copy(src = PositionSource.PDR)), 1000L)
        assertTrue(route.hasSteps)
        assertEquals(0, route.gaps)
        assertEquals(4, route.fixes.size)
        assertTrue(route.fixes.last().speed.isNaN())
        assertTrue(TrailMeasurement(route.fixes.first(), route.fixes.last()).pathApproximate)
    }

    @Test fun overlayScalesAreIndependentAndExact() {
        val first = listOf(1L to -6.0, 3L to 1.0, 5L to 8.0)
        val second = listOf(1L to 1000.0, 3L to 1020.0, 5L to 1040.0)
        assertEquals(first.relativeScale(), second.relativeScale())
        assertNull(first.exactAt(2L))
        assertEquals(.5, first.relativeScale().exactAt(3L)!!, .0001)
        assertEquals(.5, second.take(1).relativeScale().single().second, .0001)
        assertEquals(second.drop(1), second.inWindow(3L, 5L))
        assertTrue(second.inWindow(6L, 4L).isEmpty())
        val duplicate = second + (5L to 1041.0)
        assertEquals(duplicate.takeLast(2), duplicate.inWindow(5L, Long.MAX_VALUE))
    }

    @Test fun sensorAndAltitudeBreaksSplitOnlyAffectedPlot() {
        val samples = listOf(point(1), point(2), point(3), point(4), point(5), point(6),
            point(7).copy(relativeAltitudeM = null), point(8).copy(measurementGap = true, relativeAltitudeM = null))
        val values = samples.filterNot { it.steps == 3 }.map { it.tsUtcMs to it.tempRaw }.relativeScale()
        val breaks = listOf(6000L)
        fun paths(altitude: Boolean) = plotVertices(samples, values, breaks, altitude).filter { it.move }.map { it.time }
        assertEquals(listOf(1000L, 4000L, 6000L, 8000L), paths(false))
        assertEquals(listOf(1000L, 4000L, 6000L, 7000L, 8000L), paths(true))
    }
}
