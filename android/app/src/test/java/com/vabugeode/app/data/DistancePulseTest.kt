package com.vabugeode.app.data

import com.vabugeode.app.achievements.TrailAnalyzer
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class DistancePulseTest {
    private val t = Instant.parse("2026-03-14T23:30:00Z").toEpochMilli()

    private fun walk(period: Int, on: Int, stride: Double, duration: Int = 3600, moving: Boolean = true) =
        (0..duration).map { second ->
            val gps = second % period < on
            val n = if (moving) second else 0
            TrackPoint(t + second * 1000L,
                if (gps) 60.0 + n * stride / 111195.0 else Double.NaN, if (gps) 30.0 else Double.NaN, null,
                if (gps) 9 else 0, 1.0, if (moving && gps) 3.6 * stride else 0.0, false, 0, null, null,
                20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, n, 0.0,
                if (gps) PositionSource.GPS else PositionSource.NONE, null)
        }

    @Test fun anHourOfBriefFixesUsesMeasuredStepsUntilMovementIsConfirmed() {
        var mismatch = 0
        for (period in listOf(15, 30, 60)) for (on in listOf(0, 1, 2, 4, 7, 9)) {
            val track = walk(period, on, 0.75)
            val actual = measuredActivity(track, t, track.last().tsUtcMs, 0.75).meters
            val recorded = trackKm(track, .75) * 1000
            val facts = TrailAnalyzer.analyze(track, emptyList(), t, ZoneOffset.UTC, .75, track.last().tsUtcMs)
            val daily = facts.days.values.sumOf { it.km } * 1000
            val achievements = facts.values.getValue("km") * 1000
            println("cycle=$period gps=$on history=$recorded active=$actual achievements=$achievements daily=$daily")
            for (metres in listOf(actual, recorded, achievements, daily)) if (kotlin.math.abs(metres - 2700.0) > .3) mismatch++
            if (on in 2..4) assertEquals(0.0, facts.values["gpsRunKm"] ?: 0.0, .000001)
        }
        assertEquals(0, mismatch)
    }

    @Test fun neverCreatesAMovementOrAnExtraGpsRecordForStationaryNoise() {
        val track = walk(15, 2, .75, 120, moving = false).mapIndexed { i, p ->
            if (p.src == PositionSource.GPS) p.copy(lat = p.lat + (i % 2) * 0.00002) else p
        }
        assertEquals(0.0, trackKm(track), 0.0)
        val facts = TrailAnalyzer.analyze(track, emptyList(), t, ZoneOffset.UTC, .75, track.last().tsUtcMs)
        assertEquals(0.0, facts.values.getValue("km"), 0.0)
    }

    @Test fun stepsOnBothSidesOfMidnightAreInTheirOwnDays() {
        val start = Instant.parse("2026-03-14T23:59:58Z").toEpochMilli()
        val track = walk(5, 5, .75, 5).mapIndexed { i, p -> p.copy(tsUtcMs = start + i * 1000L) }
            .toMutableList().apply { set(5, last().copy(src = PositionSource.NONE)) }
        val facts = TrailAnalyzer.analyze(track, emptyList(), start, ZoneOffset.UTC, .75, track.last().tsUtcMs)
        assertEquals(3.75, trackKm(track) * 1000, 1e-6)
        assertEquals(2, facts.days.size)
        val days = facts.days.toSortedMap().values.toList()
        assertEquals(1.50, days.first().km * 1000, 1e-6)
        assertEquals(2.25, days.last().km * 1000, 1e-6)
        assertEquals(0.0, facts.values["gpsRunKm"] ?: 0.0, 0.0)
        assertEquals(0.0, facts.values["dir0"] ?: 0.0, 0.0)
    }

    @Test fun unusableTransitionsNeverTriggerStepFallback() {
        val (a, b, after) = walk(3, 2, .75, 3)
        assertEquals(0.75, stepsBeforeSignalLoss(a, b, after, .75), .0)
        for (next in listOf(
            after.copy(src = PositionSource.PAUSE), after.copy(src = PositionSource.GPS),
            after.copy(spoof = true), after.copy(uncertain = true), after.copy(measurementGap = true),
            after.copy(gpsPolicy = 1, spoofMask = 128), after.copy(src = PositionSource.START),
            after.copy(steps = 0), after.copy(steps = 5000), null,
            after.copy(tsUtcMs = b.tsUtcMs + 330_001L)
        )) assertEquals(0.0, stepsBeforeSignalLoss(a, b, next, .75), 0.0)
        assertEquals(0.0, stepsBeforeSignalLoss(a, b.copy(steps = 0), after, .75), 0.0)
        val waiting = b.copy(tsUtcMs = a.tsUtcMs + 121_000L)
        assertEquals(0.0, stepsBeforeSignalLoss(a, waiting, after.copy(tsUtcMs = waiting.tsUtcMs + 1000), .75), 0.0)
        val circling = b.copy(steps = 9, tsUtcMs = a.tsUtcMs + 9000L)
        assertEquals(0.0, stepsBeforeSignalLoss(a, circling, after.copy(steps = 10, tsUtcMs = circling.tsUtcMs + 1000), .75), 0.0)
    }

    @Test fun aLongConfirmedSpanAndItsRemainderEachCountOnce() {
        val track = walk(10, 9, .75, 10)
        val confirmed = distanceM(track.first().lat, 30.0, track[7].lat, 30.0)
        val facts = TrailAnalyzer.analyze(track, emptyList(), t, ZoneOffset.UTC, .75, track.last().tsUtcMs)
        assertEquals(confirmed + 3 * .75, trackKm(track) * 1000, 1e-6)
        assertEquals(confirmed + 3 * .75, facts.values.getValue("km") * 1000, 1e-6)
        assertEquals(confirmed, facts.values.getValue("gpsRunKm") * 1000, 1e-6)
        assertEquals(confirmed, facts.values.getValue("dir0") * 1000, 1e-6)
    }

    @Test fun anExactHdopLimitAcceptsDecimalStridesOnThePhoneAndOnTheDevice() {
        val (a, b, after) = walk(3, 2, .75, 3)
        for ((count, stride) in listOf(10 to 1.10, 19 to .55)) {
            val last = b.copy(tsUtcMs = t + 20_000, steps = count, hdop = 3.3)
            val none = after.copy(tsUtcMs = t + 21_000, steps = count + 1)
            assertEquals(count * stride, stepsBeforeSignalLoss(a, last, none, stride), 1e-8)
            assertEquals(0.0, stepsBeforeSignalLoss(a, last.copy(steps = count + 1), none, stride), 0.0)
        }
    }
}
