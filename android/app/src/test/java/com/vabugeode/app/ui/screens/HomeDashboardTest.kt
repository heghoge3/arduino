package com.vabugeode.app.ui.screens

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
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

    @Test fun pinOrderPreservesSelectionAndIgnoresRenamedOrDuplicateTiles() {
        val tiles = listOf("Высота", "Набор", "Давление", "Влажность", "Шаги", "Скорость")
        val initial = listOf("Высота", "Набор", "Скорость")
        assertEquals(initial, homePinOrder(null, tiles))
        assertEquals(initial, homePinOrder("удалено", tiles))
        assertEquals(listOf("Шаги", "Высота"), homePinOrder("Шаги|Шаги|удалено|Высота", tiles))
        assertEquals(listOf("Шаги"), homePinOrder(null, listOf("Шаги")))
    }

    @Test fun cadenceHistoryIsSparseAcrossMissingRecordsPausesAndStart() {
        val template = TrackPoint(
            tsUtcMs = 0L, lat = Double.NaN, lon = Double.NaN, altGps = null, sats = 0, hdop = 1.0,
            speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
            tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
            altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = 0,
            headingDeg = 0.0, src = PositionSource.NONE, markId = null,
        )
        fun point(seconds: Int, steps: Int) = template.copy(tsUtcMs = 1000L * seconds, steps = steps)
        val track = listOf(
            point(0, 0), point(30, 60), point(60, 120), point(90, 130).copy(src = PositionSource.PAUSE),
            point(120, 130), point(150, 130), point(240, 260), point(270, 320),
        )
        val history = homeCadenceTrace(track, 30_000L, 300_000L, 110)
        assertEquals(20, history.size)
        assertEquals(listOf(null, 120, null, null, 0, null, null, null, 120, 110), history.takeLast(10))
        assertTrue(homeCadenceTrace(track, 0L, 999_000L, null).all { it == null })
    }

    @Test fun cadenceReferenceCyclesLocally() {
        assertEquals(listOf(100, 120, 140, 80, 100), generateSequence(100, ::nextCadenceTarget).take(5).toList())
    }

    @Test fun onlyEnvironmentalSensorsAreOnTheGlass() {
        assertEquals(listOf(Metric.TEMP, Metric.ALTITUDE, Metric.PRESSURE, Metric.HUMIDITY), homeDialSensors)
        assertEquals(homeDialSensors + Metric.TEMP, generateSequence(Metric.TEMP, ::nextDial).take(5).toList())
        for (sensor in homeDialSensors) assertEquals(sensor, savedDial(sensor.name))
        for (name in listOf(null, "old", "BATTERY")) assertEquals(Metric.TEMP, savedDial(name))
    }
}
