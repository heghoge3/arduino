package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.HikeStop
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class ReplayStopTapTest {
    private val point = TrackPoint(
        0, 51.0, 1.0, null, 8, 1.0, 4.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, 0, 0.0, PositionSource.GPS, null,
    )

    @Test fun revisitingTheSameCampSelectsTheVisibleVisitNearestInTime() {
        val first = HikeStop(1_000_000L, 2_000_000L, point)
        val second = HikeStop(3_000_000L, 4_000_000L, point.copy(tsUtcMs = 3_000_000L))
        val unknown = HikeStop(5_000_000L, 6_000_000L, null)
        for (stops in listOf(listOf(first, second, unknown), listOf(unknown, second, first))) {
            fun cursor(time: Long) = HikeMapCursor(HikeReplay(emptyList(), stops), time)
            assertEquals(second.startMs, cursor(8_000_000L).stopAt(24f) { 0f })
            assertEquals(second.startMs, cursor(second.startMs).stopAt(24f) { 24f })
            assertEquals(first.startMs, cursor(second.startMs - 1).stopAt(24f) { 0f })
            assertNull(cursor(first.startMs - 1).stopAt(24f) { error("future stop") })
            assertNull(cursor(8_000_000L).stopAt(24f) { 24.01f })
            assertNull(cursor(8_000_000L).stopAt(24f) { Float.NaN })
            assertEquals(first.startMs, cursor(8_000_000L).stopAt(24f) { if (it === point) 2f else 3f })
        }
    }
}
