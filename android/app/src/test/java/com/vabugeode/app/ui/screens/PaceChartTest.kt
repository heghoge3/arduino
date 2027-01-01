package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.ActivitySample
import com.vabugeode.app.data.AltitudeReview
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.kilometerReview
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class PaceChartTest {
    @Test fun rangeFollowsTheRecordedPaceInsteadOfAddingEmptyMinutes() {
        val scale = paceTicks(listOf(665, 512, 534), 1f)
        assertEquals(480, scale.first())
        assertEquals(690, scale.last())
        assertTrue(paceTicks(listOf(665, 512, 534), 1.8f).size < scale.size)
    }

    @Test fun boundedTicksCoverShortUniformAndVerySlowWalks() {
        assertTrue(paceTicks(emptyList(), 1f).isEmpty())
        for (values in listOf(listOf(0), listOf(512, 512), listOf(500, 501), listOf(1, 9600), listOf(7, Int.MAX_VALUE))) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                val ticks = paceTicks(values, scale)
                assertTrue(ticks.size in 2..12)
                assertTrue(ticks.first() in 0..values.min())
                assertTrue(ticks.last() >= values.max())
                assertTrue(ticks.zipWithNext().all { (a, b) -> a < b })
            }
        }
    }

    @Test fun breaksAtBoundariesAndMissingKilometersSplitTheLineButRestsDoNot() {
        var time = 0L
        val samples = buildList {
            fun leg(metres: Int, gap: Boolean = false) {
                if (gap) time += 60_000
                add(ActivitySample(time, time + 600_000, metres.toDouble()))
                time += 600_000
            }
            leg(1000)
            leg(0)
            leg(1000)
            leg(1000, gap = true)
            leg(1000)
            leg(500)
            leg(500, gap = true)
            leg(1000)
            leg(200)
        }
        val review = HikeReview(0L, time, samples, emptyList(), AltitudeReview(emptyList(), null, null),
            ZoneOffset.UTC, fromTrack = true)
        val report = checkNotNull(review.kilometerReview())
        assertEquals(listOf(0..1, 2..3, 5..6), report.connectedSplits())
        val intervals = review.paceIntervals(report)
        assertNull(intervals[4].seconds)
        assertEquals(intervals, review.paceIntervals(null))
        assertEquals("6–6,2 км", intervals.last().intervalLabel(6, false))
    }
}
