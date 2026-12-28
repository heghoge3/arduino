package com.vabugeode.app.data

import java.time.ZoneOffset
import com.vabugeode.app.model.PositionSource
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
        val report = route.walkingStages()!!
        assertEquals(listOf(1300.0, 700.0, 2300.0), report.stages.map { it.metres })
        assertEquals(listOf(5 * 60000L, 15 * 60000L, null), report.stages.map { it.restAfterMs })
        assertEquals(2, report.rests)
        assertEquals(20 * 60000L, report.stages.first().startMs)
        assertEquals(110 * 60000L, report.stages.last().endMs)
    }

    @Test fun includesShortRecordedRestsButDoesNotSplitContinuousMovement() {
        val route = review(sample(0, 10, 500), sample(10, 11), sample(11, 26, 900), sample(26, 30, 200))
        val report = route.walkingStages()!!
        assertEquals(listOf(500.0, 1100.0), report.stages.map { it.metres })
        assertEquals(60_000L, report.stages.first().restAfterMs)
    }

    @Test fun unknownIntervalsNeverBecomeRestsEvenBetweenTwoStops() {
        val report = review(sample(0, 10, 800), sample(10, 25), sample(26, 50),
            sample(50, 60, 850), sample(65, 75, 800)).walkingStages()!!
        assertEquals(3, report.stages.size)
        assertEquals(2, report.gaps)
        assertEquals(0, report.rests)
        assertTrue(report.stages.first().gapAfter)
    }

    @Test fun onlyDirectGpsAtStartOfARealRestOffersMap() {
        val report = review(sample(0, 10, 800), sample(10, 25), sample(25, 35, 700),
            sample(40, 50, 800)).walkingStages()!!
        val start = 10 * 60_000L
        fun locations(src: PositionSource, vararg points: ReplayPoint) =
            report.restLocations(HikeReplay(listOf(ReplayLine(points.toList(), src)), emptyList()))
        val gps = PositionSource.GPS
        val origin = ReplayPoint(0, 50.0, 20.0)
        val here = ReplayPoint(start, 50.01, 20.0)
        assertEquals(setOf(start), locations(gps, origin, here, here.copy(tsMs = 35 * 60_000L)))
        assertTrue(locations(gps, here, here.copy(tsMs = start + 1)).isEmpty())
        assertTrue(locations(gps, origin, here.copy(tsMs = start - 1)).isEmpty())
        assertTrue(locations(gps, origin, here.copy(lat = 0.0, lon = 0.0)).isEmpty())
        assertTrue(locations(PositionSource.PDR, origin, here).isEmpty())
        assertTrue(locations(PositionSource.NONE, origin, here).isEmpty())
    }

    @Test fun ignoresSummaryNoMotionAndInvalidIntervals() {
        assertNull(review(sample(0, 20, 1300), detailed = false).walkingStages())
        assertNull(review(sample(0, 10)).walkingStages())
        assertNull(review(sample(0, 20, 1300), sample(19, 25, 200)).walkingStages())
    }
}
