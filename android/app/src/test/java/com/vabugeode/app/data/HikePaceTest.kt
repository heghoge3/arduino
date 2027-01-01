package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HikePaceTest {
    @Test
    fun averagesTheLatestThreeKilometersAndSkipsTheStop() {
        val track = listOf(point(0, 0), point(300, 1500), point(600, 1500), point(900, 2500), point(1200, 3500))
        val pace = checkNotNull(movingPace(track, 1.0))
        assertEquals(3000.0, pace.distanceMeters, 0.0)
        // 2 км за 10 мин и последний километр предыдущего участка за 3 мин 20 с.
        assertEquals(267, pace.secondsPerKm)
    }

    @Test
    fun usesTheAvailableDistanceAndDoesNotBridgePausesOrLostSamples() {
        val track = listOf(
            point(0, 0), point(150, 500),
            point(280, 700).copy(measurementGap = true), point(370, 1000),
            point(710, 1550), point(830, 1950),
        )
        val pace = checkNotNull(movingPace(track, .75))
        assertEquals(900.0, pace.distanceMeters, 0.0)
        assertEquals(400, pace.secondsPerKm)
    }

    @Test
    fun gpsCanContributeWhenStepsAreUnavailableButStationaryDriftCannot() {
        val first = point(0, 0).copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0, speedKmh = 4.0)
        val next = first.copy(tsUtcMs = 100_000, lat = 60.001)
        val drift = next.copy(tsUtcMs = 150_000, lat = 60.0012, speedKmh = 0.0)
        val track = listOf(first, next, drift)
        val pace = checkNotNull(movingPace(track, .75))
        assertEquals(111.2, pace.distanceMeters, .1)
        assertEquals(899, pace.secondsPerKm)
        assertNull(movingPace(listOf(next, drift), .75))
    }

    @Test
    fun stopClockStartsAtTheLastChangeAndResetsWhenStepsResume() {
        val track = listOf(point(0, 0), point(60, 73), point(120, 85), point(180, 85), point(240, 85))
        assertEquals(180_000L, stoppedDurationMs(track, 85, 300_000))
        assertNull(stoppedDurationMs(track, 95, 300_000))
        assertNull(stoppedDurationMs(track, 85, 600_000))
    }

    @Test fun homeMetricsIgnoreMissingIntervalsAndRest() {
        val track = listOf(point(0, 0), point(30, 60), point(90, 60), point(120, 120))
        val activity = measuredActivity(track, 0, 120000, 1.0)
        assertEquals(7.2, activity.speedKmh, .001)
        assertEquals(60_000L, activity.movingMs)
        assertEquals(60_000L, activity.stoppedMs)
        assertEquals(60, cadencePerMinute(track, 0, 120000, 120))
        assertEquals(90, cadencePerMinute(track, 0, 135000, 150))
        assertNull(cadencePerMinute(track, 0, 210000, 120))
        val gap = listOf(point(0, 0), point(30, 60).copy(measurementGap = true))
        assertEquals(0L, measuredActivity(gap, 0, 30000, 1.0).knownMs)
        assertNull(cadencePerMinute(gap, 0, 30000, 60))
    }

    @Test fun homeAndReviewExcludePausesAndUnknownGapsFromStops() {
        val track = listOf(
            point(0, 0), point(60, 60), point(120, 60),
            point(180, 60).copy(src = PositionSource.PAUSE), point(240, 60),
            point(300, 60).copy(measurementGap = true), point(360, 60).copy(breakBefore = true),
            point(780, 60), point(840, 120),
        )
        val activity = measuredActivity(track, 30_000, 810_000, 1.0)
        assertEquals(60_000L, activity.movingMs)
        assertEquals(60_000L, activity.stoppedMs)
        assertEquals(60.0, activity.meters, .001)
        assertEquals(reviewHike(track, 30_000, 810_000, 1.0).activity, activity)
    }

    @Test fun noStopIsInferredWithoutStepsOrStationaryGps() {
        val unknown = listOf(point(0, 0), point(60, 0))
        assertEquals(0L, measuredActivity(unknown, 0, 60_000, .75).knownMs)
        val stopped = unknown.map { it.copy(src = PositionSource.GPS, lat = 60.0, lon = 30.0) }
        assertEquals(60_000L, measuredActivity(stopped, 0, 60_000, .75).stoppedMs)
    }

    @Test fun dewPointNeedsValidHumidity() {
        assertEquals(9.26, checkNotNull(dewPointC(20.0, 50.0)), .02)
        assertEquals(-8.0, checkNotNull(dewPointC(-8.0, 100.0)), .01)
        assertNull(dewPointC(12.0, 0.0))
        assertNull(dewPointC(Double.NaN, 50.0))
    }

    @Test fun rollingPaceUsesDistanceAndProportionallyClipsTheOldestInterval() {
        val track = listOf(point(0, 0), point(60, 120)) +
            (1..6).map { point(60L + it * 300, 120 + it * 300) }
        val trace = paceTrace(track, 1.0)
        // 30 minutes at 1 m/s, even though the first minute was twice as fast.
        assertEquals(1000.0, trace.samples.last().second, .01)
        assertEquals(1250.0, paceTrace(track, .8).samples.last().second, .01)
        val halfMinuteEarlier = track.dropLast(1) + point(1830, 1890)
        // 30 seconds at 2 m/s and 1770 seconds at 1 m/s.
        assertEquals(984.0, paceTrace(halfMinuteEarlier, 1.0).samples.last().second, .01)
        assertEquals(listOf(60_000L), trace.starts)
        assertEquals(0L, walkStartMs(track, 1.0))
    }

    @Test fun walkClockRestartsAfterStopsPausesAndMissingIntervals() {
        val track = listOf(point(0, 0), point(60, 90), point(120, 90))
        assertNull(walkStartMs(emptyList(), .75))
        assertNull(walkStartMs(track, .75))
        assertEquals(120_000L, walkStartMs(track + point(180, 160), .75))
        val pause = point(200, 160).copy(src = PositionSource.PAUSE)
        assertNull(walkStartMs(track + pause + point(220, 180), .75))
        assertEquals(220_000L, walkStartMs(track + pause + point(220, 180) + point(280, 220), .75))
        val gap = point(200, 100).copy(measurementGap = true)
        assertEquals(200_000L, walkStartMs(track + gap + point(260, 140), .75))
        assertNull(walkStartMs(track + point(900, 200), .75))
        assertNull(walkStartMs(track + point(180, 0), .75))
    }

    @Test fun olderMixedIntervalsDoNotCreatePaceSpikesAtEitherEndOfAStop() {
        fun walking(t: Long, steps: Int) = point(t, steps).copy(
            src = PositionSource.GPS, lat = 60.0 + steps * .75 / 111195, lon = 30.0, speedKmh = 4.3)
        val track = listOf(walking(0, 0), walking(60, 96), point(120, 104),
            point(180, 104), walking(252, 139), walking(312, 235))
        val trace = paceTrace(track, .75)
        assertEquals(listOf(60_000L, 312_000L), trace.starts)
        assertEquals(trace.starts, trace.samples.map { it.first })
        assertEquals(252_000L, walkStartMs(track, .75))
        // Valid walking without GPS must still be measured using steps.
        val moving = listOf(walking(0, 0), point(60, 96), point(120, 192))
        assertEquals(2, paceTrace(moving, .75).samples.size)
    }

    @Test fun rollingPaceDoesNotConnectStopsRecordingGapsOrCounterResets() {
        val track = listOf(point(0, 0), point(60, 90), point(120, 90), point(180, 150),
            point(240, 170).copy(src = PositionSource.PAUSE), point(300, 180), point(360, 240),
            point(420, 270).copy(measurementGap = true), point(480, 390), point(540, 0),
            point(600, 60), point(1000, 300), point(1060, 360))
        val trace = paceTrace(track, 1.0)
        assertEquals(listOf(60, 180, 360, 480, 600, 1060).map { it * 1000L }, trace.starts)
        assertEquals(listOf(667.0, 1000.0, 1000.0, 500.0, 1000.0, 1000.0), trace.samples.map { it.second })
    }

    @Test fun gpsPaceAndFallbackDoNotTurnDriftOrSpoofingIntoWalking() {
        fun fix(t: Long, steps: Int, lat: Double) = point(t, steps).copy(
            src = PositionSource.GPS, lat = lat, lon = 30.0, speedKmh = 6.0)
        val a = fix(0, 0, 60.0)
        val b = fix(60, 90, 60.0009)
        assertEquals(600.0, paceTrace(listOf(a, b), .75).samples.single().second, 1.0)
        assertEquals(889.0, paceTrace(listOf(a, b.copy(spoof = true)), .75).samples.single().second, .01)
        assertEquals(0, paceTrace(listOf(a, b.copy(steps = 0, speedKmh = 0.0)), .75).samples.size)
        assertEquals(0, paceTrace(listOf(a, b.copy(lat = 63.0)), .75).samples.size)
    }

    private fun point(seconds: Long, steps: Int) = TrackPoint(
        tsUtcMs = seconds * 1000, lat = Double.NaN, lon = Double.NaN, altGps = null, sats = 0, hdop = 1.0,
        speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = steps,
        headingDeg = 0.0, src = PositionSource.NONE, markId = null,
    )
}
