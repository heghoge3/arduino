package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class KilometerBoundaryTest {
    private fun point(steps: Int, delay: Long = 0) = TrackPoint(
        steps * 1000L + delay, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, steps, 0.0, PositionSource.NONE, null,
    )

    @Test fun exactKilometerKeepsItsPaceAndFinalGpsPointAtAnySampleRate() {
        for (batch in listOf(1, 2, 5, 10, 25, 50)) {
            val track = (0..1250 step batch).map { point(it) }
            val hike = reviewHike(track, 0, 1_250_000, .8)
            val fixes = listOf(0L, 1_250_000L).map { ReplayPoint(it, 55.0, 37.0) }
            val route = HikeReplay(listOf(ReplayLine(fixes, PositionSource.GPS)), emptyList())
            val result = checkNotNull(hike.kilometerReview(route))
            assertEquals(1, hike.kilometerCount)
            assertEquals(hike.activity, measuredActivity(track, 0, 1_250_000, .8))
            val km = trackKm(track, .8)
            assertEquals(1.0, km, 0.0)
            assertEquals(3, hikeImprint(track, 0, emptyList(), km)?.rings)
            assertEquals(1, result.counted)
            assertEquals(1_250_000L, result.splits.single().gpsTimeMs)
            assertEquals(0 to 1250, hike.fastestKilometer)
            assertEquals(1000.0, hike.kilometer(0).toMeters, 0.0)
            assertNull(result.partial)
        }
    }

    @Test fun gapAtDecimalStrideBoundaryOnlyBreaksComparison() {
        for (batch in listOf(1, 2)) {
            val track = (0..1250 step batch).map { point(it) } +
                point(1250, 60_000).copy(breakBefore = true, measurementGap = true) +
                (1250 + batch..2500 step batch).map { point(it, 60_000) }
            val hike = reviewHike(track, 0, 2_560_000, .8)
            val result = checkNotNull(hike.kilometerReview())
            assertEquals(listOf(1250, 1250), result.splits.map { it.seconds })
            assertTrue(result.splits.last().breakBefore)
            assertNull(result.splits.last().previousDelta)
            assertEquals(0 to 1250, hike.fastestKilometer)
            assertNull(result.partial)
        }
    }

    @Test fun genuineShortfallAndSurplusArePreserved() {
        fun review(meters: Double) = HikeReview(
            0, 600_000, listOf(ActivitySample(0, 600_000, meters)), emptyList(),
            AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = true,
        )
        assertEquals(0, review(999.999).kilometerReview()?.counted)
        assertEquals(2, review(1000.001).kilometerCount)
        assertEquals(1, review(.001).kilometerCount)
    }
}
