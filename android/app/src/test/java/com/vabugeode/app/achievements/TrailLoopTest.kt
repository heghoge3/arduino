package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class TrailLoopTest {
    private val start = Instant.parse("2026-03-14T09:00:00Z").toEpochMilli()

    private fun fix(minute: Int, north: Int?, steps: Int = minute * 100) = TrackPoint(
        start + minute * 60_000L, north?.let { 60.0 + it / 111195.0 } ?: Double.NaN, 30.0, null,
        8, 1.0, 4.0, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80,
        steps, 0.0, if (north == null) PositionSource.NONE else PositionSource.GPS, null,
    )

    private fun loop(track: List<TrackPoint>): Boolean =
        TrailAnalyzer.analyze(track, emptyList(), start, ZoneOffset.UTC, 1.0, track.last().tsUtcMs).values["loop"] == 1.0

    @Test fun reachingTheThresholdOnTheFinalReturnFixIsEnough() {
        val track = listOf(0, 250, 500, 750, 1050, 750, 500, 250, 25).mapIndexed { i, n -> fix(i, n) }
        assertFalse(loop(track.dropLast(1)))
        assertTrue(loop(track))
        assertFalse(loop(track.dropLast(1) + track.last().copy(spoof = true)))
    }

    @Test fun firstFixAfterLongUnlocatedWalkIsNotAConfirmedReturn() {
        val blind = (0..21).map { fix(it, null) }
        assertFalse(loop(blind + fix(22, 0)))
        assertFalse(loop(blind + fix(22, 0) + fix(23, 20)))
        assertTrue(loop(blind + fix(22, 0) + fix(23, 220) + fix(24, 40)))
    }

    @Test fun aShortLoopOrAOneWayWalkDoesNotQualify() {
        assertFalse(loop(listOf(0, 200, 300, 450, 300, 200, 0).mapIndexed { i, n -> fix(i, n) }))
        assertFalse(loop((0..22).map { fix(it, it * 100) }))
    }
}
