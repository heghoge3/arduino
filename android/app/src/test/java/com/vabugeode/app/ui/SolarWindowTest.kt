package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class SolarWindowTest {
    private val now = Instant.parse("2026-06-21T12:00:00Z").toEpochMilli()
    private val status = DeviceStatus(
        now, PowerMode.CAMP, true,
        GpsState(GpsFix.OFF, 0, 0, Double.NaN, 0.0, 0.0, null, emptyList(), false, 0),
        EnvState(10.0, 10.0, 50.0, 1000.0, 80.0, 0.0),
        PowerState(3.9, 5.0, 70, false, 10.0, 5.0),
        0, 0.0, 0.0, PositionSource.NONE, 65.74, 33.07, timeSynced = true,
    )

    @Test fun noFakeSunsetDueToRounding() {
        val window = solarWindow(null, status)!!
        val dayEnd = Instant.parse("2026-06-22T00:00:00Z").toEpochMilli()
        val set = window.calculate().next(SunSchedule.Kind.SUNSET, now)
        assertTrue(set == null || set.timeMs > dayEnd)
        val rounded = SunSchedule.compute(now, dayEnd, 65.7, 33.1)
        assertTrue(rounded.next(SunSchedule.Kind.SUNSET, now)!!.timeMs < dayEnd)
    }

    @Test fun cachedPositionWithoutLiveGpsIsStillUseful() {
        assertNotNull(solarWindow(null, status))
        assertNotNull(solarWindow(null, status.copy(timeSynced = null, positionSource = PositionSource.START)))
        assertNull(solarWindow(null, status.copy(timeSynced = false)))
        assertNull(solarWindow(null, status.copy(lat = null)))
        assertNull(solarWindow(null, status.copy(lat = Double.NaN)))
        assertNull(solarWindow(null, status.copy(lon = 180.001)))
        assertNull(solarWindow(null, status.copy(gps = status.gps.copy(spoof = true))))
        assertNull(solarWindow(null, status.copy(gps = status.gps.copy(uncertain = true))))
    }

    @Test fun noCalendarSinceEpochOrFuture() {
        val idle = solarWindow(null, status)!!
        assertEquals(idle, solarWindow(0L, status))
        assertEquals(idle, solarWindow(now + 3_600_000L, status))
        assertFalse(idle.covers(solarWindow(now - 3_600_000L, status)!!))
        assertFalse(idle.covers(solarWindow(null, status.copy(timeUtcMs = now + 3_600_000L))!!))
    }

    @Test fun jitterDoesNotThrashAtRoundingBoundary() {
        val first = solarWindow(null, status.copy(lat = 65.749999, lon = 179.999))!!
        assertTrue(first.covers(first.copy(lat = 65.750001, lon = -179.999)))
        assertFalse(first.covers(first.copy(lat = 65.764)))
        assertFalse(first.covers(first.copy(lon = -179.9)))
    }
}
