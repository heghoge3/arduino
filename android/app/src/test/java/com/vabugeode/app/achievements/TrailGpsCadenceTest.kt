package com.vabugeode.app.achievements

import com.vabugeode.app.data.trackKm
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class TrailGpsCadenceTest {
    private val start = Instant.parse("2026-03-14T09:00:00Z").toEpochMilli()
    private fun fix(second: Int, north: Int, hdop: Double = 1.0) = TrackPoint(
        start + second * 1000L, 60.0 + north / 111195.0, 30.0, null,
        8, hdop, 3.6, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80,
        second, 0.0, PositionSource.GPS, null,
    )

    private fun facts(track: List<TrackPoint>) =
        TrailAnalyzer.analyze(track, emptyList(), start, ZoneOffset.UTC, 1.0, track.last().tsUtcMs).values

    @Test fun smallAcceptedStepsBuildADistanceFromTheLastAnchor() {
        for (dt in listOf(1, 2, 5, 10, 60)) {
            for (hdop in listOf(1.0, 3.0, 5.0)) {
                val t = (0..1200 step dt).map { fix(it, it, hdop) }
                val result = facts(t)
                val km = trackKm(t, 1.0)
                assertEquals(km, result.getValue("km"), .000001)
                assertEquals(km, result.getValue("gpsRunKm"), .000001)
                assertEquals(km, result.getValue("dir0"), .000001)
                assertEquals(0.0, result["offlineKm"] ?: 0.0, .000001)
            }
        }
    }

    @Test fun neitherARecordedBreakNorACounterResetCanJoinTwoShortSegments() {
        val track = (0..4).map { fix(it, it * 2) }
        for (middle in listOf(
            track[2].copy(measurementGap = true),
            track[2].copy(breakBefore = true),
            track[2].copy(src = PositionSource.NONE),
            track[2].copy(steps = 0),
        )) {
            val variant = track.toMutableList().apply { set(2, middle) }
            assertEquals(0.0, facts(variant)["gpsRunKm"] ?: 0.0, .000001)
        }
    }

    @Test fun standingDriftAndSmallBackAndForthMotionDoNotAccumulate() {
        val drift = (0..600).map { fix(it, it).copy(steps = 0, speedKmh = 0.0) }
        val jitter = (0..600).map { fix(it, it % 5) }
        for (track in listOf(drift, jitter)) {
            assertEquals(0.0, facts(track).getValue("km"), 0.0)
        }
    }
}
