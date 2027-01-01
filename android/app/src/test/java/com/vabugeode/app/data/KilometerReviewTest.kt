package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class KilometerReviewTest {
    private fun sample(start: Int, end: Int, meters: Int) =
        ActivitySample(start * 1000L, end * 1000L, meters.toDouble())

    private fun review(vararg samples: ActivitySample, track: Boolean = true) = HikeReview(
        0, samples.lastOrNull()?.endMs ?: 0L, samples.toList(), emptyList(),
        AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = track,
    )

    @Test fun excludesStopsAndIncompleteFinishAndInterpolatesSamplesCrossingBoundaries() {
        val hike = review(sample(0, 360, 600), sample(360, 960, 0), sample(960, 1560, 1200),
            sample(1560, 1700, 200), sample(1700, 1760, 300))
        val result = checkNotNull(hike.kilometerReview())
        assertEquals(listOf(560, 540), result.splits.map { it.seconds })
        assertEquals(listOf(null, -20), result.splits.map { it.previousDelta })
        assertEquals(300.0, result.remainingMeters, 0.0)
        assertEquals(hike.fastestKilometer?.first?.plus(1), result.fastest?.number)
        assertEquals(550, result.median)
        assertEquals(20, result.spread)
    }

    @Test fun fastPartialFinishUsesItsOwnMidpointAndNeverWins() {
        val hike = review(sample(0, 600, 1000), sample(600, 630, 100), sample(630, 660, 100))
        val gps = ReplayLine(listOf(0L, 600L, 630L, 660L).map { ReplayPoint(it * 1000, 55.0, 37.0) },
            PositionSource.GPS)
        val result = checkNotNull(hike.kilometerReview(HikeReplay(listOf(gps), emptyList())))
        assertEquals(1, result.fastest?.number)
        assertEquals(300, result.partial?.seconds)
        assertEquals(630000L, result.partial?.gpsTimeMs)
        assertNull(result.partial?.previousDelta)
        val gap = review(sample(0, 600, 1000), sample(600, 630, 100), sample(650, 660, 100))
        val partial = gap.kilometerReview(HikeReplay(listOf(gps), emptyList()))!!.partial!!
        assertTrue(partial.interrupted)
        assertNull(partial.seconds)
        assertNull(partial.gpsTimeMs)
    }

    @Test fun interruptedFastSplitCannotWinAndCannotBeTheReferenceForTheNextOne() {
        val result = checkNotNull(review(sample(0, 600, 1000), sample(600, 750, 500),
            sample(1000, 1150, 500), sample(1150, 1800, 1000), sample(1800, 2520, 1000)).kilometerReview())
        assertEquals(3, result.counted)
        assertEquals(1, result.fastest?.number)
        assertEquals(650, result.median)
        assertEquals(120, result.spread)
        assertTrue(result.splits[1].interrupted)
        assertNull(result.splits[1].seconds)
        assertEquals(listOf(null, null, null, 70), result.splits.map { it.previousDelta })
    }

    @Test fun gapAtBoundaryAllowsBothSplitsButBreaksComparisonAndStopsDoNot() {
        val result = checkNotNull(review(sample(0, 600, 1000), sample(1200, 1799, 1000),
            sample(1799, 2000, 0), sample(2000, 2599, 1000)).kilometerReview())
        assertEquals(3, result.counted)
        assertTrue(result.splits[1].breakBefore)
        assertEquals(listOf(null, null, 0), result.splits.map { it.previousDelta })
        assertEquals(2, result.fastest?.number)
        assertEquals(599, result.median)
    }

    @Test fun noManufacturedPaceForMissingDataShortWalksOrHourlySummaries() {
        assertNull(review().kilometerReview())
        val short = checkNotNull(review(sample(0, 600, 999)).kilometerReview())
        assertTrue(short.splits.isEmpty())
        assertNull(short.fastest)
        assertNull(short.median)
        assertEquals(601, short.partial?.seconds)
        assertNull(review(sample(0, 3600, 4000), track = false).kilometerReview())
        val result = checkNotNull(review(sample(0, 300, 500), sample(500, 800, 500)).kilometerReview())
        assertEquals(0, result.counted)
        assertNull(result.fastest)
        assertNull(result.median)
        assertNull(result.spread)
    }

    @Test fun singleFullSplitAndStoppedTailDoNotCreateASpread() {
        val result = checkNotNull(review(sample(0, 600, 1000), sample(600, 700, 0)).kilometerReview())
        assertEquals(1, result.counted)
        assertEquals(600, result.fastest?.seconds)
        assertNull(result.median)
        assertNull(result.spread)
        assertEquals(0.0, result.remainingMeters, 0.0)
    }

    @Test fun roundsMedianToSecondsAndKeepsEarliestTiedBest() {
        val result = checkNotNull(review(sample(0, 1200, 2000), sample(1200, 2402, 2000)).kilometerReview())
        assertEquals(601, result.median)
        assertEquals(1, result.fastest?.number)
        assertEquals(1, result.spread)
    }

    @Test fun mapJumpRequiresAnExactRecordedGpsTimeWithinAnUnbrokenKilometer() {
        val hike = review(sample(0, 100, 100), sample(100, 480, 380), sample(480, 750, 270),
            sample(750, 1000, 250), sample(1000, 1500, 500), sample(1800, 2300, 500),
            sample(2300, 3000, 1000), sample(3000, 3200, 200))
        fun line(source: PositionSource) = ReplayLine(listOf(0, 100, 480, 750, 1000, 1500, 2300, 3000, 3200).map {
            ReplayPoint(it * 1000L, 48.0 + it / 100000.0, 56.0)
        }, source)
        fun anchors(line: ReplayLine) = checkNotNull(hike.kilometerReview(HikeReplay(listOf(line), emptyList())))
            .splits.map { it.gpsTimeMs }
        val gps = line(PositionSource.GPS)
        assertEquals(listOf(480_000L, null, 3_000_000L), anchors(gps))
        assertTrue(anchors(line(PositionSource.PDR)).all { it == null })
        assertTrue(anchors(line(PositionSource.NONE)).all { it == null })
        assertTrue(anchors(gps.copy(points = gps.points.map { it.copy(lat = Double.NaN) })).all { it == null })
        assertTrue(anchors(gps.copy(points = gps.points.map { it.copy(tsMs = it.tsMs + 1) })).all { it == null })
        assertTrue(anchors(gps.copy(points = gps.points.map { it.copy(lat = 0.0, lon = 0.0) })).all { it == null })
        assertTrue(anchors(gps.copy(points = gps.points.takeLast(2))).all { it == null })
    }
}
