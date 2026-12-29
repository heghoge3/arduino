package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.screens.HikeMeasurementKind
import com.vabugeode.app.ui.screens.hikeMeasurementData
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HikeReviewTest {
    @Test
    fun highlightsSkipIncompleteKilometersAndSplitMovementAtGaps() {
        val track = listOf(point(0,0), point(300,600), point(900,650), point(1200,1200))
        val review = reviewHike(track, 0, 1200000, 1.0)
        val moments = com.vabugeode.app.ui.screens.hikeMoments(review, hikeMeasurementData(track, review), null)
        assertTrue(moments.none { it.label.startsWith("Лучший") })
        assertEquals(300000L, moments.single { it.label == "Без остановок" }.time)
    }

    @Test
    fun restartDoesNotTurnTheOldAltitudeIntoAnOfflineClimb() {
        for (oldHeight in listOf(20.0, null, Double.NaN)) {
            val separator = point(120, 10).copy(
                src = PositionSource.PAUSE, breakBefore = true, relativeAltitudeM = oldHeight,
            )
            val track = listOf(
                point(0, 0).copy(relativeAltitudeM = 0.0),
                point(60, 10).copy(relativeAltitudeM = 20.0),
                separator,
                point(180, 10).copy(relativeAltitudeM = 62.0),
                point(240, 20).copy(relativeAltitudeM = 55.0),
            )
            for (samples in listOf(true, false)) {
                val review = reviewAltitude(track, 0, 240_000, includeSamples = samples)
                assertEquals(20.0, review.ascentM!!, .001)
                assertEquals(7.0, review.descentM!!, .001)
                if (samples) {
                    assertEquals(setOf(180_000L), review.breaks)
                    assertEquals(listOf(0.0, 20.0, 62.0, 55.0), review.samples.map { it.second })
                }
            }
            assertTrue(com.vabugeode.app.ui.screens.Metric.ALTITUDE.value(separator, 1000.0).isNaN())
        }
    }

    @Test
    fun actualReadingAfterMeasurementGapStillAnchorsTheNextClimb() {
        val first = point(60, 10).copy(src = PositionSource.PAUSE, breakBefore = true,
            measurementGap = true, relativeAltitudeM = 20.0)
        val track = listOf(point(0, 0).copy(relativeAltitudeM = 0.0), first,
            point(120, 20).copy(relativeAltitudeM = 28.0))
        val review = reviewAltitude(track, 0, 120_000)
        assertEquals(8.0, review.ascentM!!, .001)
        assertEquals(setOf(60_000L), review.breaks)
        assertEquals(20.0, com.vabugeode.app.ui.screens.Metric.ALTITUDE.value(first, 1000.0), .001)
    }

    @Test
    fun longestAscentUsesTimestampOfSummitAndIgnoresMissingInterval() {
        val track = listOf(0, 4, 8, 3, 10).mapIndexed { i, h -> point(i * 60, i * 10).copy(relativeAltitudeM = h.toDouble()) }
        val climb = reviewAltitude(track, 0, 240000).longestClimb!!
        assertEquals(120000L, climb.endMs)
        assertEquals(8.0, climb.gain, 0.001)
    }

    @Test
    fun kilometerPaceSplitsSamplesAndExcludesStopsAndGaps() {
        val track = listOf(
            point(0, 0), point(300, 600), point(600, 600), point(900, 1_500),
            point(1_200, 1_900).copy(measurementGap = true),
        )
        val review = reviewHike(track, 0, 1_200_000, 1.0, ZoneId.of("UTC"))
        assertEquals(2, review.kilometerCount)
        assertEquals(433, review.paceBetweenDistances(0.0, 1_000.0))
        assertEquals(333, review.paceBetweenDistances(1_000.0, 1_500.0))
        assertNull(review.paceBetweenDistances(1_000.0, 2_000.0))
    }

    @Test
    fun separatesMovingTimeStopsAndMissingHours() {
        val track = (0..24).map { i -> point(i * 300, minOf(i, 12) * 300) } + point(10_800, 3600)
        val review = reviewHike(track, 0, 10_800_000, 1.0, ZoneId.of("UTC"))
        assertEquals(3_600_000L, review.activity.movingMs)
        assertEquals(3_600_000L, review.activity.stoppedMs)
        assertEquals(1000, review.activity.paceSeconds)
        assertEquals(3, review.hourCount)
        assertEquals(1000, review.hour(0).activity.paceSeconds)
        assertEquals(3.6, review.hour(0).activity.speedKmh, .001)
        assertEquals(3_600_000L, review.hour(1).activity.stoppedMs)
        assertNull(review.hour(1).activity.paceSeconds)
        assertEquals(0L, review.hour(2).activity.knownMs)
        assertEquals(3_600_000L, review.stops.single().startMs)
    }

    @Test
    fun gpsMovementCountsBeforeStepCounterStartsReporting() {
        val track = (0..5).map { minute ->
            point(minute * 60, maxOf(0, minute - 3) * 100).copy(
                lat = 60.0 + minute * .0007, lon = 30.0, src = PositionSource.GPS,
                speedKmh = 4.7, hdop = .8,
            )
        }
        val review = reviewHike(track, 0, 300_000, .75)
        assertEquals(300_000L, review.activity.movingMs)
        assertEquals(0L, review.activity.stoppedMs)
        assertEquals(review.activity.meters, movingPace(track, .75)!!.distanceMeters, .001)
    }

    @Test
    fun measurementSummariesUseRecordedValuesAndExcludeUnknownSpeed() {
        val track = listOf(
            point(0, 0).copy(tempRaw = -0.2, battPercent = 80),
            point(60, 60).copy(tempRaw = Double.NaN, battPercent = 79),
            point(120, 60).copy(tempRaw = 1.0, battPercent = 99, battV = 0.0),
            point(180, 90).copy(tempRaw = 0.5, measurementGap = true),
            point(240, 150).copy(tempRaw = 0.6, battPercent = 84),
            point(300, 210).copy(tempRaw = 25.0, battPercent = 100, relativeAltitudeM = 1200.0),
        )
        val review = reviewHike(track, 0, 240_000, 1.0)
        val data = hikeMeasurementData(track, review).measurements.associateBy { it.kind }
        val temperature = data.getValue(HikeMeasurementKind.TEMPERATURE)
        val speed = data.getValue(HikeMeasurementKind.SPEED)
        val battery = data.getValue(HikeMeasurementKind.BATTERY)

        assertEquals("−0,2…+1,0 °C", temperature.value)
        assertEquals(listOf(120_000L), temperature.breaks)
        assertEquals("3,6 км/ч", speed.value)
        assertEquals(listOf(3.6, 0.0, 3.6), speed.points.map { it.second })
        assertEquals(listOf(210_000L), speed.breaks)
        assertEquals("+4 п.п.", battery.value)
        assertEquals(listOf(80.0, 79.0, 80.0, 84.0), battery.points.map { it.second })
        assertTrue(review.altitude.samples.all { it.first <= 240_000 })
    }

    @Test
    fun splitsAMeasurementAcrossClockHoursAndRequiresStopsLongerThanTenMinutes() {
        val track = listOf(point(3500, 1), point(3700, 201), point(4000, 201), point(4300, 201))
        val review = reviewHike(track, 3_500_000, 4_300_000, 1.0, ZoneId.of("UTC"))
        assertEquals(100_000L, review.hour(0).activity.movingMs)
        assertEquals(100_000L, review.hour(1).activity.movingMs)
        assertEquals(100.0, review.hour(0).activity.meters, .001)
        assertEquals(600_000L, review.hour(1).activity.stoppedMs)
        assertTrue(review.stops.isEmpty())

        val noEvidence = reviewHike(listOf(point(0, 0), point(60, 0)), 0, 60_000, 1.0)
        assertEquals(0L, noEvidence.activity.knownMs)
    }

    @Test
    fun placesStopAtRecordedDistanceAndSkipsMissingMeasurements() {
        val offsets = listOf(0.0, .0005, .0010, .0020, .0030, .0030, .0030, .0045, .0060, .0070)
        val track = offsets.mapIndexed { minute, offset ->
            point(minute * 60, 0).copy(
                lat = 60.0 + offset, lon = 30.0, src = PositionSource.GPS,
                speedKmh = if (minute in 5..6) .8 else 4.0,
                measurementGap = minute == 8,
            )
        }
        val review = reviewHike(track, 0, 540_000, .75)
        val stop = review.paceStops.single()
        assertEquals(300_000L, stop.startMs)
        assertEquals(360_000L, stop.endMs)
        assertEquals(distanceM(60.0, 30.0, 60.003, 30.0), stop.meters, .001)
        assertEquals(distanceM(60.0, 30.0, 60.004, 30.0), review.activity.meters, .001)

    }

    @Test
    fun sumsElevationsAcrossValidSegmentsWithoutCountingNoiseOrGap() {
        val track = listOf(0.0, 1.0, 10.0, 9.0, 8.0, 3.0, 3.5, 103.0, 110.0).mapIndexed { i, elevation ->
            point(i * 60, i * 50).copy(relativeAltitudeM = elevation, measurementGap = i == 7)
        }
        val altitude = reviewHike(track, 0, track.last().tsUtcMs, 0.75).altitude
        assertEquals(17.0, altitude.ascentM!!, .001)
        assertEquals(7.0, altitude.descentM!!, .001)
    }

    @Test
    fun replayClipsTheCurrentLegAndDoesNotConnectRecordedBreaks() {
        val first = point(0, 0).copy(lat = 60.0, lon = 30.0, src = PositionSource.GPS, speedKmh = 2.0)
        val second = first.copy(tsUtcMs = 10_000, lat = 60.0001, steps = 10, speedKmh = 4.0)
        val third = first.copy(tsUtcMs = 30_000, lat = 60.001, breakBefore = true, steps = 20, speedKmh = 6.0)
        val fourth = third.copy(tsUtcMs = 40_000, lat = 60.0011, breakBefore = false, steps = 30)
        val playback = hikeReplay(listOf(first, second, third, fourth), listOf(HikeStop(30_000, 730_000, third)))
        assertEquals(listOf(2.0, 6.0), playback.lines.map { it.points.first().speedKmh })
        assertEquals(listOf(0.0 to 2.0, 1.0 to 4.0), playback.lines.first().gradientStops())
        val atFiveSeconds = playback.linesUntil(5000).single().points.last()
        assertEquals(60.00005, atFiveSeconds.lat, .000001)
        assertEquals(3.0, atFiveSeconds.speedKmh, .000001)
        assertEquals(second.tsUtcMs, playback.linesUntil(20_000).single().points.last().tsMs)
        assertEquals(0L, playback.startPoint?.tsMs)
        assertEquals(40_000L, playback.endPoint?.tsMs)
        assertNotNull(playback.stops.single().position)
    }

    @Test
    fun replayBoundsCoverAllSegmentsIncludingGapsAndInteriorExtremes() {
        val empty = HikeReplay(emptyList(), emptyList())
        assertNull(empty.bounds)
        val a = ReplayPoint(0, 0.0, 3.0)
        val b = ReplayPoint(100, 4.0, -5.0)
        val c = ReplayPoint(200, -1.0, 2.0)
        val gap = ReplayLine(listOf(a, b, c), PositionSource.NONE)
        val gps = ReplayLine(listOf(c, ReplayPoint(300, -6.0, 1.0)), PositionSource.GPS)
        val replay = HikeReplay(listOf(gap, gps), emptyList())
        assertEquals(ReplayBounds(-6.0, -5.0, 4.0, 3.0), replay.bounds)
        assertEquals(listOf(1), replay.gradientIndices)
        val samePosition = HikeReplay(listOf(ReplayLine(listOf(a, a.copy(tsMs = 100)), PositionSource.GPS)), emptyList())
        assertEquals(ReplayBounds(0.0, 3.0, 0.0, 3.0), samePosition.bounds)
        val many = HikeReplay(List(70) { gps } + gps.copy(points = listOf(a, b, c)), emptyList())
        assertEquals(listOf(70) + (0..62), many.gradientIndices)
    }

    @Test
    fun steppedDisplayKeepsSpeedAndBuildsRightAngleCorners() {
        val start = ReplayPoint(0, 60.0, 30.0, 2.0)
        val end = ReplayPoint(10_000, 60.0004, 30.0002, 6.0)
        val line = ReplayLine(listOf(start, end), PositionSource.GPS)
        val stepped = line.until(5000)!!.stepped(0.000001)
        assertTrue(stepped.points.size > 2)
        assertEquals(0.0 to 2.0, stepped.gradientStops().first())
        assertEquals(1.0 to 4.0, stepped.gradientStops().last())
        stepped.points.zipWithNext().forEach { (a, b) ->
            assertTrue((a.lat == b.lat) xor (a.lon == b.lon))
            assertTrue(b.speedKmh >= a.speedKmh)
        }
    }

    @Test
    fun curvesAcrossGpsOutageUsingStepsAndWaitsDuringAStop() {
        val start = point(0, 100).copy(lat = 60.0, lon = 30.0, src = PositionSource.GPS)
        val end = start.copy(tsUtcMs = 120_000, lon = 30.0015, steps = 220, breakBefore = true)
        val gap = hikeReplay(listOf(start, point(40, 140), point(80, 140), end), emptyList(), .8).lines.single()

        assertTrue(gap.estimated)
        assertEquals(start.lon, gap.points.first().lon, 0.0)
        assertEquals(end.lon, gap.points.last().lon, 0.0)
        assertTrue(gap.points.any { it.lat > 60.00001 })
        assertEquals(4.32, gap.points.first().speedKmh, .001)
        val stopped = gap.until(60_000)!!.points.last()
        val beforeStop = gap.until(40_000)!!.points.last()
        assertEquals(beforeStop.lat, stopped.lat, 1e-9)
        assertEquals(beforeStop.lon, stopped.lon, 1e-9)
        assertEquals(60_000L, stopped.tsMs)
    }

    @Test
    fun estimatesDistanceOverTimeBetweenOldFixesWithoutSteps() {
        val start = point(0, 0).copy(lat = 60.0, lon = 30.0, src = PositionSource.GPS)
        val end = start.copy(tsUtcMs = 300_000, lat = 60.001, breakBefore = true)
        val gap = hikeReplay(listOf(start, end), emptyList()).lines.single()
        assertTrue(gap.estimated)
        assertEquals(distanceM(start.lat, start.lon, end.lat, end.lon) * 3600 / 300_000, gap.points.first().speedKmh, .001)
        assertEquals(end.lat, gap.points.last().lat, 0.0)
    }

    @Test
    fun usesTheGpsRecoveryFlagBetweenAdjacentFixes() {
        val start = point(0, 0).copy(lat = 60.0, lon = 30.0, src = PositionSource.GPS, gpsPolicy = 2)
        val end = start.copy(tsUtcMs = 60_000, lat = 60.0005, steps = 80, breakBefore = true)
        assertTrue(hikeReplay(listOf(start, end), emptyList()).lines.single().estimated)
    }

    @Test
    fun leavesGapsWithoutAnAnchorAndAcrossExplicitRecordingPauses() {
        val start = point(0, 0).copy(lat = 60.0, lon = 30.0, src = PositionSource.GPS)
        val end = start.copy(tsUtcMs = 120_000, lat = 60.001, steps = 150)
        val missing = point(60, 75)
        for (track in listOf(
            listOf(start, missing),
            listOf(start, missing, end.copy(spoof = true)),
            listOf(start, missing, end.copy(measurementGap = true)),
            listOf(start, missing.copy(src = PositionSource.PAUSE), end),
            listOf(start, missing, end.copy(lat = 61.0)),
        )) {
            assertTrue(hikeReplay(track, emptyList()).lines.isEmpty())
        }
    }

    private fun point(seconds: Int, steps: Int) = TrackPoint(
        tsUtcMs = seconds * 1000L, lat = Double.NaN, lon = Double.NaN, altGps = null, sats = 0, hdop = 1.0,
        speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = steps,
        headingDeg = 0.0, src = PositionSource.NONE, markId = null,
    )
}
