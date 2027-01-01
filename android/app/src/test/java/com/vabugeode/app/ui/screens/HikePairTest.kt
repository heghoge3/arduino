package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import org.junit.Assert.*
import org.junit.Test

class HikePairTest {
    private val now = HikeSummary("unit-a", 90_000, "Сосновый бор", 90_000_000L, 95_000_000L,
        14.2, -4.7, 11.9, 0, 0, 10, phase = HikeStateMsg.ENDED, completedAtMs = 95_400_000L)
    private val before = now.copy(hike = 1_000, name = "Река", startMs = 1_000_000L, endMs = 4_600_000L,
        completedAtMs = null, km = 12.73, tempMin = 1.0, tempMax = 11.86)

    @Test fun noActiveFutureOverlappingOrEmptyHikes() {
        val history = listOf(now, before, now.copy(hike = 90_001), before.copy(hike = 3, points = 0),
            before.copy(hike = 2, phase = HikeStateMsg.ACTIVE), before.copy(hike = 4, completedAtMs = 95_399_000L),
            before.copy(hike = 5, endMs = 100L), before.copy(hike = 6, phase = null))
        assertEquals(listOf(before), earlierHikes(now, history, "unit-a", 6))
        assertTrue(earlierHikes(now.copy(phase = HikeStateMsg.ACTIVE), history, "", null).isEmpty())
    }

    @Test fun demoStaysSeparateAndASecondDeviceKeepsItsOwnIdentity() {
        val demo = before.copy(device = VIRTUAL_ID, phase = null)
        val sameTime = before.copy(device = "unit-b")
        val newer = before.copy(hike = 2_000, startMs = 2_000_000, endMs = now.startMs)
        val history = listOf(demo, sameTime, newer, before)
        assertEquals(listOf(newer, before, sameTime), earlierHikes(now, history, "", null))
        assertEquals(listOf(demo), earlierHikes(now.copy(device = VIRTUAL_ID, phase = null), history, "", null))
        assertNotEquals(before.pairKey(), sameTime.pairKey())
    }

    @Test fun changesUseTheVisiblePrecisionAndFullDuration() {
        val values = pairReadings(before, now)
        assertEquals(listOf("+1,5 км", "+30 мин", "−5,7 °C", "0 °C"), values.map { it.delta })
        assertEquals("1 ч 30 мин", values[1].now)
        val reverse = pairReadings(now, before)
        assertEquals(listOf("−1,5 км", "−30 мин", "+5,7 °C", "0 °C"), reverse.map { it.delta })
        val close = pairReadings(before.copy(km = 9.96), now.copy(km = 10.04))
        assertEquals("0 км", close.first().delta)
    }

    @Test fun missingReadingsNeverBecomeZeros() {
        val none = before.copy(tempMin = Double.NaN, tempMax = Double.POSITIVE_INFINITY)
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0).forEach {
            assertEquals(PairMetric.ELAPSED, pairReadings(none.copy(km = it), now).single().metric)
        }
        assertEquals("+125 м", pairReadings(before.copy(km = .025), now.copy(km = .15)).first().delta)
    }

    @Test fun shortAndMultiDayHikes() {
        val short = before.copy(endMs = before.startMs + 59_000)
        val longer = now.copy(completedAtMs = now.startMs + 48 * 3_600_000L)
        val time = pairReadings(short, longer)[1]
        assertEquals("59 с", time.before)
        assertEquals("2 д 0 ч 00 мин", time.now)
        assertEquals("+1 д 23 ч 59 мин 1 с", time.delta)
    }

    @Test fun foldedPanelStopsAfterAFittingPair() {
        var inspected = 0
        val archive = object : AbstractList<HikeSummary>() {
            override val size = 100_000
            override fun get(index: Int): HikeSummary {
                inspected++
                return if (index == 0) now else before
            }
        }
        assertEquals(listOf(before), earlierHikes(now, archive, "", null, expanded = false))
        assertEquals(2, inspected)
    }
}
