package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class RestEvidenceTest {
    private fun point(second: Int, steps: Int = 0) = TrackPoint(
        second * 1000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, steps, 0.0, PositionSource.NONE, null,
    )

    private val quiet = (0..720 step 60).map { point(it) }

    private fun assertUnknown(track: List<TrackPoint>) {
        val end = track.last().tsUtcMs
        val review = reviewHike(track, 0, end, .75)
        assertTrue(review.stops.isEmpty())
        assertEquals(0L, review.activity.stoppedMs)
        assertEquals(0L, measuredActivity(track, 0, end, .75).stoppedMs)
        val sectors = checkNotNull(hikeImprint(track, 0, emptyList(), 0.0)).sectors
        assertEquals(0L, sectors.sumOf { it.restingMs })
        assertTrue(sectors.sumOf { it.observedMs } >= 720_000L)
    }

    @Test fun stepsOnAnotherRecordingLegCannotProveAnEarlierRest() {
        assertUnknown(quiet + point(780, 80).copy(measurementGap = true))
        assertUnknown(quiet + point(1080, 80))
        assertUnknown(quiet + point(780, 80).copy(src = PositionSource.PAUSE))
        assertUnknown(listOf(point(0, 80)) + quiet.map { it.copy(tsUtcMs = it.tsUtcMs + 60_000) })
    }

    @Test fun samplesBeyondTheChosenEndDoNotChangeTheInterval() {
        val track = quiet + point(780, 80)
        assertEquals(0L, reviewHike(track, 0, 720_000, .75).activity.knownMs)
        assertEquals(0L, measuredActivity(track, 0, 720_000, .75).knownMs)
        assertEquals(720_000L, reviewHike(track, 0, 780_000, .75).activity.stoppedMs)
    }

    @Test fun functioningCounterAndStationaryGpsRemainEvidenceOfARest() {
        val gps = quiet.map { it.copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0) }
        for (track in listOf(quiet + point(780, 80), quiet.map { it.copy(steps = 100) }, gps)) {
            val end = track.last().tsUtcMs
            val review = reviewHike(track, 0, end, .75)
            assertEquals(720_000L, review.stops.single().endMs)
            assertEquals(720_000L, review.activity.stoppedMs)
            assertEquals(720_000L, measuredActivity(track, 0, end, .75).stoppedMs)
            assertEquals(720_000L, hikeImprint(track, 0, emptyList(), 0.0)!!.sectors.sumOf { it.restingMs })
        }
    }
}
