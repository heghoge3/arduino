package com.vabugeode.app.astro

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

class SunTransitionTest {
    @Test fun bothPolarTransitionDates() {
        // Independent estimates using USNO mean anomaly and sidereal hour angle.
        fun check(day: String, lat: Double, lon: Double, level: Double, rise: Boolean, expected: String) {
            val result = SunCalc.eventUtc(LocalDate.parse(day), lat, lon, level, rise)
            assertNotNull(day, result)
            assertTrue(day, abs(result!! - Instant.parse(expected).toEpochMilli()) < 120_000L)
        }
        check("2026-07-22", 68.97, 33.07, -0.833, false, "2026-07-22T21:34:47Z")
        check("2026-05-21", 68.97, 33.07, -0.833, true, "2026-05-20T22:03:58Z")
        check("2026-05-12", -77.841, 166.68, -6.0, true, "2026-05-12T00:24:06Z")
        check("2026-05-12", -77.841, 166.68, -6.0, false, "2026-05-12T01:13:36Z")
        check("2099-12-31", 10.0, 180.0, -0.833, false, "2099-12-31T05:49:17Z")
    }

    @Test fun poleHasOnlyOneSeasonalRise() {
        val march = LocalDate.parse("2026-03-18")
        val rises = (-5L..5L).mapNotNull { SunCalc.times(march.plusDays(it), 90.0, 0.0).sunriseUtcMs }
        assertEquals(1, rises.size)
        assertTrue(abs(rises.single() - Instant.parse("2026-03-18T12:04:23Z").toEpochMilli()) < 900_000L)
    }

    @Test fun noMidnightFromInvalidPositions() {
        val date = LocalDate.parse("2026-12-21")
        assertNull(SunCalc.times(date, Double.NaN, 22.0).sunsetUtcMs)
        assertNull(SunCalc.times(date, 90.01, 0.0).sunriseUtcMs)
        assertNull(SunCalc.times(date, 0.0, -180.01).civilDuskUtcMs)
        assertNull(SunCalc.eventUtc(date, 0.0, 0.0, Double.NaN, true))
        assertNull(SunCalc.times(LocalDate.MAX, 0.0, 0.0).sunsetUtcMs)
    }

    @Test fun altitudeUsesTheInstantAcrossDayBoundaries() {
        val instant = Instant.parse("2026-12-21T12:00:00Z")
        val altitude = SunCalc.altitudeAt(instant.atZone(ZoneOffset.UTC), 40.715, -74.005)
        assertEquals(-3.57, altitude, 0.05)
        for (zone in listOf("America/New_York", "Pacific/Kiritimati", "Asia/Kathmandu")) {
            assertEquals(altitude, SunCalc.altitudeAt(instant.atZone(ZoneId.of(zone)), 40.715, -74.005), 1e-8)
        }
    }
}
