package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.RoutePreviewPoint
import com.vabugeode.app.protocol.HikeStateMsg
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ArchiveFilterTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val start = Instant.parse("2024-02-28T20:01:00Z").toEpochMilli()
    private val end = Instant.parse("2024-02-29T21:02:00Z").toEpochMilli()
    private val row = HikeSummary(
        "unit", start / 1000, null, start, start + 5000, 0.0, 1.0, 4.0, 3, 0, 4,
        HikeStateMsg.ENDED, end,
    )

    private fun matches(q: String, hike: HikeSummary = row) = ArchiveQuery(q, zone).matches(hike, "Озёрный склон")

    @Test fun caseFoldingAndRussianMonthNames() {
        for (q in listOf("ОЗЕРНЫЙ", " ОЗЁРНыЙ ", "февраля", "февраль 2024", "28 февраля", "  ")) {
            assertTrue(q, matches(q))
        }
        assertFalse(matches("стоянка"))
    }

    @Test fun searchEveryLocalDayButNeverInventAFinishDate() {
        for (q in listOf("28.02", "29/2", "29.02.2024", "2024-02-29", "1.3.2024")) {
            assertTrue(q, matches(q))
        }
        for (q in listOf("29.02.2023", "31.02.2024", "27.02", "2024-03-02", "0/1", "3.13", "1.3.2025")) {
            assertFalse(q, matches(q))
        }
        assertFalse(matches("1.3", row.copy(completedAtMs = null)))
        assertFalse(matches("29.2", row.copy(completedAtMs = start - 1)))
        assertFalse(ArchiveQuery("1.3", ZoneId.of("UTC")).matches(row, ""))
        assertTrue(matches("01.01", row.copy(completedAtMs = Instant.parse("2024-12-31T23:00:00Z").toEpochMilli())))
    }

    @Test fun filtersUseExplicitFacts() {
        assertTrue(ArchiveFilter.ALL.accepts(row))
        assertTrue(ArchiveFilter.MARKS.accepts(row))
        assertFalse(ArchiveFilter.MARKS.accepts(row.copy(marks = 0)))
        assertFalse(ArchiveFilter.TRACK.accepts(row))
        assertTrue(ArchiveFilter.TRACK.accepts(row.copy(
            preview = listOf(listOf(RoutePreviewPoint(1f, 0f), RoutePreviewPoint(0f, 1f))),
        )))
        assertTrue(ArchiveFilter.FINISHED.accepts(row))
        assertFalse(ArchiveFilter.FINISHED.accepts(row.copy(phase = null)))
        assertTrue(ArchiveFilter.INTERRUPTED.accepts(row.copy(phase = HikeStateMsg.RECOVERY)))
        assertFalse(ArchiveFilter.INTERRUPTED.accepts(row.copy(phase = HikeStateMsg.ACTIVE)))
        assertTrue(ArchiveFilter.LOCAL.accepts(row.copy(remoteDeleted = true)))
        assertTrue(ArchiveFilter.LOCAL.accepts(row.copy(device = "restored:1")))
        assertFalse(ArchiveFilter.LOCAL.accepts(row))
    }
}
