package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.screens.ImprintArt
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class HikeImprintTest {
    private val start = 1_750_075_200_000L
    private val point = TrackPoint(
        start, 51.0, 0.0, null, 8, 1.0, 4.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, 0, 0.0, PositionSource.GPS, null,
    )

    internal fun walk(kind: Int): List<TrackPoint> {
        var steps = 0
        var distance = 0.0
        return List(181) { i ->
            val t = i / 180.0
            val rest = when (kind) {
                1 -> i in 58..88
                2 -> i in 25..49 || i in 125..130
                3 -> i in 80..84
                4 -> i in 28..46 || i in 61..66 || i in 100..130
                else -> false
            }
            if (i > 0 && !rest) {
                steps += (91 + 22 * sin(t * kind * 12)).toInt()
                distance += 1.0 / 180
            }
            val a = distance * Math.PI * 2
            val (east, north) = when (kind) {
                1 -> sin(2 * a) * .32 to distance
                2 -> distance to cos(a) * .15
                3 -> sin(a) * .35 to cos(a) * .28
                4 -> sin(a * 2) * .25 to cos(a * 3) * .26
                5 -> distance + .06 * sin(4 * a) to distance
                else -> .06 * cos(a) to distance
            }
            val h = when (kind) {
                1 -> 265 * sin(PI * distance) + 32 * sin(a * 6)
                2 -> 43 * cos(2 * a) - 70 * sin(a * 2.8)
                3 -> 120 * sin(3 * a) + 40 * sin(a * 7)
                4 -> 60 * cos(4 * a)
                5 -> distance * 140
                else -> 2.5 * sin(a)
            }
            val temp = listOf(-14.0, 1.0, 22.0, 10.0, 15.0, 31.0)[kind] + 4 * sin(t * 5) - .037 * h
            point.copy(
                tsUtcMs = start + i * 60_000L + listOf(0, -6, 6, 2, 10, 4)[kind] * 3_600_000L,
                lon = .15 * east, lat = 51.0 + .09 * north, steps = steps,
                relativeAltitudeM = h, tempRaw = temp, speedKmh = if (rest) 0.0 else 4.0,
            )
        }
    }

    internal fun print(track: List<TrackPoint>) =
        requireNotNull(summarize("sample", track.first().tsUtcMs / 1000, null, track, emptyList()).imprint)

    @Test fun noPrintForAnEmptyTrackAnIsolatedPointOrOnlyMissingTime() {
        assertNull(hikeImprint(emptyList(), start, emptyList(), 0.0))
        assertNull(hikeImprint(listOf(point), start, emptyList(), 0.0))
        assertNull(hikeImprint(listOf(point, point.copy(tsUtcMs = start + 360000)), start, emptyList(), 0.0))
        assertNull(hikeImprint(listOf(point, point.copy(tsUtcMs = start + 60000, measurementGap = true)), start, emptyList(), 0.0))
    }

    @Test fun gpsPrintPortableAcrossImportRenameAndStrideAndSensitiveToTheOrderOfEvents() {
        val track = walk(1)
        val a = print(track)
        val b = summarize("restored:sample", track.first().tsUtcMs / 1000, "Другое имя", track, emptyList(), 1.1).imprint!!
        assertEquals(a, b)
        assertArrayEquals(ImprintArt(a).pixels, ImprintArt(b).pixels)
        val cold = track.mapIndexed { i, p -> p.copy(tempRaw = if (i in 10..25) -20.0 else p.tempRaw) }
        val high = track.mapIndexed { i, p -> p.copy(relativeAltitudeM = if (i in 70..100) 290.0 else p.relativeAltitudeM) }
        val dusk = track.map { it.copy(tsUtcMs = it.tsUtcMs + 12 * 3_600_000) }
        val cadence = track.map { it.copy(steps = it.steps / 2) }
        for (different in listOf(cold, high, dusk, cadence)) {
            assertFalse(ImprintArt(a).pixels.contentEquals(ImprintArt(print(different)).pixels))
        }
    }

    @Test fun sectorsConserveTimeAndStepsWithBreaksAndDoNotInventAPosition() {
        val track = walk(2).mapIndexed { i, p ->
            p.copy(src = PositionSource.NONE, measurementGap = i in 61..80,
                lat = Double.NaN, lon = Double.NaN, pressureHpa = Double.NaN, relativeAltitudeM = null,
                tempRaw = Double.NaN)
        }
        val result = print(track)
        assertTrue(result.path.isEmpty())
        assertTrue(result.sectors.all { it.light == null && it.temperature == null && it.elevation == null })
        assertEquals(160 * 60_000L, result.sectors.sumOf { it.observedMs })
        assertEquals(31 * 60_000L, result.sectors.sumOf { it.restingMs })
        assertEquals(129 * 60_000L, result.sectors.sumOf { it.movingMs })
        assertEquals((track.last().steps - track[80].steps + track[60].steps).toDouble(),
            result.sectors.sumOf { it.steps }, .0001)
        assertTrue(result.sectors.any { it.observedMs == 0L })
        assertTrue(ImprintArt(result).pixels.any { it != 0 })
    }

    @Test fun distanceGrowsRingsWhileLightAndWeatherKeepTheSameRouteRecognizable() {
        val track = walk(1)
        val morning = print(track)
        val evening = print(track.map { it.copy(tempRaw = it.tempRaw + 24, tsUtcMs = it.tsUtcMs + 13 * 3_600_000L) })
        assertEquals(morning.path, evening.path)
        assertEquals(morning.rings, evening.rings)
        val a = ImprintArt(morning).pixels
        val b = ImprintArt(evening).pixels
        assertTrue(a.indices.count { a[it] != b[it] } > a.size / 5)
        val lengths = listOf(.5, 1.0, 3.0, 5.0, 8.0, 12.0, 17.0, 24.0, 35.0, 50.0, 75.0, 110.0, 165.0)
        assertEquals((2..14).toList(), lengths.map { morning.copy(km = it).rings })
    }

    @Test fun pathComesFirstThenTheRingsGrowClockwise() {
        val art = ImprintArt(print(walk(0)))
        val frame = IntArray(art.pixels.size)
        val center = art.side / 2
        fun filled(dx: Int, dy: Int) = (center / 4..center).count { r ->
            frame[(center + dy * r) * art.side + center + dx * r] != 0
        }
        art.expose(.2f, frame)
        assertTrue(art.trailTip(.2f) >= 0)
        assertTrue(frame.any { it != 0 })
        assertEquals(0, filled(1, 0) + filled(-1, 0))
        art.expose(.43f, frame)
        val firstRings = filled(1, 0)
        assertTrue(firstRings > 0)
        assertEquals(0, filled(-1, 0))
        art.expose(.89f, frame)
        assertTrue(filled(1, 0) > firstRings)
        assertTrue(filled(-1, 0) > 0)
    }

    @Test fun finalFrameIsTheStaticPrintAtBothSizes() {
        for (k in 0..5) for (small in listOf(true, false)) {
            val art = ImprintArt(print(walk(k)), small)
            val frame = IntArray(art.pixels.size)
            art.expose(0f, frame)
            assertTrue(frame.all { it == 0 })
            art.expose(.6f, frame)
            assertTrue(frame.count { it != 0 } in 1 until art.pixels.count { it != 0 })
            art.expose(1f, frame)
            assertArrayEquals(art.pixels, frame)
        }
    }
}
