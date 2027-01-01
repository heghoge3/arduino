package com.vabugeode.app.data

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import org.junit.Assert.*
import org.junit.Test

class DaylightPlanTest {
    private val t = 1_800_000_000_000L
    private val minute = 60_000L
    private val events = listOf(Event(t - 360 * minute, Kind.SUNRISE), Event(t + 240 * minute, Kind.SUNSET),
        Event(t + 280 * minute, Kind.DUSK), Event(t + 900 * minute, Kind.SUNRISE),
        Event(t + 1680 * minute, Kind.SUNSET))
    private fun plan(now: Long = t, sec: Int = 900, pause: Int = 30, reserve: Int = 60) =
        daylightPlan(now, SunSchedule(events), sec, pause, reserve)

    @Test fun outAndBackKeepsBreakAndReserve() {
        val p = checkNotNull(plan())
        assertEquals(240, p.remainingMinutes)
        assertEquals(150, p.walkingMinutes)
        assertEquals(100, p.oneWayTenthsKm)
        assertEquals(50, p.outAndBackTenthsKm)
        assertEquals(t + 75 * minute, p.turnAtMs)
    }

    @Test fun turnDistanceUsesWholeMinutesAtFastPace() {
        val p = checkNotNull(plan(now = t + 139 * minute, sec = 300))
        assertEquals(11, p.walkingMinutes)
        assertEquals(10, p.outAndBackTenthsKm)
    }

    @Test fun neverCountTwilightOrBorrowTomorrow() {
        assertNull(plan(now = t + 240 * minute))
        assertNull(plan(now = t + 241 * minute))
        assertNull(plan(now = t + 600 * minute))
        assertNull(plan(now = t - 361 * minute))
        assertNotNull(plan(now = t + 900 * minute))
        assertNull(daylightPlan(t, SunSchedule(emptyList()), 900, 0, 0))
        assertNull(daylightPlan(t, SunSchedule(listOf(events.first(), events.last())), 900, 0, 0))
    }

    @Test fun noFalseTurnWhenTimeRunsOut() {
        val p = checkNotNull(plan(now = t + 200 * minute))
        assertEquals(0, p.walkingMinutes)
        assertNull(p.turnAtMs)
        assertEquals(0, p.oneWayTenthsKm)
        assertEquals(0, p.outAndBackTenthsKm)
    }

    @Test fun elapsedSecondsAndDistanceRoundConservatively() {
        val p = checkNotNull(plan(now = t + 1, sec = 1000))
        assertEquals(149, p.walkingMinutes)
        assertEquals(89, p.oneWayTenthsKm)
        assertEquals(44, p.outAndBackTenthsKm)
        assertEquals(t + 1 + 74 * minute, p.turnAtMs)
    }

    @Test fun rejectInvalidParametersAndUnrepresentativePaces() {
        assertNull(plan(sec = 0))
        assertNull(plan(pause = -1))
        assertNull(plan(reserve = Int.MAX_VALUE))
        assertNull(HikePace(299.0, 800).usableDaylightPace())
        assertNull(HikePace(500.0, 210).usableDaylightPace())
        assertNull(HikePace(Double.NaN, 900).usableDaylightPace())
        assertEquals(800, HikePace(301.0, 800).usableDaylightPace())
    }
}
