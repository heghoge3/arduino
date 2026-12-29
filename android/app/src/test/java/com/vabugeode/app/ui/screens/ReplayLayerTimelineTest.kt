package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.HikeStop
import com.vabugeode.app.data.ReplayLine
import com.vabugeode.app.data.ReplayPoint
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReplayLayerTimelineTest {
    private val point = TrackPoint(
        0, 51.0, 1.0, null, 8, 1.0, 4.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, 0, 0.0, PositionSource.GPS, null,
    )

    private fun line(start: Long, end: Long, source: PositionSource = PositionSource.GPS) =
        ReplayLine(listOf(ReplayPoint(start, 51.0, 1.0), ReplayPoint(end, 51.1, 1.2)), source)

    @Test fun matchesFullRedrawAtCutsOnReverseAndRandomSeeksIncludingOverflowAndDuplicateTimes() {
        val lines = List(77) { i -> line(i * 1000L, i * 1000L + 700, PositionSource.GPS) } +
            line(800, 900, PositionSource.NONE)
        val route = HikeReplay(lines, listOf(HikeStop(700, 800, point), HikeStop(10_000, 10_100, point)))
        val marks = listOf(70_000L, 500L, 500L, 0L).mapIndexed { i, t -> Mark(i, t, MarkType.MARK, "", 51.0, 1.0) }
        val timeline = ReplayLayerTimeline(route, marks)
        val extras = lines.filterIndexed { i, _ -> i !in route.gradientIndices }
        val random = Random(727)
        val boundaries = listOf(-1L, 0L, 500L, 700L, 800L, 900L, 10_000L, 64_000L, 76_700L)
            .flatMap { listOf(it - 1, it, it + 1) }
        val seeks = boundaries + boundaries.reversed() + List(1024) { random.nextLong(-1L, 77_001L) } +
            listOf(Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE)
        fun pins(t: Long) = listOf(0L, 700L, 10_000L, 76_700L).filter { it <= t }
        assertEquals(ReplayChanges.ALL, timeline.changes(null, 0))
        for ((a, b) in seeks.zipWithNext()) {
            val result = timeline.changes(a, b)
            assertEquals(extras.map { it.until(a) } != extras.map { it.until(b) }, result.overflow)
            assertEquals(pins(a) != pins(b), result.pins)
            assertEquals(marks.filter { it.tsUtcMs <= a } != marks.filter { it.tsUtcMs <= b }, result.marks)
        }
    }

    @Test fun overnightStopHasNoRepeatedGeometryOrPinUploads() {
        val hour = 3_600_000L
        val route = HikeReplay(listOf(line(0, hour), line(8*hour, 9*hour),
            line(10_000, 20_000, PositionSource.NONE)), listOf(HikeStop(hour, 8*hour, point)))
        val timeline = ReplayLayerTimeline(route, listOf(Mark(2, 0L, MarkType.MARK, "", 51.0, 1.0)))
        val frames = (hour..8*hour step 19_200L).toList()
        assertTrue(frames.zipWithNext().all { (a,b) -> timeline.changes(a,b) == ReplayChanges.NONE })
        println("Replay frames at camp = ${frames.size}, auxiliary sources = ${frames.size * 3} -> 3")
        assertEquals(ReplayChanges.ALL, timeline.changes(null, Long.MAX_VALUE))
    }
}
