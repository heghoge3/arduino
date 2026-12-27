package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.screens.HikeMoment
import com.vabugeode.app.ui.screens.MomentKind
import com.vabugeode.app.ui.screens.hikeMeasurementData
import com.vabugeode.app.ui.screens.hikeMoments
import com.vabugeode.app.ui.screens.visibleHikeMoments
import org.junit.Assert.*
import org.junit.Test

class HikeMomentsTest {
    private val minute = 60_000L
    private fun point(i: Int, height: Double = 0.0) = TrackPoint(
        tsUtcMs = i * minute, lat = Double.NaN, lon = Double.NaN, altGps = null, sats = 0, hdop = 1.0,
        speedKmh = 0.0, spoof = false, spoofMask = 0, spoofLat = null, spoofLon = null,
        tempRaw = 20.0, tempCorr = 20.0, humidity = 50.0, pressureHpa = 1000.0,
        altBaro = 0.0, battV = 4.0, battMa = 0.0, battPercent = 80, steps = i * 10,
        headingDeg = 0.0, src = PositionSource.NONE, markId = null, relativeAltitudeM = height,
    )

    private fun moments(track: List<TrackPoint>, end: Long = track.last().tsUtcMs): Map<MomentKind, HikeMoment> {
        val review = reviewHike(track, 0, end, 1.0)
        return hikeMoments(review, hikeMeasurementData(track, review), null).associateBy { it.kind }
    }

    @Test fun extremesKeepMeasuredTimesAndUnitsAndExcludeLaterSamples() {
        val rows = moments(listOf(
            point(0), point(1, 12.0).copy(tempRaw = 29.5),
            point(2, -8.0).copy(tempRaw = 7.1, humidity = 87.0),
            point(3, -2.0).copy(pressureHpa = 975.4),
            point(4, -45.0).copy(tempRaw = 50.0, humidity = 100.0, pressureHpa = 890.0),
        ), 3 * minute)
        fun check(kind: MomentKind, at: Int, value: String) {
            assertEquals(at * minute, rows.getValue(kind).time)
            assertEquals(value, rows.getValue(kind).value)
        }
        check(MomentKind.WARM, 1, "29,5 °C")
        check(MomentKind.COLD, 2, "7,1 °C")
        check(MomentKind.HUMIDITY, 2, "87 %")
        check(MomentKind.PRESSURE, 3, "975,4 гПа")
        check(MomentKind.PEAK, 1, "+12 м")
        check(MomentKind.LOW, 2, "−8 м")
        check(MomentKind.DESCENT, 2, "−20 м")
    }

    @Test fun descentUsesTimeFromSummitToBottomAndIgnoresMinorReversals() {
        val track = listOf(0, 7, 24, 4, 12, 8, 10, 5, 5).mapIndexed { i, h -> point(i, h.toDouble()) }
        val altitude = reviewAltitude(track, 0, 8 * minute)
        assertEquals(Descent(7 * minute, 3 * minute, 7.0), altitude.longestDescent)
        assertEquals(27.0, altitude.descentM!!, .001)
        assertEquals(32.0, altitude.ascentM!!, .001)
    }

    @Test fun missingAltitudePauseRestartAndLongGapNeverBecomeADescent() {
        val start = point(0, 5.0)
        val end = point(2, -20.0)
        for (track in listOf(
            listOf(start, point(1, Double.NaN), end),
            listOf(start, end.copy(measurementGap = true)),
            listOf(start, end.copy(src = PositionSource.PAUSE, breakBefore = true)),
            listOf(start, point(10, -20.0)),
        )) {
            val rows = moments(track)
            assertFalse(MomentKind.DESCENT in rows)
            assertFalse(MomentKind.LOW in rows)
            assertFalse(MomentKind.PEAK in rows)
        }
    }

    @Test fun constantInvalidAndIsolatedSamplesDoNotProduceWeatherRecords() {
        val candidate = point(1).copy(tempRaw = 30.0, humidity = 97.0, pressureHpa = 945.5)
        for (track in listOf(
            listOf(candidate),
            listOf(point(0), point(1).copy(tempRaw = 20.01, humidity = 50.01, pressureHpa = 999.99)),
            listOf(point(0), point(1).copy(tempRaw = 800.0, humidity = 101.0, pressureHpa = 1.0)),
            listOf(point(0), candidate.copy(measurementGap = true)),
            listOf(point(0), candidate.copy(tsUtcMs = 10 * minute)),
            listOf(point(0), point(1).copy(tempRaw = Double.NaN, humidity = Double.NaN, pressureHpa = Double.NaN),
                candidate.copy(tsUtcMs = 2 * minute)),
        )) {
            val rows = moments(track)
            assertTrue(rows.keys.none { it in setOf(MomentKind.WARM, MomentKind.COLD, MomentKind.HUMIDITY, MomentKind.PRESSURE) })
        }
    }

    @Test fun doNotSubstituteRunnerUpForUnconfirmedMaximum() {
        val rows = moments(listOf(point(0), point(1).copy(tempRaw = 21.0), point(12).copy(tempRaw = 40.0)))
        assertFalse(MomentKind.WARM in rows)
        assertEquals(0L, rows.getValue(MomentKind.COLD).time)
    }

    @Test fun previewIncludesLongestStopAndSpreadsMomentsAcrossTheHike() {
        fun row(i: Int, kind: MomentKind) = HikeMoment(i * minute, kind.name, "", kind)
        val moments = listOf(
            row(10, MomentKind.PEAK), row(10, MomentKind.ASCENT), row(10, MomentKind.PRESSURE),
            row(15, MomentKind.WALK), row(6, MomentKind.REST), row(1, MomentKind.COLD),
        )
        val preview = visibleHikeMoments(moments, expanded = false)
        assertEquals(listOf(MomentKind.COLD, MomentKind.REST, MomentKind.PEAK, MomentKind.WALK), preview.map { it.kind })
        assertEquals(moments.sortedBy { it.time }, visibleHikeMoments(moments, expanded = true))
        assertEquals(emptyList<HikeMoment>(), visibleHikeMoments(emptyList(), expanded = false))
    }

    @Test fun descentAtTheFinishStillHasRoomNextToPaceAndWeather() {
        fun row(min: Int, kind: MomentKind) = HikeMoment(min * minute, kind.name, "", kind)
        val rows = listOf(
            row(169, MomentKind.PACE), row(180, MomentKind.WALK), row(60, MomentKind.REST),
            row(60, MomentKind.PEAK), row(60, MomentKind.ASCENT), row(180, MomentKind.DESCENT),
            row(39, MomentKind.HUMIDITY), row(119, MomentKind.PRESSURE),
        )
        val preview = visibleHikeMoments(rows, expanded = false)
        assertEquals(listOf(MomentKind.REST, MomentKind.PRESSURE, MomentKind.PACE, MomentKind.DESCENT),
            preview.map { it.kind })
    }

    @Test fun repeatedSunEventsDoNotCrowdOutOtherKinds() {
        val rows = listOf(MomentKind.SUNRISE, MomentKind.SUNRISE, MomentKind.SUNRISE,
            MomentKind.SUNSET, MomentKind.WARM, MomentKind.HUMIDITY)
            .mapIndexed { i, kind -> HikeMoment(i * 86_400_000L, kind.name, "", kind) }
        val shown = visibleHikeMoments(rows, expanded = false)
        assertEquals(4, shown.map { it.kind }.distinct().size)
        assertEquals(rows, visibleHikeMoments(rows, expanded = true))
    }
}
