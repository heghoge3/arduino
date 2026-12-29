package com.vabugeode.app.data

import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class LongPaceIndexTest {
    @Test fun daysOfRepeatedWalksKeepRealMovingTimeAndExcludeRests() {
        val intervals = buildList {
            repeat(72) { hour ->
                val from = hour * 3_600_000L
                repeat(120) { i -> add(ActivitySample(from + i * 15_000L, from + (i + 1) * 15_000L, 25.0)) }
                repeat(60) { i -> add(ActivitySample(from + 1_800_000 + i * 30_000L, from + 1_800_000 + (i + 1) * 30_000L, 0.0)) }
            }
        }
        val h = HikeReview(0L, 72 * 3_600_000L, intervals, emptyList(),
            AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = true)
        assertEquals(216, h.kilometerCount)
        assertEquals(72, h.paceStops.size)
        assertEquals(216_000.0, h.paceStops.last().meters, .001)
        assertEquals(0 to 600, h.fastestKilometer)
        assertEquals(600, h.paceBetweenDistances(2997.25, 210_722.5))
        assertEquals(600, h.paceBetweenDistances(0.0, 216_000.0))
        assertEquals(216, h.kilometerReview()?.counted)
        assertEquals(72, h.recordedHours.size)
        assertTrue(h.recordedHours.all { it.activity.movingMs == 1_800_000L && it.activity.stoppedMs == 1_800_000L })
    }

    @Test fun aGapSeparatesRestsEvenAtTheSameDistance() {
        val intervals = listOf(ActivitySample(0, 1000, 0.0), ActivitySample(1000, 2000, 0.0),
            ActivitySample(4000, 5000, 0.0), ActivitySample(5000, 6000, 0.0))
        val h = HikeReview(0L, 6000L, intervals, emptyList(),
            AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = true)
        assertEquals(listOf(PaceStopInterval(0, 2000, 0.0), PaceStopInterval(4000, 6000, 0.0)), h.paceStops)
        assertNull(h.fastestKilometer)
        assertNull(h.kilometerReview())
        assertNull(h.paceBetweenDistances(0.0, 1.0))
    }
}
