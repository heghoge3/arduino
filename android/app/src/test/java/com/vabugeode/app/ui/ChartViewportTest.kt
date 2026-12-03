package com.vabugeode.app.ui

import com.vabugeode.app.ui.components.ChartViewport
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.ui.components.chartWindowPoints
import com.vabugeode.app.ui.components.chartTimeStep
import com.vabugeode.app.ui.components.chartTimeTicks
import com.vabugeode.app.ui.components.dischargeSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ChartViewportTest {
    @Test
    fun batteryDeclinesBetweenGapsWithoutLockingOnSingleDips() {
        val readings = listOf(99.0, 100.0, 100.0, 91.0, 100.0, 99.0, 99.0, 98.0, 98.0, 99.0)
            .mapIndexed { index, value -> index * 60_000L to value }
        val next = readings.last().first + 600_000L
        val samples = readings + listOf(next to 100.0, (next + 60_000L) to 100.0)
        val result = dischargeSeries(samples, emptyList())
        assertEquals(samples.map { it.first }, result.map { it.first })
        val firstSegment = result.take(readings.size).map { it.second }
        assertTrue(firstSegment.zipWithNext().all { (a, b) -> b <= a })
        assertEquals(100.0, firstSegment.first(), 0.0)
        assertEquals(98.0, firstSegment.last(), 0.0)
        assertEquals(100.0, result.last().second, 0.0)
    }

    @Test
    fun zoomKeepsTimeUnderFingersAndPanStopsAtEdges() {
        val v = ChartViewport().transform(4.0, 0.75, 0.0, 1.0 / 64)
        assertEquals(0.75, v.start + 0.75 * v.span, 0.000001)
        assertEquals(0.25, v.span, 0.000001)
        assertEquals(0.0, v.transform(1.0, 0.5, 100.0, 1.0 / 64).start, 0.0)
        assertEquals(0.75, v.transform(1.0, 0.5, -100.0, 1.0 / 64).start, 0.0)
        assertEquals(ChartViewport(), v.transform(0.01, 0.5, 0.0, 1.0 / 64))
        assertEquals(1.0 / 64, v.transform(1000.0, 0.5, 0.0, 1.0 / 64).span, 0.0)
    }

    @Test
    fun visiblePointsKeepBoundaryNeighboursAndDetails() {
        val points = (0L..100L).map { it * 1000 to it.toDouble() }
        val window = chartWindowPoints(points, 40_000, 45_000)
        assertEquals(39_000L, window.first().first)
        assertEquals(46_000L, window.last().first)
        assertEquals(8, window.size)
        assertEquals(listOf(points[45], points[46]), chartWindowPoints(points, 45_100, 45_900))
    }

    @Test
    fun timeTicksBecomeFinerWhenZooming() {
        assertTrue(chartTimeStep(60_000) < chartTimeStep(3_600_000))
        val v = ChartViewport()
        assertEquals(v, v.transform(2.0, Double.NaN, 0.0, 0.01))
    }

    @Test
    fun longViewShowsDatesAndZoomAcrossMidnightShowsDatesAndTimes() {
        val zone = ZoneId.of("Europe/Moscow")
        fun time(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
        val longView = chartTimeTicks(time("2026-11-23T11:00"), time("2026-11-26T06:00"), zone)
        assertEquals(listOf("24.11", "25.11", "26.11"), longView.map { it.label })
        val zoomed = chartTimeTicks(time("2026-11-24T23:25"), time("2026-11-25T01:10"), zone)
        assertEquals(listOf("24.11 23:30", "25.11 00:00", "25.11 00:30", "25.11 01:00"),
            zoomed.map { it.label })
    }

    @Test
    fun dateTicksStayAtLocalMidnightWhenTheOffsetChanges() {
        val zone = ZoneId.of("America/New_York")
        fun time(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
        val ticks = chartTimeTicks(time("2026-03-07T10:00"), time("2026-03-11T10:00"), zone)
        assertEquals(time("2026-03-08T00:00"), ticks.first().timeMs)
        assertEquals(time("2026-03-09T00:00"), ticks[1].timeMs)
        assertEquals(23 * 3_600_000L, ticks[1].timeMs - ticks.first().timeMs)
    }

    @Test
    fun cursorUsesNearbyReadingsButLeavesRecordingGapsEmpty() {
        val points = listOf(0L to 18.0, 301_000L to 18.5, 3_600_000L to 23.0)
        assertEquals(points[1], chartPointAt(points, 210_000L))
        assertNull(chartPointAt(points, 2_000_000L))
        assertNull(chartPointAt(points, -1L))
        assertEquals(points.last(), chartPointAt(points, 3_600_000L))
    }
}
