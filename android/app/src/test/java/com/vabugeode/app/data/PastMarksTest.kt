package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.store.PastPinSource
import org.junit.Assert.*
import org.junit.Test

class PastMarksTest {
    private val current = HikeGoalKey("phone", 200L)
    private val point = Mark(3, 10L, MarkType.TEXT, "Ива", 61.0, 29.0)

    @Test fun onlyEarlierCompletedOrLegacyHikesWithMarksAreCandidates() {
        fun state(hike: Long, phase: Int) = Codec.encode(HikeStateMsg(phase, 0, 1, hike, hike + 20, 1))
        val row = PastPinSource(50L, "Лес", state(50, HikeStateMsg.ENDED), 7L, true)
        val rows = listOf(
            row, row.copy(hike = 29L, name = null, state = null, recorded = false),
            row.copy(hike = 22L, state = state(22, HikeStateMsg.ACTIVE)),
            row.copy(hike = 21L, state = state(21, HikeStateMsg.RECOVERY)),
            row.copy(hike = 18L), row.copy(hike = 16L, state = byteArrayOf(1)),
            row.copy(hike = 15L, state = null, recorded = false),
            row.copy(hike = 0L, state = null), row.copy(hike = 200L, state = null),
            row.copy(hike = 210L, state = null),
        )
        val list = previousHikes(rows, current, { it == HikeGoalKey("phone", 29) }) { device, hike ->
            assertEquals("phone", device)
            assertEquals(29L, hike)
            4
        }
        assertEquals(listOf(PreviousHike(50, "Лес", 7), PreviousHike(29, "Поход 4", 7)), list)
    }

    @Test fun hiddenAndInvalidPinsDoNotReturnEvenWhenADeviceReusesAnId() {
        val later = point.copy(tsUtcMs = 20)
        val planned = point.copy(id = -1)
        val marks = listOf(point, later, point.copy(id = 4, lat = null), point.copy(id = 5, lon = Double.NaN),
            point.copy(id = 6, lat = 0.0, lon = 0.0), point.copy(id = 7, lat = -90.01))
        assertEquals(listOf(later, planned),
            reusableMarks(marks, listOf(planned, planned.copy(lon = 181.0)), setOf(point.recordKey)))
    }
}
