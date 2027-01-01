package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.util.concurrent.ConcurrentSkipListMap
import org.junit.Assert.*
import org.junit.Test

class PublishedStopTest {
    private fun p(sec: Int, steps: Int = 50) = TrackPoint(
        sec * 1_000L, 60.0, 30.0, null, 8, 1.0, 0.0, false, 0, null, null,
        15.0, 15.0, 60.0, 1000.0, 0.0, 3.8, 55.0, 71, steps, 0.0, PositionSource.GPS, null,
    )

    @Test fun publicationOwnsItsPointsAndCorrectionsReplaceOnlyTheNewSnapshot() {
        val map = ConcurrentSkipListMap<Int, TrackPoint>()
        for (i in 0..10) map[i] = p(i * 60)
        val original = PublishedTrack(map.values)
        assertEquals(600_000L, stoppedDurationMs(original, 50, 600_000))
        map[6] = p(360, 49).copy(markId = 12)
        val amended = PublishedTrack(map.values)
        assertEquals(180_000L, stoppedDurationMs(amended, 50, 600_000))
        map[6] = p(360).copy(markId = 13)
        map[11] = p(660)
        val longer = PublishedTrack(map.values)
        assertEquals(660_000L, stoppedDurationMs(longer, 50, 660_000))
        map[11] = p(660, 51)
        val walking = PublishedTrack(map.values)
        map.clear()
        assertEquals(0L, stoppedDurationMs(walking, 51, 660_000))
        assertEquals(660_000L, stoppedDurationMs(longer, 50, 660_000))
        assertEquals(180_000L, stoppedDurationMs(amended, 50, 600_000))
        assertEquals(600_000L, stoppedDurationMs(original, 50, 600_000))
        assertEquals(p(600), original.lastGpsPoint())
        assertNull(original[6].markId)
        assertEquals(12, amended[6].markId)
    }

    @Test fun aPastReadingDoesNotReuseOrReplaceTheNewestStop() {
        val points = (0..100).map { p(it * 5, if (it < 50) 50 else 55) }
        val published = PublishedTrack(points)
        repeat(5) {
            assertEquals(250_000L, stoppedDurationMs(published, 55, 500_000))
            assertEquals(200_000L, stoppedDurationMs(published, 50, 200_000))
            assertEquals(245_000L, stoppedDurationMs(published, 50, 245_000))
            assertNull(stoppedDurationMs(published, 55, 245_000))
            assertEquals(0L, stoppedDurationMs(published, 55, 250_000))
            assertEquals(580_000L, stoppedDurationMs(published, 55, 830_000))
            assertNull(stoppedDurationMs(published, 55, 830_001))
            assertNull(stoppedDurationMs(published, 55, -1))
        }
    }

    @Test fun emptyPausesLargeGapsDuplicateTimesAndLateMovementRemainBoundaries() {
        fun compare(list: List<TrackPoint>) {
            val frozen = PublishedTrack(list)
            for (now in listOf(610_000L, 100_000L, 600_000L, 720_000L)) {
                assertEquals(stoppedDurationMs(list, 50, now), stoppedDurationMs(frozen, 50, now))
            }
        }
        compare(emptyList())
        val track = (0..600).map { p(it) }
        for (boundary in listOf(
            p(450).copy(measurementGap = true),
            p(450).copy(src = PositionSource.PAUSE),
            p(450).copy(breakBefore = true), p(451), p(449),
        )) compare(track.take(450) + boundary + track.drop(451))
        compare(listOf(p(0), p(600)))
        compare(track.mapIndexed { i, point ->
            if (i < 560) point else point.copy(speedKmh = 3.6, lat = point.lat + i * .00001)
        })
    }

    @Test fun aMutableUnpublishedListAlwaysUsesItsCurrentContents() {
        val list = MutableList(20) { p(it * 15) }
        val frozen = PublishedTrack(list)
        assertEquals(285_000L, stoppedDurationMs(list, 50, 285_000))
        list[18] = p(270, 49)
        assertEquals(0L, stoppedDurationMs(list, 50, 285_000))
        assertEquals(285_000L, stoppedDurationMs(frozen, 50, 285_000))
    }
}
