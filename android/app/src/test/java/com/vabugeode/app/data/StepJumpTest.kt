package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class StepJumpTest {
    private fun point(second: Int, steps: Int) = TrackPoint(
        second * 1000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, steps, 0.0, PositionSource.NONE, null,
    )

    @Test fun brokenCountersCannotCreateMillionsOfIntervalsOrNegativeDistances() {
        for (track in listOf(
            listOf(point(0, 0), point(30, Int.MAX_VALUE)),
            listOf(point(0, Int.MIN_VALUE), point(30, 0)),
            listOf(point(0, -50), point(30, -10)),
            listOf(point(0, 100), point(30, 65_535)),
        )) {
            val review = reviewHike(track, 0L, 30_000L, .8)
            assertEquals(0, review.kilometerCount)
            assertEquals(0L, review.activity.knownMs)
            assertEquals(0L, measuredActivity(track, 0, 30_000, .8).knownMs)
            assertEquals(0.0, trackKm(track, .8), 0.0)
            assertNull(movingPace(track, .8))
            assertNull(cadencePerMinute(track, 0, 30_000, track.last().steps))
            val imprint = hikeImprint(track, 0, emptyList(), 0.0)
            assertEquals(0.0, imprint?.sectors?.sumOf { it.steps } ?: 0.0, 0.0)
        }
    }

    @Test fun outlierDoesNotInvalidateFollowingValidDeltas() {
        val track = listOf(point(0, 0), point(60, 100), point(120, 10000), point(180, 10100))
        val review = reviewHike(track, 0L, 180_000L, .8)
        assertEquals(160.0, review.activity.meters, .001)
        assertEquals(120_000L, review.activity.knownMs)
        assertEquals(.16, trackKm(track, .8), .00001)
        assertEquals(100, cadencePerMinute(track, 0, 180_000, 10100))
        assertTrue(review.kilometerReview()!!.partial!!.interrupted)
    }

    @Test fun invalidCounterDoesNotAuthorizeALongLineAcrossMissingGps() {
        val first = point(0, 0).copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0)
        val last = first.copy(tsUtcMs = 60_000, steps = 65_535, lat = 60.3)
        for (track in listOf(listOf(first, last), listOf(first, point(30, 30), last))) {
            assertTrue(routeSegments(track).isEmpty())
            assertTrue(hikeReplay(track, emptyList()).lines.isEmpty())
        }
    }

    @Test fun liveStatusJumpRejectedButConfirmationAndClockRoundingAreAllowed() {
        val track = listOf(point(0, 0), point(30, 60))
        assertNull(cadencePerMinute(track, 0, 30_000, Int.MAX_VALUE))
        assertEquals(124, cadencePerMinute(track, 0, 30_000, 62))
        assertEquals(8.0, movingPace(listOf(point(0, 0), point(1, 8)), 1.0)?.distanceMeters ?: 0.0, 0.0)
        assertEquals(1800.0, movingPace(listOf(point(0, 0), point(300, 1800)), 1.0)?.distanceMeters ?: 0.0, 0.0)
    }
}
