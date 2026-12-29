package com.vabugeode.app.ui.components

import org.junit.Assert.*
import org.junit.Test

class NightMinimumTemperatureTest {
    @Test fun bothBoundariesAreMeasurementsAndTiesKeepTheFirstSample() {
        val points = listOf(9L to -10.0, 10L to 3.0, 11L to 5.0, 12L to 3.0, 13L to -4.0)
        assertSame(points[1], nightMinimumTemperature(points, 10L, 12L))
        assertSame(points[3], nightMinimumTemperature(points, 11L, 12L))
        assertSame(points[4], nightMinimumTemperature(points, 11L, null))
        assertNull(nightMinimumTemperature(points, 12L, 11L))
        assertNull(nightMinimumTemperature(emptyList(), 10L, null))
    }

    @Test fun noSubstitutionInsideAGapOrAfterTheLastSample() {
        val points = listOf(0L to -10.0, 86_400_000L to 4.0, 86_460_000L to 3.5)
        assertNull(nightMinimumTemperature(points, 1L, 86_399_999L))
        assertNull(nightMinimumTemperature(points, 86_460_001L, null))
        assertSame(points[1], nightMinimumTemperature(points, 1L, 86_400_000L))
        assertNull(chartPointAt(points, 1L))
    }

    @Test fun monthOfSamplesDoesNotGetScannedForEveryNight() {
        var reads = 0
        val samples = object : AbstractList<Pair<Long, Double>>() {
            override val size = 30 * 1440
            override fun get(index: Int): Pair<Long, Double> {
                reads++
                return index.toLong() to (index % 1440).toDouble()
            }
        }
        repeat(30) {
            val begin = it * 1440L + 60L
            val end = begin + 600L
            assertEquals(begin to 60.0, nightMinimumTemperature(samples, begin, end))
        }
        assertTrue("30 scans of ten hours read $reads points", reads < 20_000)
    }
}
