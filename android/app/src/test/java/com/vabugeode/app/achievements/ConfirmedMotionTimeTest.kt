package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.round
import org.junit.Assert.*
import org.junit.Test

class ConfirmedMotionTimeTest {
    private val start = Instant.parse("2026-04-04T23:50:00Z").toEpochMilli()

    private fun point(t: Int, meters: Double, speed: Double = 3.6) =
        TrackPoint(
            start + t * 1000L, round((60.0 + meters / 111194.92664) * 1e7) / 1e7, 30.0, null,
            8, 1.0, speed, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0,
            4.0, 0.0, 80, 0, 0.0, PositionSource.GPS, null,
        )

    private fun seconds(track: List<TrackPoint>, key: String = "movingHours"): Double {
        val facts = TrailAnalyzer.analyze(track, emptyList(), start, ZoneOffset.UTC, .75, track.last().tsUtcMs)
        return (facts.values[key] ?: 0.0) * 3600
    }

    @Test fun creditOnlyTheSecondsOfConfirmedLegsWithNoStepCounter() {
        for (interval in listOf(1, 2, 5, 10, 20, 60)) {
            val track = (0..1200 step interval).map { point(it, it.toDouble()) }
            assertEquals(1200.0, seconds(track), 6.0)
            assertEquals(600.0, seconds(track, "nightHours"), 6.0)
            assertEquals(1200.0, seconds(track.mapIndexed { i, p -> p.copy(steps = i * interval) }), .01)
        }
    }

    @Test fun doNotBorrowAPositionAcrossAnUntrustedSample() {
        val track = (0..8).map { point(it, it.toDouble()) }
        val middle = track[4]
        for (cut in listOf(
            middle.copy(src = PositionSource.PAUSE), middle.copy(measurementGap = true),
            middle.copy(breakBefore = true), middle.copy(uncertain = true), middle.copy(spoof = true),
            middle.copy(hdop = 99.9), middle.copy(lat = 62.0),
        )) {
            assertEquals(0.0, seconds(track.toMutableList().apply { set(4, cut) }), .001)
        }
        assertEquals(0.0, seconds((0..600).map { point(it, it * .1, speed = 0.0) }), .001)
        assertEquals(0.0, seconds((0..600).map { point(it, (it % 4).toDouble()) }), .001)
    }
}
