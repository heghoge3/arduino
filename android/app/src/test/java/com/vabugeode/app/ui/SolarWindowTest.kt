package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.*
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Proto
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

    private val start = now - 60_000
    private val hike = HikeStateMsg(HikeStateMsg.ACTIVE, 255, 1, start / 1000, 0, 0)
    private val paused = status.copy(recording = false, lat = null, lon = null)

    @Test fun pausedSunUsesTheClockAndReplacesThePositionOnResume() {
        val sky = HikeSun()
        val before = sky.window("a", start, hike, status, emptyList())!!
        assertEquals(before, sky.window("a", start, hike, paused, emptyList()))
        val later = now + 30 * 3_600_000L
        val dayLater = sky.window("a", start, hike, paused.copy(timeUtcMs = later), emptyList())!!
        assertEquals(before.nowHour + 30, dayLater.nowHour)
        assertEquals(before.lat, dayLater.lat, 0.0)
        val moved = status.copy(timeUtcMs = later + 1000, lat = 43.1, lon = 132.0)
        assertEquals(solarWindow(start, moved), sky.window("a", start, hike, moved, emptyList()))
        val nextPause = paused.copy(timeUtcMs = later + 2000)
        assertEquals(132.0, sky.window("a", start, hike, nextPause, emptyList())!!.lon, 0.0)
        assertNull(sky.window("a", start, hike, nextPause.copy(recording = true), emptyList()))
    }

    @Test fun pauseDoesNotShareCoordinatesAcrossDevicesHikesOrUntrustedStatuses() {
        val sky = HikeSun()
        fun seed() = sky.window("a", start, hike, status, emptyList())
        seed()
        assertNull(sky.window("b", start, hike, paused, emptyList()))
        seed()
        val next = start + 1_000L
        assertNull(sky.window("a", next, hike.copy(hike = next / 1000), paused, emptyList()))
        seed()
        assertNull(sky.window("a", start, hike.copy(phase = HikeStateMsg.ENDED), paused, emptyList()))
        for (invalid in listOf(
            paused.copy(timeSynced = false), paused.copy(lat = Double.NaN),
            paused.copy(gps = paused.gps.copy(spoof = true)), paused.copy(alerts = Proto.AL_SPOOF),
            paused.copy(gps = paused.gps.copy(uncertain = true)), paused.copy(timeUtcMs = now - 1000),
        )) {
            seed()
            assertNull(sky.window("a", start, hike, invalid, emptyList()))
        }
    }

    @Test fun reopeningAPausedHikeUsesOnlyTrustedPointsFromItsOwnTimeRange() {
        val point = TrackPoint(
            now - 30_000, 55.8, 37.6, null, 8, 1.0, 4.0, false, 0, null, null,
            1.0, 1.0, 50.0, 990.0, 100.0, 3.9, 0.0, 75, 120, 0.0, PositionSource.GPS, null,
        )
        fun reopen(vararg samples: TrackPoint) = HikeSun().window("a", start, hike, paused, samples.toList())
        assertNull(reopen())
        assertNull(reopen(point.copy(tsUtcMs = start - 1)))
        assertNull(reopen(point.copy(tsUtcMs = now + 1)))
        assertNull(reopen(point.copy(uncertain = true), point.copy(spoof = true)))
        assertNull(reopen(point.copy(src = PositionSource.PAUSE)))
        assertEquals(55.8, reopen(point, point.copy(src = PositionSource.PAUSE))!!.lat, 0.0)
        assertEquals(37.6, reopen(point.copy(src = PositionSource.START))!!.lon, 0.0)
    }
}
