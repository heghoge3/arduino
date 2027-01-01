package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class NameIdeasTest {
    private val utc = ZoneOffset.UTC
    private val start = Instant.parse("2026-12-27T20:39:00Z").toEpochMilli()
    private val hike = HikeSummary("private-device", start / 1000, "Место ночёвки",
        start, start + 90 * 60_000L, 14.2, -3.2, 5.3, 0, 0, 31, HikeStateMsg.ENDED)

    @Test fun noActiveOrEmptyTitleIdeas() {
        for (invalid in listOf(hike.copy(startMs = 0), hike.copy(points = 0), hike.copy(endMs = start - 1),
            hike.copy(phase = HikeStateMsg.ACTIVE), hike.copy(phase = HikeStateMsg.RECOVERY))) {
            assertTrue(hikeNameIdeas(invalid, utc).isEmpty())
        }
    }

    @Test fun localCalendarAndRecordedEndAreUsed() {
        val msk = ZoneId.of("Europe/Moscow")
        assertFalse("Через полночь" in hikeNameIdeas(hike, utc))
        assertEquals("Через полночь", hikeNameIdeas(hike, msk).first())
        assertFalse("Через полночь" in hikeNameIdeas(hike.copy(completedAtMs = start + 5000), msk))
        assertEquals("На стыке лет", hikeNameIdeas(hike.copy(
            completedAtMs = Instant.parse("2026-12-31T23:00:00Z").toEpochMilli()), msk).first())
    }

    @Test fun suggestionsAreShortStableAndNeverUseDeviceOrOtherPrivateText() {
        val ideas = hikeNameIdeas(hike, utc)
        assertTrue("По обе стороны нуля" in ideas)
        assertTrue("Декабрь · 14,2 км" in ideas)
        assertTrue(ideas.size in 2..4 && ideas.distinct() == ideas)
        assertTrue(ideas.all { it.length <= 32 })
        assertEquals(ideas, hikeNameIdeas(hike.copy(device = "b", name = null), utc))
        assertFalse(ideas.first() in hikeNameIdeas(hike.copy(name = ideas.first()), utc))
    }

    @Test fun invalidReadingsDoNotInventWeatherOrDistance() {
        for (n in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0, 1e9)) {
            val empty = hike.copy(km = n, tempMin = 27.1, tempMax = -11.0)
            assertEquals(listOf("Воскресенье · декабрь", "27 декабря"), hikeNameIdeas(empty, utc))
        }
    }
}
