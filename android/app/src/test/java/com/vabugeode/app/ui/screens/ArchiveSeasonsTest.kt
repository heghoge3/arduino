package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ArchiveSeasonsTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val now = Instant.parse("2026-01-02T00:00:00Z").toEpochMilli()

    private fun hike(at: String, km: Double): HikeSummary {
        val start = Instant.parse(at).toEpochMilli()
        val end = start + 7_200_000L
        return HikeSummary("unit", start / 1000, null, start, end, km, 1.0, 3.0, 2, 0, 4,
            phase = HikeStateMsg.ENDED, completedAtMs = end)
    }

    @Test fun allMonthsAppearExactlyOnceAndEachSeasonHasThreeMonths() {
        val grouped = Month.values().groupBy { ArchiveSeason.from(it) }
        assertEquals(listOf(Month.JANUARY, Month.FEBRUARY, Month.DECEMBER), grouped[ArchiveSeason.WINTER])
        assertEquals(listOf(Month.MARCH, Month.APRIL, Month.MAY), grouped[ArchiveSeason.SPRING])
        assertEquals(listOf(Month.JUNE, Month.JULY, Month.AUGUST), grouped[ArchiveSeason.SUMMER])
        assertEquals(listOf(Month.SEPTEMBER, Month.OCTOBER, Month.NOVEMBER), grouped[ArchiveSeason.AUTUMN])
    }

    @Test fun winterKeepsDecemberInTheStartYearEvenWhenTheFinishFallsInJanuary() {
        val late = hike("2024-12-31T20:30:00Z", 5.0)
        val january = hike("2024-12-31T21:30:00Z", 7.0)
        val december = hike("2025-12-01T04:30:00Z", 4.0)
        val feb = hike("2024-02-29T20:30:00Z", 8.0)
        val march = hike("2024-02-29T21:30:00Z", 10.0)
        val calendar = ArchivePeriods(listOf(late, january, december, feb, march), false, now, zone)
        val last = archiveSeasons(calendar.byYear(2024))
        val current = archiveSeasons(calendar.byYear(2025))
        assertEquals(listOf(late, feb), last[0].stats.hikes)
        assertEquals(listOf(march), last[1].stats.hikes)
        assertEquals(listOf(december, january), current[0].stats.hikes)
        val all = archiveSeasons(calendar.byYear(null))
        assertEquals(5, all.sumOf { it.stats.hikes.size })
        assertEquals(34.0, all.sumOf { it.stats.km ?: 0.0 }, 0.0)
        assertEquals(36_000_000L, all.sumOf { it.stats.elapsedMs })
    }

    @Test fun sourceAndStatusStillComeFromTheConfirmedArchive() {
        val base = hike("2025-08-01T04:00:00Z", 3.0)
        val demo = base.copy(device = VIRTUAL_ID, km = 72.0)
        val data = listOf(base, demo, base.copy(phase = HikeStateMsg.ACTIVE), base.copy(phase = null),
            base.copy(phase = HikeStateMsg.RECOVERY), base.copy(completedAtMs = null))
        for (samples in listOf(false, true)) {
            val groups = archiveSeasons(ArchivePeriods(data, samples, now, zone).byYear(null))
            assertEquals(listOf(if (samples) demo else base), groups.flatMap { it.stats.hikes })
        }
    }

    @Test fun comparisonKeepsAbsenceDistinctFromZeroAndIgnoresMissingDistancesOnlyForMileage() {
        val winter = hike("2025-01-04T04:00:00Z", 8.0)
        val spring = hike("2025-04-04T04:00:00Z", 4.0)
        val summer = hike("2025-07-04T04:00:00Z", Double.NaN)
        val may = hike("2025-05-04T04:00:00Z", 1.0).copy(points = 1)
        val groups = archiveSeasons(ArchivePeriods(listOf(winter, spring, summer, may), false, now, zone).byYear(null))
        val distance = SeasonMetric.DISTANCE
        assertEquals(8.0, distance.peak(groups), 0.0)
        assertEquals(.5f, distance.fraction(groups[1].stats, 8.0))
        assertEquals(1, groups[1].stats.measured)
        assertNull(distance.value(groups[2].stats))
        assertEquals(2.0, SeasonMetric.MARKS.value(groups[2].stats))
        assertEquals(2.0, SeasonMetric.TRIPS.peak(groups), 0.0)
        assertEquals(14_400_000.0, SeasonMetric.ELAPSED.peak(groups), 0.0)
        assertTrue(SeasonMetric.entries.all { it.value(groups.last().stats) == null })
        val empty = ArchiveTotals(listOf(winter.copy(marks = 0, km = 0.0)))
        assertEquals(0f, SeasonMetric.MARKS.fraction(empty, 0.0))
        assertEquals(0f, distance.fraction(empty, 0.0))
    }
}
