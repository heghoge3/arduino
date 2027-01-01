package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.AltitudeReview
import com.vabugeode.app.data.HikeReview
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.roundToLong
import org.junit.Assert.*
import org.junit.Test

class ReplayClockTest {
    private val start = Instant.parse("2026-09-30T22:00:00Z").toEpochMilli()
    private fun review(minutes: Int) = HikeReview(start, start + minutes * 60_000L,
        emptyList(), emptyList(), AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, true)

    @Test fun exactUtcMinuteDoesNotSlipBackThroughMidnight() {
        val hike = review(540)
        val time = Instant.parse("2026-10-01T06:06:00Z").toEpochMilli()
        assertEquals(time, hike.replaySeekTime(.9f))
        assertTrue(hike.replaySeekTime(.9f.nextDown())!! < time)
        assertTrue(hike.replaySeekTime(.9f.nextUp())!! > time)
        assertNull(hike.replaySeekTime(1f))
    }

    @Test fun eachMinuteSurvivesItsSliderRoundTripAndUnrelatedFractionsKeepMillisecondPrecision() {
        for (minutes in listOf(5, 59, 540, 24 * 60, 7 * 24 * 60, 30 * 24 * 60)) {
            val hike = review(minutes)
            for (i in 0 until minutes) {
                val fraction = (i.toDouble() / minutes).toFloat()
                assertEquals(start + i * 60_000L, hike.replaySeekTime(fraction))
            }
        }
        val hike = review(540)
        val onSecond = .654321f
        assertEquals(start + 21_200_000L, hike.replaySeekTime(onSecond))
        val seek = onSecond.nextUp()
        assertTrue(hike.replaySeekTime(seek)!! > start + 21_200_000L)
        assertEquals(start + (seek.toDouble() * hike.durationMs).roundToLong(), hike.replaySeekTime(seek))
        assertEquals(start, hike.replaySeekTime(0f))
    }
}
