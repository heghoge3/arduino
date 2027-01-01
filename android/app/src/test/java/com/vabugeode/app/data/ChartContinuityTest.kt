package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class ChartContinuityTest {
    private val hour = (0..60).map { i ->
        TrackPoint(
            i * 60_000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
            20.0 - i * .2, 20.0, 40.0 + i * .6, 1000.0 - i * .06, i * 2.0,
            4.0, 0.0, 90 - i, i, 0.0, PositionSource.NONE, null,
        )
    }

    @Test fun explicitBreaksInvalidateTrendsEvenWhenTimestampsAreClose() {
        for (marker in listOf(
            hour[31].copy(measurementGap = true),
            hour[31].copy(src = PositionSource.PAUSE, breakBefore = true),
        )) {
            val track = hour.toMutableList().apply { set(31, marker) }
            for (metric in listOf("PRESSURE", "TEMP", "HUMIDITY", "ALTITUDE", "BATTERY")) {
                assertNotNull(metric, chartInsight(metric, hour))
                assertNull(metric, chartInsight(metric, track))
            }
        }
    }

    @Test fun theFirstRealSampleAfterAGapCanStartANewThirtyMinuteWindow() {
        val track = hour.toMutableList().apply { set(30, hour[30].copy(measurementGap = true)) }
        val text = chartInsight("TEMP", track)
        assertTrue(checkNotNull(text).startsWith("За последние 30 минут"))
        assertEquals(text, chartInsight("TEMP", (track + track).reversed()))
        track[30] = hour[30].copy(src = PositionSource.PAUSE, breakBefore = true)
        assertNull(chartInsight("TEMP", track))
        track[30] = hour[30].copy(breakBefore = true)
        assertEquals(chartInsight("TEMP", hour), chartInsight("TEMP", track))
    }

    @Test fun aLongGapBeforeTheRecentWindowDoesNotInvalidateThirtyFreshMinutes() {
        val track = hour.filterIndexed { i, _ -> i !in 10..29 }
        assertTrue(checkNotNull(chartInsight("TEMP", track)).startsWith("За последние 30 минут"))
        val earlier = hour.map { it.copy(tsUtcMs = it.tsUtcMs - 86_400_000L) }
        assertEquals(chartInsight("TEMP", hour), chartInsight("TEMP", earlier + hour))
    }

    @Test fun outOfRangeBatteryPercentDoesNotCreateATrend() {
        val track = hour.mapIndexed { i, p -> p.copy(battPercent = if (i < 30) 70 else 255) }
        assertNull(chartInsight("BATTERY", track))
    }
}
