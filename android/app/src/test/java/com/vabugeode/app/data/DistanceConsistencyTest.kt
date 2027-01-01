package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class DistanceConsistencyTest {
    private fun point(seconds: Int, steps: Int) = TrackPoint(
        tsUtcMs = seconds * 1000L, lat = Double.NaN, lon = Double.NaN, altGps = null, sats = 0, hdop = 1.0,
        speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = steps,
        headingDeg = 0.0, src = PositionSource.NONE, markId = null,
    )

    private fun compare(seconds:Int,steps:Int) {
        val track=listOf(point(0,0),point(seconds,steps))
        val measured=measuredActivity(track,0,seconds*1000L,0.75)
        assertEquals("seconds=$seconds",measured.meters,1000*trackKm(track,0.75),0.001)
    }
    @Test fun threeMinutesControl()=compare(180,240)
    @Test fun fiveMinuteCriticalMode()=compare(300,400)
    @Test fun longGapControl()=compare(360,480)
    @Test fun gapFlagShouldInvalidateSteps(){
        val track=listOf(point(0,0),point(120,160).copy(measurementGap=true,breakBefore=true))
        assertEquals(measuredActivity(track,0,120000,0.75).meters,trackKm(track,0.75)*1000,0.001)
    }

    @Test fun sparseFixesUseStepsButDoNotDrawAGpsLine() {
        val a = point(0, 100).copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0)
        for (dt in listOf(121, 180, 300, 330, 331)) {
            val b = a.copy(tsUtcMs = dt * 1000L, steps = 500, lat = 61.0)
            val track = listOf(a, b)
            val expected = if (dt <= 330) 300.0 else 0.0
            assertEquals(expected, summarize("a", 0, null, track, emptyList()).km * 1000, .001)
            assertEquals(expected, reviewHike(track, 0, b.tsUtcMs, .75).activity.meters, .001)
            assertEquals(expected, movingPace(track, .75)?.distanceMeters ?: 0.0, .001)
            assertEquals(0, routeSegments(track).size)
        }
    }

    @Test fun gpsRecoveryPreservesStepsButAPauseOrResetDoesNot() {
        val a = point(0, 100).copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0)
        val b = a.copy(tsUtcMs = 60_000, steps = 200, breakBefore = true, lat = 61.0)
        fun check(end: TrackPoint, expected: Double) {
            val track = listOf(a, end)
            assertEquals(expected, measuredActivity(track, 0, 60_000, .8).meters, .001)
            assertEquals(expected, trackKm(track, .8) * 1000, .001)
            assertEquals(0, routeSegments(track).size)
        }
        check(b, 80.0)
        check(b.copy(measurementGap = true), 0.0)
        check(b.copy(measurementGap = true, breakBefore = false), 0.0)
        check(b.copy(steps = 5, breakBefore = false), 0.0)
    }

    @Test fun dailyTotalsDoNotIncludeStepsAcrossAnExplicitPause() {
        val start = 1_790_000_000_000L
        val samples = listOf(
            point(0, 0), point(60, 80), point(120, 180).copy(measurementGap = true, breakBefore = true),
            point(180, 260),
        ).map { it.copy(tsUtcMs = start + it.tsUtcMs) }
        val totals = com.vabugeode.app.achievements.TrailAnalyzer.analyze(
            samples, emptyList(), start, java.time.ZoneOffset.UTC, .75, start + 180_000)
        assertEquals(160.0, totals.days.values.sumOf { it.steps }, .001)
        assertEquals(.120, totals.days.values.sumOf { it.km }, .001)
        assertEquals(.120, trackKm(samples), .001)
    }

    @Test fun allThreeDurationsExplainTheWholeInterval() {
        val a = HikeActivity(60_000, 30_000, 75.0)
        assertEquals(Triple(50, 25, 25), a.shares(30_000))
        for ((gap, label) in listOf(0L to "0 мин", 1000L to "1 с", 59_000L to "59 с", 60_000L to "1 мин")) {
            assertEquals(label, com.vabugeode.app.ui.Fmt.activityDuration(gap))
            val (move, stop, unknown) = a.shares(gap)
            assertEquals(100, move + stop + unknown)
            assertEquals(gap > 0, unknown > 0)
        }
    }
}
