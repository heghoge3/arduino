package com.vabugeode.app.astro

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class LocalSolarNoonTest {
    @Test fun sameSunsetOnOppositeSidesOfTheCalendarBoundary() {
        for ((time, point, ids) in listOf(
            Triple("2026-12-24T04:29:30Z", 1.872 to -157.427, "Pacific/Kiritimati" to "Pacific/Honolulu"),
            Triple("2027-01-01T05:58:08Z", -13.829 to -171.761, "Pacific/Apia" to "Pacific/Pago_Pago"),
        )) {
            val t = Instant.parse(time)
            fun times(id: String): SunCalc.SunTimes {
                val zone = ZoneId.of(id)
                val date = t.atZone(zone).toLocalDate()
                return SunCalc.timesAtLocalNoon(date, point.first, point.second, zone)
            }
            val local = times(ids.first)
            assertEquals(local, times(ids.second))
            assertTrue(kotlin.math.abs(local.sunsetUtcMs!! - t.toEpochMilli()) < 60_000)
        }
    }

    @Test fun calendarAdjustmentWorksInBothDirectionsAndPreservesOrdinaryZones() {
        for (day in listOf("2026-03-29", "2026-10-25", "2040-02-29", "2099-12-31")) {
            val date = LocalDate.parse(day)
            assertEquals(SunCalc.times(date.plusDays(1), 10.0, 180.0),
                SunCalc.timesAtLocalNoon(date, 10.0, 180.0, ZoneOffset.ofHours(-12)))
            assertEquals(SunCalc.times(date.minusDays(1), 10.0, -180.0),
                SunCalc.timesAtLocalNoon(date, 10.0, -180.0, ZoneOffset.ofHours(14)))
            for ((lat, lon, id) in listOf(
                Triple(51.477, 0.0, "Europe/London"),
                Triple(59.9386, 30.3141, "Europe/Moscow"),
                Triple(0.0, 120.0, "Asia/Makassar"),
                Triple(69.649, 18.955, "Europe/Oslo"),
            )) {
                assertEquals(SunCalc.times(date, lat, lon),
                    SunCalc.timesAtLocalNoon(date, lat, lon, ZoneId.of(id)))
            }
        }
        assertNull(SunCalc.timesAtLocalNoon(LocalDate.of(2026, 12, 29), 1.0, Double.NaN, ZoneOffset.UTC).sunsetUtcMs)
    }
}
