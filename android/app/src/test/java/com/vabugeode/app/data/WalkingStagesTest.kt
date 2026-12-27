package com.vabugeode.app.data

import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WalkingStagesTest {
    private fun sample(from: Int, to: Int, metres: Int = 0) =
        ActivitySample(from * 60000L, to * 60000L, metres.toDouble())
    private fun review(vararg items: ActivitySample, detailed: Boolean = true) =
        HikeReview(0L, 180 * 60000L, items.toList(), emptyList(),
            AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = detailed)

    @Test fun mergesConsecutiveStillSamplesAndNeverCountsTheEdgesAsRests() {
        val route = review(sample(0, 20), sample(20, 40, 1300), sample(40, 42), sample(42, 45),
            sample(45, 55, 700), sample(55, 70), sample(70, 110, 2300), sample(110, 180))
        val five = route.walkingStages(5)!!
        assertEquals(3, five.stages.size)
        assertEquals(2, five.rests)
        assertEquals(5 * 60000L, five.stages.first().restAfterMs)
        assertEquals(20 * 60000L, five.stages.first().startMs)
        assertEquals(110 * 60000L, five.stages.last().endMs)
        assertNull(five.stages.last().restAfterMs)
        val fifteen = route.walkingStages(15)!!
        assertEquals(2, fifteen.stages.size)
        assertEquals(30 * 60000L, fifteen.stages.first().movingMs)
        assertEquals(5 * 60000L, fifteen.stages.first().shortStopsMs)
        assertEquals(2300.0, fifteen.longest!!.metres, 0.0)
        val thirty = route.walkingStages(30)!!
        assertEquals(4300.0, thirty.stages.single().metres, 0.0)
        assertEquals(20 * 60000L, thirty.stages.single().shortStopsMs)
    }

    @Test fun unknownIntervalsNeverBecomeRestsEvenBetweenTwoStops() {
        val report = review(sample(0, 10, 800), sample(10, 25), sample(26, 50),
            sample(50, 60, 850), sample(65, 75, 800)).walkingStages(5)!!
        assertEquals(3, report.stages.size)
        assertEquals(2, report.gaps)
        assertEquals(0, report.rests)
        assertEquals(0L, report.stages.sumOf { it.shortStopsMs })
        assertTrue(report.stages.first().gapAfter)
    }

    @Test fun ignoresSummaryNoMotionAndInvalidIntervals() {
        assertNull(review(sample(0, 20, 1300), detailed = false).walkingStages(15))
        assertNull(review(sample(0, 10)).walkingStages(5))
        assertNull(review(sample(0, 20, 1300), sample(19, 25, 200)).walkingStages(5))
        assertNull(review(sample(0, 20, 1300)).walkingStages(0))
    }
}
