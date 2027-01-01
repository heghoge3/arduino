package com.vabugeode.app.ui.screens

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.data.PaceTrace
import org.junit.Assert.*
import org.junit.Test

class HomeDashboardTest {
    private val hour = 3_600_000L
    private val events = SunSchedule(listOf(
        Event(6 * hour, Kind.SUNRISE), Event(18 * hour, Kind.SUNSET),
        Event(19 * hour, Kind.DUSK), Event(29 * hour, Kind.DAWN), Event(30 * hour, Kind.SUNRISE),
        Event(43 * hour, Kind.SUNSET),
    ))

    @Test fun arcChangesExactlyAtSunriseAndSunset() {
        val midday = requireNotNull(homeSkyInterval(events, 12 * hour))
        assertTrue(midday.day)
        assertEquals(.5f, midday.progress, .0001f)
        val night = requireNotNull(homeSkyInterval(events, 18 * hour))
        assertFalse(night.day)
        assertEquals(0f, night.progress, .0001f)
        assertEquals(30 * hour, night.end)
        assertEquals(.5f, requireNotNull(homeSkyInterval(events, 24 * hour)).progress, .0001f)
        assertFalse(requireNotNull(homeSkyInterval(events, 30 * hour - 1)).day)
        assertEquals(HomeSkyInterval(30 * hour, 43 * hour, 30 * hour, true), homeSkyInterval(events, 30 * hour))
    }

    @Test fun missingOrPolarEventsNeverGiveAnInventedDaylightEstimate() {
        assertNull(homeSkyInterval(null, 10 * hour))
        assertNull(homeSkyInterval(events, 5 * hour))
        assertNull(homeSkyInterval(events, 43 * hour))
        assertNull(homeSkyInterval(SunSchedule(listOf(
            Event(6 * hour, Kind.SUNRISE), Event(30 * hour, Kind.SUNRISE),
        )), 10 * hour))
        assertNull(homeSkyInterval(SunSchedule(listOf(
            Event(6 * hour, Kind.SUNRISE), Event(60 * hour, Kind.SUNSET),
        )), 10 * hour))
    }

    @Test fun paceChangeUsesThirtyMinutesAndStrictMinuteThresholdOnTheSameWalk() {
        val window = 1_800_000L
        fun change(delta: Int, restart: Boolean = false): String? {
            val samples = listOf(0L to 600.0, window - 120_000L to 300.0, window to 600.0 + delta)
            val starts = if (restart) listOf(0L, window - 120_000L) else listOf(0L)
            return PaceTrace(samples, starts).changeAt(window)
        }
        assertEquals("10:45", Metric.PACE.reading(645.0))
        assertEquals("—", Metric.PACE.reading(null))
        assertEquals("Медленнее на 1:00", change(60))
        assertEquals("Быстрее на 1:00", change(-60))
        assertEquals("Темп ровный", change(59))
        assertEquals("Темп ровный", change(-59))
        assertNull(change(70, restart = true))
        assertNull(PaceTrace(listOf(0L to 600.0), listOf(0L)).changeAt(0L))
    }

    @Test fun paceFollowsTemperatureAndIsRemembered() {
        assertEquals(listOf(Metric.TEMP, Metric.PACE, Metric.ALTITUDE, Metric.PRESSURE, Metric.HUMIDITY), homeDialSensors)
        assertEquals(homeDialSensors + Metric.TEMP, generateSequence(Metric.TEMP, ::nextDial).take(6).toList())
        for (sensor in homeDialSensors) assertEquals(sensor, savedDial(sensor.name))
        for (name in listOf(null, "old", "BATTERY")) assertEquals(Metric.TEMP, savedDial(name))
    }
}
