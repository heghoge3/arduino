package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

class ReplayGradientCostTest {
    private class Counted(private val data: List<ReplayPoint>) : AbstractList<ReplayPoint>(), RandomAccess {
        var reads = 0L
        override val size get() = data.size
        override fun get(index: Int): ReplayPoint = data[index].also { reads++ }
    }

    private fun samples(n: Int) = List(n) { i ->
        val lat = 56.0 + (i % 40) * .00002
        val lon = (179.93 + i * .00001 + 180) % 360 - 180
        ReplayPoint(i * 1000L, lat, lon, (i % 23) * .5)
    }

    // Full reference calculation, intentionally independent of the cached curve.
    private fun expected(points: List<ReplayPoint>): List<Pair<Double, Double>> {
        val lengths = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val dx = Math.toRadians(longitudeDelta(a.lon, b.lon))
            lengths[i] = lengths[i - 1] + hypot(dx, mercatorY(b.lat) - mercatorY(a.lat))
        }
        val total = lengths.last()
        if (total <= 0) return listOf(0.0 to points.first().speedKmh, 1.0 to points.last().speedKmh)
        val intervals = min(256, points.lastIndex)
        return (0..intervals).associate {
            val index = (it * points.lastIndex.toLong() / intervals).toInt()
            lengths[index] / total to points[index].speedKmh
        }.toList()
    }

    @Test fun changingTheCursorKeepsIdenticalPositionsAndSpeedColors() {
        val random = Random(87)
        val samples = samples(1200)
        val slow = samples.mapIndexed { i, p -> if (i % 5 == 0) p else p.copy(
            lat = samples[i - i % 5].lat, lon = samples[i - i % 5].lon) }
        val crossing = samples.mapIndexed { i, p -> p.copy(
            lat = 80.0 + i * .000002, lon = if (i % 2 == 0) 179.99 else -179.99) }
        for (points in listOf(samples, slow, crossing, samples.map { it.copy(lat = 42.0, lon = 4.0) })) {
            val line = ReplayLine(points, PositionSource.GPS)
            assertNull(line.until(0))
            assertSame(line, line.until(points.last().tsMs))
            assertEquals(expected(points), line.gradientStops())
            repeat(48) {
                val count = random.nextInt(2, points.size)
                val tail = if (it % 2 == 0) 0L else random.nextLong(1, 1000)
                val t = points[count - 1].tsMs + tail
                val prefix = points.take(count).toMutableList()
                if (tail > 0) prefix += points[count - 1].interpolate(points[count], tail / 1000.0).copy(tsMs = t)
                val cut = requireNotNull(line.until(t))
                assertEquals(prefix, cut.points)
                assertEquals(expected(prefix), cut.gradientStops())
                val earlier = requireNotNull(cut.until(t / 2))
                assertEquals(expected(earlier.points), earlier.gradientStops())
            }
        }
    }

    @Test fun repeatedScrubbingAvoidsCopyingAndReprojectingTheWholePrefix() {
        val data = Counted(samples(16_384))
        val line = ReplayLine(data, PositionSource.GPS)
        repeat(120) {
            val time = 10_000_000L + it * 37_000L + if (it % 2 == 0) 123 else 0
            val frame = requireNotNull(line.until(time))
            assertEquals(time, frame.points.last().tsMs)
            assertEquals(257, frame.gradientStops().size)
        }
        assertTrue("Source reads for 120 gradient frames: ${data.reads}", data.reads < 75_000)
    }

    @Test fun onlyDrawingThePrefixDoesNotRequireAGradientIndex() {
        val data = Counted(samples(65_537))
        val line = ReplayLine(data, PositionSource.PDR)
        val view = requireNotNull(line.until(65_535_123))
        assertEquals(65_537, view.points.size)
        assertEquals(65_535_123L, view.points.last().tsMs)
        assertTrue("Reads to obtain one interpolated endpoint: ${data.reads}", data.reads < 32)
    }
}
