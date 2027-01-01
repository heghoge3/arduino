package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArchiveContentSearchTest {
    private val row = HikeSummary("unit", 17L, "Лес", 17_000L, 19_500L, 0.1, 4.0, 5.0, 2, 0, 4)

    @Test fun isolateDevicesHikesAndRevisionsAndNeverReturnThePrivateText() = runBlocking {
        val otherDevice = row.copy(device = "restored:unit")
        val otherHike = row.copy(hike = 18L)
        val hits = searchArchiveContent(
            listOf(row, otherDevice, otherHike), "  ЕЛКА ",
            note = { if (it.device == "unit") "Ёлка возле колодца" else "" },
            labels = { if (it.hike == 17L) listOf("Интересно", "елка у поворота") else emptyList() },
        )
        assertEquals("В заметке и метке", hits.source(row))
        assertEquals("В метке", hits.source(otherDevice))
        assertEquals("В заметке", hits.source(otherHike))
        assertNull(hits.source(row.copy(contentRevision = 1)))
        assertNull(hits.source(row.copy(marks = 1)))
        assertFalse(hits.incomplete)
    }

    @Test fun skipEmptyQueriesAndAbsentSourcesWithoutJoiningLabels() = runBlocking {
        val demo = row.copy(device = VIRTUAL_ID, marks = 0)
        val hits = searchArchiveContent(listOf(demo), "лес", { error("demo") }, { error("no marks") })
        assertFalse(hits.incomplete)
        assertNull(hits.source(demo))
        assertFalse(searchArchiveContent(listOf(row), "  ", { error("blank") }, { error("blank") }).incomplete)
        assertNull(searchArchiveContent(listOf(row), "перевал", { "" }, { listOf("пере", "вал") }).source(row))
    }

    @Test fun localReadFailurePreservesOtherSourcesButCancellationStopsTheSearch() = runBlocking {
        val second = row.copy(hike = row.hike + 1)
        val hits = searchArchiveContent(
            listOf(row, second), "склон",
            note = { if (it == row) error("unavailable") else "склон" },
            labels = { if (it == row) listOf("склон") else error("unavailable") },
        )
        assertTrue(hits.incomplete)
        assertEquals("В метке", hits.source(row))
        assertEquals("В заметке", hits.source(second))
        try {
            searchArchiveContent(listOf(row), "склон", { "" }, { throw CancellationException() })
            fail("Should propagate cancellation")
        } catch (_: CancellationException) {
            // Expected on close or when another query replaces this one.
        }
    }
}
