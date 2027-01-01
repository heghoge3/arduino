package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TrailLocalTimeTest {
    private fun point(ms: Long, steps: Int) = TrackPoint(
        ms, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, steps, 0.0, PositionSource.NONE, null,
    )

    private fun interval(local: String, zone: ZoneId, duration: Int): TrailFacts {
        val start = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
        val end = start + duration * 1000L
        return TrailAnalyzer.analyze(listOf(point(start, 0), point(end, duration)), emptyList(), start, zone, 1.0, end)
    }

    @Test fun creditOnlyThePartInsideTheLocalNight() {
        for (zone in listOf("Europe/Moscow", "Asia/Kathmandu", "America/St_Johns", "Pacific/Kiritimati").map(ZoneId::of)) {
            for ((local, seconds) in listOf("2026-03-13T23:59:30" to 90, "2026-03-14T03:59:30" to 30)) {
                val facts = interval(local, zone, 120)
                assertEquals(seconds.toDouble(), (facts.values["nightHours"] ?: 0.0) * 3600, .000001)
                assertEquals(seconds / 1000.0, facts.values["nightKm"] ?: 0.0, .000001)
                assertEquals(.120, facts.days.values.sumOf { it.km }, .000001)
                assertEquals(120.0, facts.days.values.sumOf { it.seconds }, .000001)
            }
        }
    }

    @Test fun calendarCountersUseTheirOwnPartOfAMidnightInterval() {
        val facts = interval("2026-03-13T23:59:30", ZoneId.of("Europe/Moscow"), 120)
        assertEquals(.03, facts.values["xFriday13Km"] ?: 0.0, .000001)
        assertEquals(.09, facts.values["xPiKm"] ?: 0.0, .000001)
        assertEquals(30.0, facts.days.getValue(LocalDate.parse("2026-03-13")).steps, .001)
        assertEquals(90.0, facts.days.getValue(LocalDate.parse("2026-03-14")).steps, .001)
    }

    @Test fun firstAcceptedCounterBelongsToDaysWithoutInventingTimeOrKilometres() {
        val zone = ZoneId.of("Asia/Kathmandu")
        val start = LocalDateTime.parse("2026-12-31T23:59:30").atZone(zone).toInstant().toEpochMilli()
        val point = point(start + 120_000L, 120)
        fun facts(p: TrackPoint) = TrailAnalyzer.analyze(listOf(p), emptyList(), start, zone, 1.0, p.tsUtcMs)
        val f = facts(point)
        assertEquals(120.0, f.days.values.sumOf { it.steps }, .000001)
        assertEquals(30.0, f.days.getValue(LocalDate.parse("2026-12-31")).steps, .000001)
        assertEquals(0.0, f.days.values.sumOf { it.seconds + it.km }, 0.0)
        assertEquals(0.0, facts(point.copy(measurementGap = true)).days.values.sumOf { it.steps }, 0.0)
    }

    @Test fun springGapAndRepeatedHourCountRealElapsedSeconds() {
        for ((day, hours) in listOf("2026-03-29" to 3, "2026-10-25" to 5)) {
            val zone = ZoneId.of("Europe/Berlin")
            val start = LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli()
            val track = (0..hours * 20).map { point(start + it * 180_000L, it * 180) }
            val facts = TrailAnalyzer.analyze(track, emptyList(), start, zone, 1.0, track.last().tsUtcMs)
            assertEquals(hours.toDouble(), facts.values.getValue("nightHours"), .000001)
            assertEquals(hours * 3.6, facts.values.getValue("nightKm"), .000001)
        }
    }
}
