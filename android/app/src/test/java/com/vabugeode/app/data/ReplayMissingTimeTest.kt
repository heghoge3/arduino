package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class ReplayMissingTimeTest {
    private val origin = TrackPoint(
        0L, 60.0, 30.0, null, 8, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, 0, 0.0, PositionSource.GPS, null,
    )

    @Test fun anUnmeasuredIntervalCannotBeReplayedAsAWalk() {
        for (dt in listOf(330_001L, 600_000L, 8 * 3_600_000L)) {
            for (steps in listOf(0, 200)) {
                val track = listOf(origin, origin.copy(tsUtcMs = dt, steps = steps, lat = 60.001))
                assertEquals(0L, reviewHike(track, 0, dt, .8).activity.knownMs)
                assertTrue(hikeReplay(track, emptyList()).lines.isEmpty())
            }
        }
    }

    @Test fun longGpsOutageCanStillBeShownWhenStepSamplesAreContinuous() {
        fun track(middle: Long) = listOf(
            origin,
            origin.copy(tsUtcMs = middle, steps = 150, src = PositionSource.NONE),
            origin.copy(tsUtcMs = 660_000, steps = 300, lat = 60.002),
        )
        assertTrue(hikeReplay(track(330_000), emptyList()).lines.single().estimated)
        assertTrue(hikeReplay(track(329_999), emptyList()).lines.isEmpty())
        assertTrue(hikeReplay(track(330_001), emptyList()).lines.isEmpty())
    }

    @Test fun replayResumesFromTheFirstRealFixAfterAGap() {
        val track = listOf(
            origin, origin.copy(tsUtcMs = 60_000, steps = 75, lat = 60.0005),
            origin.copy(tsUtcMs = 600_000, steps = 150, lat = 60.001),
            origin.copy(tsUtcMs = 660_000, steps = 225, lat = 60.0015),
        )
        val lines = hikeReplay(track, emptyList()).lines
        assertEquals(listOf(0L, 600_000L), lines.map { it.points.first().tsMs })
        assertTrue(lines.none { it.estimated })
    }
}
