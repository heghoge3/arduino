package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import org.junit.Assert.*
import org.junit.Test

class TrailMemoryTest {
    @Test fun onlyFinishedPersonalHikesWithSamplesCount() {
        val first = HikeSummary("real", 1, null, 1000, 2000, 3.0, -1.0, 2.0, 1, 0, 30, HikeStateMsg.ENDED)
        val invalid = listOf(first.copy(device = VIRTUAL_ID), first.copy(phase = null),
            first.copy(points = 0), first.copy(km = Double.NaN))
        assertNull(trailMemory(invalid))
        val last = first.copy(hike = 3, startMs = 3000, endMs = 4000, km = 5.0, tempMax = 9.0)
        assertEquals(TrailMemory(2, 8.0, 1000, 4000, last, -1.0, 9.0, 2),
            trailMemory(invalid + last + first))
    }
}
