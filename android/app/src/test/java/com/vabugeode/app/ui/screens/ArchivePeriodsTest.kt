package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ArchivePeriodsTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()
    private val start = time("2025-12-31T20:30:00Z")
    private val end = time("2025-12-31T21:15:00Z")
    private val now = time("2026-03-01T00:00:00Z")
    private val row = HikeSummary("unit", start / 1000, null, start, end - 120_000L, 3.25,
        2.0, 3.0, 3, 0, 100, phase = HikeStateMsg.ENDED, completedAtMs = end)

    @Test fun splitByLocalStartAndCountEachCrossingOnlyOnce() {
        val next = row.copy(device = "restored:1", startMs = end, hike = end / 1000,
            endMs = end + 300_000L, completedAtMs = end + 600_000L)
        val rows = listOf(row, next)
        val source = ArchivePeriods(rows, false, now, zone)
        assertEquals(listOf(2026, 2025), source.years)
        assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2025, 12)), source.months.keys.toList())
        val dec = source.byYear(2025).values.single()
        assertEquals(2_700_000L, dec.elapsedMs)
        assertEquals(3L, dec.marks)
        assertEquals(3.25, dec.km!!, 0.0)
        val utc = ArchivePeriods(rows, false, now, ZoneId.of("UTC")).byYear(null).values.single()
        assertEquals(3_300_000L, utc.elapsedMs)
        assertEquals(6L, utc.marks)
        assertEquals(6.5, utc.km!!, 0.0)
    }

    @Test fun neverCombineDemoLiveInterruptedOrUnconfirmedRecordsWithKnownFinishes() {
        val demo = row.copy(device = VIRTUAL_ID, km = 99.0)
        val rows = listOf(row, demo, row.copy(phase = null), row.copy(phase = HikeStateMsg.ACTIVE),
            row.copy(phase = HikeStateMsg.RECOVERY), row.copy(completedAtMs = null),
            row.copy(startMs = 0L), row.copy(completedAtMs = now + 1), row.copy(completedAtMs = start - 1))
        val real = ArchivePeriods(rows, false, now, zone)
        assertEquals(7, real.skipped)
        assertEquals(listOf(row), real.months.values.single())
        val samples = ArchivePeriods(rows, true, now, zone)
        assertEquals(0, samples.skipped)
        assertEquals(listOf(demo), samples.months.values.single())
        assertTrue(ArchivePeriods(listOf(demo), false, now, zone).months.isEmpty())
    }

    @Test fun missingDistanceIsNotInterpretedAsAZeroLengthWalk() {
        val unknown = listOf(row.copy(points = 1), row.copy(km = -1.0), row.copy(km = Double.NaN),
            row.copy(km = Double.POSITIVE_INFINITY))
        val unavailable = ArchiveTotals(unknown)
        assertNull(unavailable.km)
        assertEquals(0, unavailable.measured)
        assertEquals(12L, unavailable.marks)
        val partial = ArchiveTotals(unknown + row.copy(km = 0.0) + row)
        assertEquals(2, partial.measured)
        assertEquals(3.25, partial.km!!, 0.0)
    }
}
