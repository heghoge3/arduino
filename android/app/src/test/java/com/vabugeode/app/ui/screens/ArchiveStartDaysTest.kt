package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ArchiveStartDaysTest {
    private val utc = ZoneId.of("UTC")
    private val now = Instant.parse("2026-01-03T00:00:00Z").toEpochMilli()

    private fun trip(iso: String): HikeSummary {
        val start = Instant.parse(iso).toEpochMilli()
        val end = start + 7_200_000
        return HikeSummary("unit", start / 1000, null, start, end, Double.NaN, 0.0, 0.0, 0, 0, 0,
            phase = HikeStateMsg.ENDED, completedAtMs = end)
    }

    private fun years(rows: List<HikeSummary>, zone: ZoneId = utc, demo: Boolean = false, year: Int? = null) =
        archiveStartYears(ArchivePeriods(rows, demo, now, zone).byYear(year), zone)

    @Test fun oneCellRetainsEveryHikeEvenWithoutGps() {
        val leap = trip("2024-02-29T11:00:00Z")
        val duplicate = leap.copy(device = "restored:1")
        val list = listOf(duplicate, leap, trip("2024-02-29T21:59:59Z"))
        val year = years(list).single()
        assertEquals(1, year.days)
        assertEquals(12, year.rows.flatten().size)
        val feb = year.rows.first()[1]
        assertEquals(list, feb.hikes)
        assertEquals(3, feb.firstCell) // Thursday
        assertTrue(feb.startedOn(29))
        for (day in listOf(-3, 0, 1, 28, 30, 31, 61)) assertFalse(feb.startedOn(day))
    }

    @Test fun localStartAndYearFilterStayInSyncWithTotalsAcrossNewYear() {
        val trips = listOf(trip("2025-12-31T23:10:00Z"), trip("2025-12-31T20:10:00Z"))
        val dec = years(trips).single()
        assertEquals(1, dec.days)
        assertTrue(dec.rows.last().last().startedOn(31))
        val zone = ZoneId.of("Europe/Moscow")
        val local = years(trips, zone)
        assertEquals(listOf(2026, 2025), local.map { it.year })
        assertTrue(local.first().rows.first().first().startedOn(1))
        assertEquals(listOf(trips.last()), years(trips, zone, year = 2025).single().rows.last().last().hikes)
    }

    @Test fun unconfirmedAndMixedDataNeverAddCellsToTheWrongSource() {
        val trip = trip("2025-03-31T10:00:00Z")
        val records = listOf(trip.copy(phase = HikeStateMsg.ACTIVE), trip.copy(completedAtMs = now + 1),
            trip.copy(completedAtMs = null), trip.copy(device = VIRTUAL_ID), trip.copy(phase = HikeStateMsg.RECOVERY))
        assertTrue(years(records).isEmpty())
        assertEquals(1, years(records, demo = true).single().days)
        assertTrue(years(emptyList()).isEmpty())
    }
}
