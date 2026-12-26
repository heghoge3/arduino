package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.Weather
import com.vabugeode.app.ui.screens.GlassLight
import com.vabugeode.app.ui.screens.GlassSurface
import com.vabugeode.app.ui.screens.glassScene
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertTrue
import com.vabugeode.app.ui.screens.iceLevel
import com.vabugeode.app.ui.screens.approachGlass
import java.time.Instant
import java.time.ZoneOffset

class GlassSceneTest {
    private val now = Instant.parse("2026-10-28T22:00:00Z").toEpochMilli()
    private val rain = Weather.Forecast(now, listOf(
        Weather.Day("2026-10-28", 0, 0.0, 4.0, 0, 4.0),
        Weather.Day("2026-10-29", 61, 0.0, 4.0, 80, 4.0),
    ), "Санкт-Петербург", ZoneOffset.ofHours(3), locationMs = now)

    @Test fun onlyFreshCurrentObservationsDriveWeather() {
        fun scene(time: Long, code: Int, temp: Double = 8.0) =
            glassScene(null, 0, temp, true, rain.copy(current = Weather.Current(now, code, 12.0, 65)), time)
        assertEquals(GlassSurface.CLEAR, glassScene(null, 0, 10.0, true, rain, now).surface)
        assertEquals(GlassSurface.RAIN, scene(now, 61).surface)
        assertEquals(GlassSurface.CLEAR, scene(now + 46 * 60_000L, 61).surface)
        assertEquals(GlassSurface.CLEAR, scene(now - 1, 61).surface)
        assertEquals(1f, scene(now, 75, -15.0).air.snow, 0f)
        assertEquals(GlassSurface.FROST, scene(now, 75, -15.0).surface)
        assertTrue(scene(now, 95).air.storm)
        assertTrue(scene(now, 45).air.fog > .8f)
        assertTrue(scene(now, 51).air.rain < scene(now, 82).air.rain)
        assertEquals(.65f, scene(now, 2).air.clouds, 0f)
        assertEquals(1f, scene(now, 0, 40.0).air.heat, 0f)
    }

    @Test fun aNewDownloadDoesNotMakeAnOldPhonePositionFresh() {
        val forecast = rain.copy(current = Weather.Current(now, 95, 4.0, 40))
        for (fix in listOf(null, now - 3_600_001, now + 60_000)) {
            val scene = glassScene(null, 0, 8.0, true, forecast.copy(locationMs = fix), now)
            assertEquals(GlassSurface.CLEAR, scene.surface)
            assertTrue(!scene.air.storm)
        }
    }

    @Test fun solarLightUsesDeviceClockWithoutInventingCoordinates() {
        val events = SunSchedule(listOf(
            SunSchedule.Event(now, SunSchedule.Kind.SUNRISE),
            SunSchedule.Event(now + 30_000_000L, SunSchedule.Kind.SUNSET),
            SunSchedule.Event(now + 32_000_000L, SunSchedule.Kind.DUSK),
        ))
        fun light(offset: Long) = glassScene(events, now + offset, 9.0, true, null, now).light
        assertEquals(GlassLight.DAWN, light(0))
        assertEquals(GlassLight.DAY, light(6_000_000))
        assertEquals(GlassLight.SUNSET, light(30_000_000))
        assertEquals(GlassLight.NIGHT, light(40_000_000))
        assertEquals(GlassLight.DAY, glassScene(null, now, 0.0, true, null, now).light)
    }

    @Test fun iceIncreasesFromFiveToMinusTwenty() {
        assertEquals(0f, iceLevel(5.2, false), 0f)
        assertTrue(iceLevel(5.2, true) > 0f)
        assertEquals(0f, iceLevel(5.6, true), 0f)
        assertTrue(iceLevel(5.0, false) > 0f)
        for (t in -19..5) assertTrue(iceLevel(t.toDouble(), false) < iceLevel(t - 1.0, false))
        assertEquals(1f, iceLevel(-20.0, false), .00001f)
        assertEquals(1f, iceLevel(-40.0, true), 0f)
    }

    @Test fun partialGrowthReversesGentlyAndCapsLongFrames() {
        val frost = approachGlass(.4f, 1f, 50, 48_000)
        assertTrue(frost > .4f && frost < .402f)
        assertTrue(approachGlass(frost, 0f, 50, 76_000) in .4f..frost)
        assertTrue(approachGlass(frost, 0f, 100_000, 76_000) > .39f)
        assertEquals(0f, approachGlass(.0001f, 0f, 50, 76_000), 0f)
    }
}
