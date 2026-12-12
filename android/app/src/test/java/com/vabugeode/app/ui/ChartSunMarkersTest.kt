package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.ui.components.chartSunMarkers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartSunMarkersTest {
    private val hour = 3_600_000L
    private val sunrise = Event(7 * hour, Kind.SUNRISE)
    private val sunset = Event(19 * hour, Kind.SUNSET)
    private val sun = SunSchedule(
        listOf(Event(6 * hour, Kind.DAWN), sunrise, sunset, Event(20 * hour, Kind.DUSK)),
    )

    @Test
    fun multiDayOverviewKeepsNightsAndRestoresSunEventsOnZoom() {
        assertTrue(chartSunMarkers(sun, 0, 11 * 24 * hour).isEmpty())
        assertEquals(listOf(20 * hour to 24 * hour), sun.nights(0, 24 * hour))
        assertEquals(listOf(sunrise, sunset), chartSunMarkers(sun, 0, 48 * hour))
        assertEquals(listOf(sunset), chartSunMarkers(sun, 18 * hour, sunset.timeMs))
    }

    @Test
    fun noSolarMarkersWithoutLocationOrEventsInWindow() {
        assertTrue(chartSunMarkers(null, 0, 24 * hour).isEmpty())
        assertTrue(chartSunMarkers(sun, 8 * hour, 18 * hour).isEmpty())
    }
}
