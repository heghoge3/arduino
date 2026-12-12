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
    ), "Санкт-Петербург", ZoneOffset.ofHours(3))

    @Test fun precipitationUsesLocalForecastDayAndRequiresFreshData() {
        fun surface(time: Long, temp: Double = 3.0, live: Boolean = true) =
            glassScene(null, 0, temp, live, rain, time).surface
        assertEquals(GlassSurface.RAIN, surface(now))
        assertEquals(GlassSurface.CLEAR, surface(now + 7 * 3_600_000))
        assertEquals(GlassSurface.CLEAR, surface(now + 24 * 3_600_000))
        assertEquals(GlassSurface.FROST, surface(now, -5.0))
        assertEquals(GlassSurface.CLEAR, surface(now, -5.0, live = false))
        assertEquals(GlassSurface.CLEAR, glassScene(null, 0, 0.0, true, rain.copy(zone = ZoneOffset.UTC), now).surface)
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

    @Test fun smallFluctuationsNearFreezingKeepAnExistingFrostLayer() {
        assertEquals(0f, iceLevel(.2, false), 0f)
        assertTrue(iceLevel(.2, true) > 0f)
        assertEquals(0f, iceLevel(.6, true), 0f)
        assertTrue(iceLevel(-6.0, false) > iceLevel(-.1, false))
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
