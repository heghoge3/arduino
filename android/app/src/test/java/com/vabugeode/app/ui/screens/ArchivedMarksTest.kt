package com.vabugeode.app.ui.screens

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import org.junit.Assert.*
import org.junit.Test

class ArchivedMarksTest {
    private val first = Mark(1, 2000L, MarkType.FOUND, "Ёлка", 54.0, 31.0)

    @Test fun replayRequiresActualCoordinatesAndAnInRangeTimestamp() {
        fun state(mark: Mark) = mark.replayStatus(1000L, 3000L)
        for (t in listOf(1000L, 3000L)) assertEquals(MarkReplay.AVAILABLE, state(first.copy(tsUtcMs = t)))
        for (t in listOf(999L, 3001L)) assertEquals(MarkReplay.OUTSIDE, state(first.copy(tsUtcMs = t)))
        assertEquals(MarkReplay.NO_TIME, state(first.copy(tsUtcMs = 0)))
        val unavailable = listOf(
            first.copy(lat = null), first.copy(lon = null), first.copy(lat = Double.NaN),
            first.copy(lon = Double.POSITIVE_INFINITY), first.copy(lat = 91.0),
            first.copy(lon = -181.0), first.copy(lat = 0.0, lon = 0.0),
        )
        for (mark in unavailable) assertEquals(MarkReplay.NO_POSITION, state(mark))
        assertEquals(unavailable.size, archiveMarkRows(unavailable, "").size)
    }

    @Test fun searchByNumberLabelAndKindInRecordingOrder() {
        val missing = first.copy(id = 3, tsUtcMs = 0L, lat = null, text = "Озеро")
        val early = first.copy(id = 4, tsUtcMs = 1000L, type = MarkType.MARK, text = "")
        val later = first.copy(id = 2, tsUtcMs = first.tsUtcMs, text = "Шалаш")
        val marks = listOf(missing, later, first, early)
        fun ids(query: String) = archiveMarkRows(marks, query).map { it.id }
        assertEquals(listOf(4, 1, 2, 3), ids(" "))
        assertEquals(listOf(1), ids("ЕЛКА"))
        assertEquals(listOf(4), ids("№ 4"))
        assertEquals(listOf(2), ids("#2"))
        assertEquals(listOf(1, 2, 3), ids("нашл"))
        assertEquals(listOf(4), ids("метка"))
        assertTrue(ids("водопад").isEmpty())
    }
}
