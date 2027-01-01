package com.vabugeode.app.ui.screens

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.protocol.HikeStateMsg
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class LiveSunCountdownTest {
    private val last = Instant.parse("2041-12-31T16:00:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private val set = Event(last + 2 * hour, Kind.SUNSET)
    private val rise = Event(last + 16 * hour, Kind.SUNRISE)
    private val schedule = SunSchedule(listOf(set, Event(last + 3 * hour, Kind.DUSK),
        Event(last + 15 * hour, Kind.DAWN), rise))

    @Test fun activePauseCrossesSunsetMidnightAndYear() {
        for (recording in listOf(false, true)) {
            fun at(now: Long) = nextLiveSun(schedule, last, now, true, HikeStateMsg.ACTIVE, recording)
            assertEquals(set, at(last))
            assertEquals(set, at(set.timeMs - 1))
            assertEquals(rise, at(set.timeMs))
            assertEquals(rise, at(last + 8 * hour))
            assertNull(at(rise.timeMs))
            assertNull(at(last - 1))
        }
    }

    @Test fun noLiveCountdownForSavedOrFinishedSamples() {
        for (phase in listOf(HikeStateMsg.ENDED, HikeStateMsg.ERROR, HikeStateMsg.IDLE, HikeStateMsg.RECOVERY)) {
            assertNull(nextLiveSun(schedule, last, last, true, phase, true))
        }
        assertNull(nextLiveSun(schedule, last, last, false, HikeStateMsg.ACTIVE, true))
        assertNull(nextLiveSun(schedule, last, last, true, null, false))
        assertEquals(set, nextLiveSun(schedule, last, last, true, null, true))
        assertNull(nextLiveSun(SunSchedule(emptyList()), last, last, true, HikeStateMsg.ACTIVE, true))
    }
}
