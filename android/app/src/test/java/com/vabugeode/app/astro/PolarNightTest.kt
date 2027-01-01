package com.vabugeode.app.astro

import com.vabugeode.app.astro.SunSchedule.Kind
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PolarNightTest {
    private val winter = Instant.parse("2026-12-21T00:00:00Z").toEpochMilli()
    private val summer = Instant.parse("2026-06-21T00:00:00Z").toEpochMilli()
    private val day = 86_400_000L

    @Test fun noTwilightDoesNotAlwaysMeanDay() {
        val polar = SunSchedule.compute(winter, winter + day, 78.223, 15.646)
        assertTrue(polar.events.isEmpty())
        assertTrue(polar.isNight(winter + day / 2))
        assertEquals(listOf(winter to winter + day), polar.nights(winter, winter + day))
        assertTrue(polar.nights(winter, winter).isEmpty())
        assertTrue(polar.nights(winter + day, winter).isEmpty())
        assertTrue(SunSchedule.compute(summer, summer + day, -78.223, 15.646).isNight(summer))
        val light = SunSchedule.compute(summer, summer + day, 78.223, 15.646)
        assertFalse(light.isNight(summer))
        assertTrue(light.nights(summer, summer + day).isEmpty())
        val white = SunSchedule.compute(summer, summer + day, 64.146, -21.942)
        assertNotNull(white.next(Kind.SUNSET, summer))
        assertTrue(white.nights(summer, summer + day).isEmpty())
    }

    @Test fun polarNightWithMiddayTwilight() {
        val s = SunSchedule.compute(winter, winter + day, 68.97, 33.07)
        assertNull(s.next(Kind.SUNRISE, winter))
        val dawn = s.next(Kind.DAWN, winter)!!.timeMs
        val dusk = s.next(Kind.DUSK, dawn)!!.timeMs
        assertTrue(s.isNight(dawn - 1))
        assertFalse(s.isNight(dawn))
        assertFalse(s.isNight(dusk - 1))
        assertTrue(s.isNight(dusk))
        assertEquals(listOf(winter to dawn, dusk to winter + day), s.nights(winter, winter + day))
    }

    @Test fun startsInDarknessBeforeFirstVisibleDawn() {
        val end = winter + 70 * day
        val s = SunSchedule.compute(winter, end, 78.223, 15.646)
        val dawn = s.next(Kind.DAWN, winter)!!.timeMs
        assertTrue(dawn > winter + day)
        assertTrue(s.isNight(winter))
        assertEquals(winter to dawn, s.nights(winter, end).first())
    }

    @Test fun utcInstantRespectsShortAndLongLocalDays() {
        for ((date, hours) in listOf("2040-03-11" to 23, "2040-11-04" to 25)) {
            val start = LocalDate.parse(date).atStartOfDay(ZoneId.of("America/New_York"))
            val t0 = start.toInstant().toEpochMilli()
            val t1 = start.plusDays(1).toInstant().toEpochMilli()
            assertEquals(hours * 3_600_000L, t1 - t0)
            val s = SunSchedule.compute(t0, t1, 40.715, -74.005)
            assertEquals(Kind.entries.toList(), s.events.filter { it.timeMs in t0 until t1 }.map { it.kind })
            assertEquals(2, s.nights(t0, t1).size)
        }
    }

    @Test fun invalidDataCreatesNoEventsOrNight() {
        for (s in listOf(
            SunSchedule.compute(winter + day, winter, 0.0, 0.0),
            SunSchedule.compute(Long.MIN_VALUE, Long.MAX_VALUE, 0.0, 0.0),
            SunSchedule.compute(winter, winter + day, Double.NaN, 0.0),
            SunSchedule.compute(winter, winter + day, 0.0, 181.0),
        )) {
            assertTrue(s.events.isEmpty())
            assertFalse(s.isNight(winter))
        }
    }
}
