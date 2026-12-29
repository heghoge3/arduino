package com.vabugeode.app.ui.screens

import androidx.compose.ui.geometry.Offset
import com.vabugeode.app.data.*
import org.junit.Assert.*
import org.junit.Test

class MapRulerTest {
    @Test fun onlyAnExplicitMeasurementHandlesTapsAndTheUndoStackIsBounded() {
        val ruler = MapRuler()
        ruler.tap(60.0, 30.0)
        assertTrue(ruler.points.isEmpty())
        ruler.start()
        ruler.tap(Double.NaN, 30.0)
        ruler.tap(90.0, 30.0)
        ruler.tap(60.0, Double.POSITIVE_INFINITY)
        ruler.tap(60.0, 30.0)
        ruler.tap(60.0, 30.0000001)
        assertEquals(1, ruler.points.size)
        ruler.tap(60.0, 30.01)
        ruler.tap(60.01, 30.01)
        assertEquals(1667.92, rulerMeters(ruler.points), .02)
        ruler.undo()
        assertEquals(555.97, rulerMeters(ruler.points), .02)
        repeat(300) { ruler.tap(60.0, 51.0 + it) }
        assertEquals(RULER_LIMIT, ruler.points.size)
        repeat(300) { ruler.undo() }
        assertTrue(ruler.points.isEmpty())
        ruler.tap(0.0, 360.0)
        assertEquals(RulerPoint(0.0, 0.0), ruler.points.single())
        ruler.close()
        assertFalse(ruler.active)
        assertTrue(ruler.points.isEmpty())
    }

    @Test fun shortSegmentsStayNearTheDateLineIncludingAnEndpointOnIt() {
        val a = RulerPoint(0.0, 179.99)
        val b = RulerPoint(0.0, -179.99)
        for (pair in listOf(listOf(a,b), listOf(b,a))) {
            assertEquals(2223.90, rulerMeters(pair), 0.02)
            val split = rulerSegments(pair)
            assertEquals(2, split.size)
            assertEquals(2, rulerLines(pair).features()!!.size)
            assertEquals(pair.first(), split.first().first)
            assertEquals(pair.last(), split.last().second)
            assertTrue(split.all { (p,q) -> kotlin.math.abs(q.lon - p.lon) < .011 })
        }
        val seam = rulerSegments(listOf(a.copy(lon = 180.0), b.copy(lat = 0.1, lon = -180.0)))
        assertEquals(1, seam.size)
        assertEquals(seam.single().first.lon, seam.single().second.lon, 0.0)
        assertTrue(rulerLines(emptyList()).features()!!.isEmpty())
    }

    @Test fun drawnCoordinatesMatchTapsAtDifferentWidthsAndInsets() {
        val random = kotlin.random.Random(444)
        val ruler = MapRuler().apply { start() }
        repeat(250) {
            val origin = random.nextDouble(-80.0, 80.0)
            val lon = random.nextDouble(-180.0, 180.0)
            val p = ReplayPoint(1, origin, lon)
            val q = ReplayPoint(2, origin + .2, lon + .2)
            val frame = PreviewFrame(listOf(p,q), 320 + it * 2, 570 + it, it, 82, 25f)
            frame.tap(frame.position(p), ruler)
            assertEquals(origin, ruler.points.single().lat, .000001)
            assertEquals(lon, ruler.points.single().lon, .000001)
            ruler.undo()
        }
        val tooSmall = PreviewFrame(listOf(ReplayPoint(0, 0.0, 0.0)), 10, 10, 0, 0, 45f)
        tooSmall.tap(Offset.Zero, ruler)
        assertTrue(ruler.points.isEmpty())
    }
}
