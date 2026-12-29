package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class TrailThresholdTest {
    private val start = Instant.parse("2026-03-14T09:00:00Z").toEpochMilli()

    private fun walk(day: Int, duration: Int, steps: Int, interval: Int): TrailFacts {
        val from = start + day * 86_400_000L
        val times = (0 until duration step interval).toList() + duration
        val track = times.map { second -> TrackPoint(
            from + second * 1000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
            20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, steps * second / duration, 0.0,
            PositionSource.NONE, null,
        ) }
        return TrailAnalyzer.analyze(track, emptyList(), from, ZoneOffset.UTC, 1.25, track.last().tsUtcMs)
    }

    @Test fun exactThresholdCountsAtEverySampleRate() {
        for (interval in listOf(1, 2, 5, 10, 15, 30, 60, 120, 180)) {
            val a = walk(0, 300, 800, interval)
            val b = walk(1, 300, 800, interval)
            val total = TrailAnalyzer.aggregate(listOf(a, b))
            assertEquals(2.0, total.getValue("hikes"), 0.0)
            assertEquals(2.0, total.getValue("activeDays"), 0.0)
            assertEquals(2.0, total.getValue("expWeekendKm"), .000001)
        }
    }

    @Test fun oneMissingStepOrSecondStillMissesItsThreshold() {
        val short = TrailAnalyzer.aggregate(listOf(walk(0, 300, 799, 5)))
        assertEquals(0.0, short.getValue("hikes"), 0.0)
        assertEquals(0.0, short.getValue("activeDays"), 0.0)
        val quick = TrailAnalyzer.aggregate(listOf(walk(0, 299, 800, 5)))
        assertEquals(0.0, quick.getValue("hikes"), 0.0)
        assertEquals(1.0, quick.getValue("activeDays"), 0.0)
    }
}
