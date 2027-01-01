package com.vabugeode.app.ui.screens

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class ChartTrackTest {
    private fun point(seconds: Int) = TrackPoint(
        tsUtcMs = seconds * 1000L, lat = 60.0, lon = 30.0 + seconds * .00001, altGps = null, sats = 8, hdop = 1.0,
        speedKmh = 4.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = seconds,
        headingDeg = 0.0, src = PositionSource.GPS, markId = null, relativeAltitudeM = seconds.toDouble(),
    )

    @Test fun markersRequireAnUnambiguousExactRecordedPosition() {
        for (middle in listOf(
            point(3).copy(uncertain = true), point(3).copy(spoof = true), point(3).copy(src = PositionSource.START),
            point(3).copy(src = PositionSource.NONE), point(3).copy(src = PositionSource.PAUSE),
            point(3).copy(lon = 181.0), point(3).copy(lat = Double.NaN),
        )) {
            val route = chartRoute(listOf(point(1), point(2), middle, point(4), point(5)), 0, 5_000)
            assertEquals(listOf(1000L, 2000L, 4000L, 5000L), route.fixes.map { it.time })
            assertNull(route.at(2_001))
            assertNull(route.at(3_000))
            assertTrue(route.at(4_000)!!.beginsSection)
        }
        val repeated = chartRoute(listOf(point(1), point(2), point(2).copy(lon = 28.0), point(3)), 0, 3_000)
        assertNull(repeated.at(2_000))
        assertTrue(repeated.at(3_000)!!.beginsSection)
    }

    @Test fun intervalIsInclusiveAndKeepsSingleGpsPoints() {
        val route = chartRoute((1..10).map(::point), 3_000, 6_000)
        assertEquals(listOf(3000L, 4000L, 5000L, 6000L), route.fixes.map { it.time })
        assertTrue(route.fixes.first().beginsSection)
        assertFalse(route.fixes.last().beginsSection)
        assertNotNull(chartRoute(listOf(point(1)), 0, 3_000).at(1_000))
        assertTrue(chartRoute(listOf(point(1)), 2_000, 3_000).fixes.isEmpty())
    }

    @Test fun shortIntervalDoesNotResetWhenHikeGrows() {
        assertEquals(listOf(0), chartIntervals(60_000, 0))
        assertEquals(listOf(0, 1, 5), chartIntervals(900_000, 5))
        assertEquals(listOf(0, 5, 15), chartIntervals(901_000, 5))
        assertEquals(listOf(0, 15, 60, 180), chartIntervals(15_000_000L, 0))
    }

    @Test fun recordedRouteBreaksRemainVisible() {
        for (after in listOf(point(4).copy(breakBefore = true), point(4).copy(measurementGap = true), point(3600))) {
            val route = chartRoute(listOf(point(1), point(2), after, point(after.steps + 1)), 0, Long.MAX_VALUE)
            assertTrue(route.fixes[2].beginsSection)
        }
    }

    @Test fun gpsAnchorsRemainGpsAroundEstimatedSteps() {
        val route = chartRoute(listOf(point(1), point(2), point(3).copy(src = PositionSource.PDR),
            point(4).copy(src = PositionSource.PDR), point(5), point(6)), 0, 6_000)
        assertEquals(listOf(false, false, true, true, false, false), route.fixes.map { it.bySteps })
        assertEquals(1, route.fixes.count { it.beginsSection })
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
