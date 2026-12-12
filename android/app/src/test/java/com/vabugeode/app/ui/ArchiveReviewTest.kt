package com.vabugeode.app.ui

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.screens.autoReview
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveReviewTest {
    private val now = 1_798_000_000_000L
    private val hike = HikeSummary(
        device = "A", hike = (now - 8_000_000) / 1000, name = null,
        startMs = now - 8_000_000, endMs = now - 4_000_000,
        km = 2.0, tempMin = 10.0, tempMax = 15.0, marks = 1, spoofPoints = 0, points = 10,
        phase = HikeStateMsg.ENDED, completedAtMs = now - 3_600_000L,
    )

    @Test fun useConfirmedFinishTimeOnly() {
        fun show(end: Long?) = autoReview(listOf(hike.copy(completedAtMs = end)), "A", HikeStateMsg.ENDED, now)
        assertTrue(show(now))
        assertTrue(show(now - 3_600_000L))
        assertFalse(show(now - 3_600_001L))
        assertFalse(show(now + 1))
        assertFalse(autoReview(listOf(hike.copy(startMs = now)), "A", HikeStateMsg.ENDED, now))
        assertFalse(show(null))
        assertFalse(show(0))
    }

    @Test fun batchSummaryNeverInterruptsActiveOrInterruptedHike() {
        val batch = listOf(hike, hike.copy(hike = hike.hike - 86400, completedAtMs = null))
        assertTrue(autoReview(batch, "A", HikeStateMsg.IDLE, now))
        assertFalse(autoReview(batch, "B", HikeStateMsg.IDLE, now))
        assertFalse(autoReview(batch, "A", HikeStateMsg.ACTIVE, now))
        assertFalse(autoReview(batch, "A", HikeStateMsg.RECOVERY, now))
        assertFalse(autoReview(batch, "A", null, now))
        assertFalse(autoReview(listOf(hike.copy(phase = HikeStateMsg.ACTIVE)), "A", HikeStateMsg.ENDED, now))
    }
}
