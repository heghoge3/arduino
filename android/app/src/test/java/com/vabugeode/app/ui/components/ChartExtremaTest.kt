package com.vabugeode.app.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class ChartExtremaTest {
    private fun window(
        values: List<Pair<Long, Double>>, breaks: List<Long> = emptyList(),
        held: Boolean = false, range: LongRange = Long.MIN_VALUE..Long.MAX_VALUE,
    ) = ChartWindow(listOf(ChartSeries(values, Color.Red, "T")), breaks, held, range)

    private fun ChartWindow.plot(limit: Int, threshold: Double) = samples(limit, threshold).single().second
    private fun List<ChartPt>.values() = map { it.t to it.v }

    @Test fun smoothWeekKeepsTheObservedHighAndLowAtTheirOriginalTimes() {
        val start = 1_798_761_600_000L
        val days = 7 * 1440
        val points = List(days + 1) { minute ->
            fun wave(at: Int): Double =
                if (abs(minute - at) >= 40) 0.0 else .5 + .5 * cos(PI * (minute - at) / 40)
            val t = 13.0 + 2.1 * sin(2 * PI * (minute - 600) / 1440)
            start + minute * 60_000L to t - 4.0 * wave(2 * 1440 + 240) + 3.0 * wave(5 * 1440 + 960)
        }
        assertTrue(points.zipWithNext().all { (a, b) -> abs(b.second - a.second) < .16 })
        val chart = window(points)
        val plain = chart.plot(208, Double.POSITIVE_INFINITY)
        assertTrue(plain.minOf { it.v } - chart.minimum > 1)
        val line = chart.plot(208, .3)
        assertEquals(listOf(points.minBy { it.second }, points.maxBy { it.second }), line.filter { it.peak }.values())
        assertSame(line, chart.plot(208, .3))
        assertEquals(plain.values(), chart.plot(208, Double.POSITIVE_INFINITY).values())
        assertTrue(chart.plot(points.size, .3).none { it.peak })
    }

    @Test fun oppositeExtremesInOneIntervalStayInTimeOrderAfterAnInterruption() {
        val points = listOf(10L to 1.0, 20L to 1.0, 200L to 2.0, 201L to 8.0, 202L to -5.0,
            203L to 7.9, 204L to 7.9, 205L to 7.9, 206L to 7.9, 5_000L to 4.0)
        val plot = window(points, listOf(200L)).plot(4, 3.0)
        assertEquals(listOf(201L to 8.0, 202L to -5.0), plot.filter { it.peak }.values())
        assertEquals(listOf(201L to 8.0), plot.filter { it.breakBefore }.values())
        assertTrue(plot.zipWithNext().all { (a, b) -> a.t < b.t })
    }

    @Test fun noExtraPointsForFlatHeldOrOutsideReadings() {
        val flat = List(100) { it * 1000L to 11.0 }
        val points = flat.toMutableList().apply {
            this[0] = 0L to 30.0
            this[99] = 99_000L to -2.0
        }
        assertTrue(window(flat).plot(10, .1).none { it.peak })
        assertTrue(window(points, range = 1_000L..98_000L).plot(10, .1).none { it.peak })
        val battery = window(points, held = true)
        assertEquals(battery.plot(10, Double.POSITIVE_INFINITY).values(), battery.plot(10, .1).values())
        assertTrue(battery.plot(10, .1).none { it.peak })
    }
}
