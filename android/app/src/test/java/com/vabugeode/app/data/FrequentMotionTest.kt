package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.round
import org.junit.Assert.*
import org.junit.Test

class FrequentMotionTest {
    private fun point(t: Int, meters: Double, steps: Int = 0, speed: Double = 3.6, hdop: Double = 1.0) =
        TrackPoint(
            t * 1000L, round((60.0 + meters / 111194.92664) * 1e7) / 1e7, 30.0, null,
            8, hdop, speed, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0,
            4.0, 0.0, 80, steps, 0.0, PositionSource.GPS, null,
        )

    @Test fun oneSecondGpsKeepsHomeReviewAndPaceTogetherEvenWithoutAStepCounter() {
        for (rate in listOf(0, 2)) {
            val track = (0..1200).map { point(it, it.toDouble(), rate * it) }
            val summary = measuredActivity(track, 0, 1_200_000, .75)
            val review = reviewHike(track, 0, 1_200_000, .75)
            assertEquals(summary, review.activity)
            assertEquals(trackKm(track) * 1000, summary.meters, 5.1)
            assertEquals(1_200_000.0, summary.movingMs.toDouble(), 6000.0)
            assertEquals(0L, summary.stoppedMs)
            assertEquals(3.6, summary.speedKmh, .01)
            assertEquals(1000, movingPace(track, .75)?.secondsPerKm)
        }
    }

    @Test fun trimToTheLastThreeKilometresWithoutCountingTheStepsTwice() {
        val track = (0..3900).map { point(it, it.toDouble(), it * 2) }
        val pace = checkNotNull(movingPace(track, .75))
        assertEquals(3000.0, pace.distanceMeters, .001)
        assertEquals(1000, pace.secondsPerKm)
        val middle = measuredActivity(track, 132_500L, 3_509_000L, .75)
        assertEquals(3376.5, middle.meters, .1)
    }

    @Test fun neverJoinShortSamplesAcrossALossPauseOrStoppedFix() {
        val track = (0..8).map { point(it, it.toDouble()) }
        val middle = track[4]
        for (cut in listOf(
            middle.copy(src = PositionSource.PAUSE), middle.copy(measurementGap = true),
            middle.copy(breakBefore = true), middle.copy(uncertain = true), middle.copy(spoof = true),
            middle.copy(hdop = 99.9), middle.copy(speedKmh = 0.0),
        )) {
            val broken = track.toMutableList().apply { set(4, cut) }
            assertNull(movingPace(broken, .75))
            assertEquals(0L, measuredActivity(broken, 0L, 8_000L, .75).movingMs)
        }
        assertNull(movingPace((0..600).map { point(it, it * .03) }, .75))
        assertNull(movingPace((0..600).map { point(it, it * .1, speed = 0.0) }, .75))
    }

    @Test fun strideEstimateEndsAtAGapAndDoesNotTouchTheSetting() {
        val gps = (0..6).map { point(it, it.toDouble(), it * 2) }
        val track = gps + point(7, 7.0, 14).copy(breakBefore = true) +
            point(8, 8.0, 16).copy(src = PositionSource.NONE)
        val summary = measuredActivity(track, 0, 8_000, .9)
        assertEquals(6.0 + 4 * .9, summary.meters, .02)
        assertEquals(4 * .9, measuredActivity(track.takeLast(3), 0, 8_000, .9).meters, .01)
    }

    @Test fun stationaryGapIsNotDistributedAcrossTheNextDeparture() {
        val track = (0..620).map {
            val meters = when {
                it < 10 -> it
                it <= 610 -> 10
                else -> it - 600
            }
            point(it, meters.toDouble(), speed = if (it in 10..610) 0.0 else 3.6)
        }
        val summary = measuredActivity(track, 0, 620_000, .75)
        assertEquals(600_000L, summary.stoppedMs)
        assertTrue(summary.movingMs in 10_000L..20_000L)
    }

    @Test fun frequentFixesDoNotStartAnIdleClockDuringAWalk() {
        val track = (0..900).map { point(it, it.toDouble()) }
        assertEquals(0L, stoppedDurationMs(track, 0, 900_000L))
        val resting = track + (901..1800).map { point(it, 900.0, speed = 0.0) }
        assertEquals(900_000L, stoppedDurationMs(resting, 0, 1_800_000L))
        assertEquals(0L, stoppedDurationMs(resting, 0, 500_000L))
    }
}
