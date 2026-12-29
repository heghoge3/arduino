package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class TrailGpsCalendarTest {
    private val nextDate = LocalDate.of(2026, 9, 6)

    private fun cross(at: Long, zone: ZoneId, interrupted: Boolean = false): TrailFacts {
        val start = at - 12_000
        val track = (0..18 step 3).map { seconds ->
            TrackPoint(
                start + seconds * 1000L, 60.0 + seconds / 111195.0, 30.0, null,
                8, 5.0, 3.6, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80,
                seconds, 0.0, PositionSource.GPS, null, measurementGap = interrupted && seconds == 9,
            )
        }
        return TrailAnalyzer.analyze(track, emptyList(), start, zone, .75, track.last().tsUtcMs)
    }

    @Test fun delayedPositionBelongsToTheWholeMeasuredLegAtMidnight() {
        for (zone in listOf(ZoneOffset.UTC, ZoneId.of("America/Santiago"), ZoneId.of("Asia/Kathmandu"))) {
            val t = nextDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val f = cross(t, zone)
            val yesterday = f.days.getValue(nextDate.minusDays(1))
            val today = f.days.getValue(nextDate)
            assertEquals(.018, f.values.getValue("km"), .000001)
            assertEquals(.012, yesterday.km, .000001)
            assertEquals(.006, today.km, .000001)
            assertEquals(12.0, yesterday.steps, .000001)
            assertEquals(6.0, today.seconds, .000001)
            assertEquals(.006, f.values.getValue("nightKm"), .000001)
            assertEquals(6.0, f.values.getValue("nightHours") * 3600, .000001)
        }
    }

    @Test fun aLongerGpsVectorAtDawnDoesNotDoubleCountAnyTimeOrSteps() {
        val t = nextDate.atTime(4, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val f = cross(t, ZoneOffset.UTC)
        assertEquals(.012, f.values.getValue("nightKm"), .000001)
        assertEquals(.018, f.days.getValue(nextDate).km, .000001)
        assertEquals(18.0, f.days.getValue(nextDate).steps, .000001)
        assertEquals(18.0, f.days.getValue(nextDate).seconds, .000001)
        assertEquals(18.0, f.values.getValue("movingHours") * 3600, .000001)
        assertEquals(12.0, f.values.getValue("nightHours") * 3600, .000001)
    }

    @Test fun aBreakDiscardsTheUnconfirmedDistanceOnBothSides() {
        val t = nextDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val f = cross(t, ZoneOffset.UTC, interrupted = true)
        assertEquals(0.0, f.values.getValue("km"), 0.0)
        assertEquals(0.0, f.days.values.sumOf { it.km }, 0.0)
        assertEquals(15.0, f.days.values.sumOf { it.seconds }, 0.0)
    }
}
