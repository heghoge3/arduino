package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class StopLocationTest {
    private val lastFix = TrackPoint(
        0L, 60.0, 30.0, null, 8, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, 10, 0.0, PositionSource.GPS, null,
    )

    private fun noFix(seconds: Int, steps: Int = 10) = lastFix.copy(
        tsUtcMs = 1000L * seconds, steps = steps, lat = Double.NaN, lon = Double.NaN, src = PositionSource.NONE,
    )

    private fun restAfter(vararg points: TrackPoint): HikeStop {
        val steps = points.last().steps
        val track = listOf(lastFix) + points + listOf(noFix(360, steps), noFix(660, steps), noFix(720, steps))
        val review = reviewHike(track, 0, 720_000, .75)
        return review.stops.single()
    }

    @Test fun previousGpsCannotLocateARestAfterWalkingWithoutSignal() {
        val rest = restAfter(noFix(60, 100))
        assertEquals(60_000L, rest.startMs)
        assertEquals(720_000L, rest.endMs)
        assertNull(rest.position)
    }

    @Test fun missingMeasurementsPauseAndCounterResetBreakTheLinkToTheOldFix() {
        assertNull(restAfter(noFix(60).copy(measurementGap = true)).position)
        assertNull(restAfter(noFix(30).copy(src = PositionSource.PAUSE), noFix(60)).position)
        assertNull(restAfter(noFix(60, 1)).position)
        assertNull(restAfter(noFix(60).copy(breakBefore = true)).position)
    }

    @Test fun theKnownStartOfARestSurvivesLossOfSignal() {
        assertEquals(lastFix, restAfter(noFix(60)).position)
        val recovered = lastFix.copy(tsUtcMs = 60_000, steps = 40, lat = 60.0002, breakBefore = true)
        assertEquals(recovered, restAfter(recovered).position)
        assertNull(restAfter(recovered.copy(spoof = true)).position)
        assertNull(restAfter(recovered.copy(uncertain = true)).position)
    }
}
