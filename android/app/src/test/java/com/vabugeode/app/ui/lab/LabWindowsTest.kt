package com.vabugeode.app.ui.lab

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class LabWindowsTest {
    private fun sample(s: Int, v: Double, steps: Int = s) = TrackPoint(
        tsUtcMs = s * 1000L, lat = 60.0, lon = 30.0, altGps = null, sats = 8, hdop = 1.0,
        speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = v, tempCorr = v, humidity = 50.0, pressureHpa = 1000.0, altBaro = 0.0,
        battV = 4.0, battMa = 0.0, battPercent = 80, steps = steps,
        headingDeg = 0.0, src = PositionSource.GPS, markId = null, relativeAltitudeM = v)
    private fun trace(vararg pts: TrackPoint) = LabTrace(pts.toList()) { it.tempRaw }

    @Test fun changingRateDoesNotBiasAverage() {
        val x = trace(sample(0,0.0), sample(10,10.0), sample(100,10.0))
        assertEquals(Mean(9.5, 100000L), x.mean(Window(0,2)))
        assertEquals(1, x.nearest(53_000))
        assertEquals(2, x.nearest(56_000))
        assertNull(x.mean(Window(1,1)))
    }

    @Test fun tenMinuteEventsNeverBridgeMissingIntervals() {
        val pts = listOf(sample(0,0.0), sample(300,8.0), sample(600,12.0), sample(900,1.0))
        assertEquals(listOf(Window(0,2),Window(1,3)), LabTrace(pts) { it.tempRaw }.events())
        for (middle in listOf(pts[2].copy(measurementGap = true), pts[2].copy(tempRaw = Double.NaN),
                pts[2].copy(src = PositionSource.PAUSE, breakBefore = true))) {
            val x = trace(pts[0],pts[1],middle,pts[3])
            assertTrue(x.events().isEmpty())
            assertFalse(x.continuous(Window(0,3)))
        }
    }

    @Test fun gpsOnlyBreakLeavesTemperatureAvailable() {
        val x = trace(sample(0,5.0),sample(300,6.0).copy(breakBefore=true),sample(600,9.0))
        assertEquals(Window(0,2), x.events().single())
    }

    @Test fun longGapAndDuplicateAreExcluded() {
        val x = trace(sample(0,9.0),sample(1,11.0),sample(1,0.0),sample(620,20.0), sample(621,20.0))
        assertTrue(x.events().isEmpty())
        assertEquals(Mean(15.0,2000), x.mean(Window(0,4)))
    }

    @Test fun altimeterSourceMustStayTheSame() {
        val pts = listOf(sample(0,1.0),sample(300,2.0),sample(600,3.0).copy(relativeAltitudeM=null))
        assertTrue(LabTrace(pts,altitude=true) { it.tempRaw }.events().isEmpty())
    }

    @Test fun onlyConfirmedStopsOfTwoMinutesCount() {
        val r = trace(sample(1,5.0),sample(61,5.0),sample(121,3.0,61), sample(181,1.0,61),
            sample(241,1.0,61).copy(measurementGap=true),sample(301,2.0,61)).rest()
        assertEquals(listOf(Window(1,3)), r.stops)
        assertEquals(Mean(3.0,120000), r.stopped)
        assertEquals(Mean(5.0,60000), r.moving)
    }

    @Test fun thresholdCrossingsIgnoreGapsAndCountEqualityOnce() {
        val x = trace(sample(0,0.0), sample(60,12.0), sample(120,0.0),
            sample(500,3.0).copy(measurementGap = true), sample(530,3.0))
        assertEquals(Exposure(30_000,120_000), x.exposure(3.0))
        assertEquals(Exposure(0,150_000), x.exposure(0.0))
        assertEquals(Exposure(150_000,0), x.exposure(13.0))
    }
}
