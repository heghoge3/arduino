package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class AltitudeReferenceTest {
    private fun sample(minute: Int, pressure: Double, relative: Double?) = TrackPoint(
        minute * 60_000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, pressure, 0.0, 4.0, 0.0, 80, 100, 0.0, PositionSource.NONE, null,
        relativeAltitudeM = relative,
    )

    @Test fun changingBetweenCorrectedAndRawPressureDoesNotCreateAnAscentAndADescent() {
        val track = listOf(
            sample(0, 1000.0, 0.0), sample(1, 998.0, 0.0), sample(2, 996.0, null),
            sample(3, 996.0, null), sample(4, 994.0, 0.0),
        )
        for (history in listOf(true, false)) {
            val result = reviewAltitude(track, 0, 240_000, includeSamples = history)
            assertEquals(0.0, result.ascentM!!, .001)
            assertEquals(0.0, result.descentM!!, .001)
            assertNull(result.longestClimb)
            assertNull(result.longestDescent)
            if (history) {
                assertEquals(5, result.samples.size)
                assertEquals(setOf(120_000L, 240_000L), result.breaks)
            }
        }
    }

    @Test fun compatibleSegmentsKeepTheirOwnMeasuredGainsAndDrops() {
        val track = listOf(
            sample(0, 1000.0, 0.0), sample(1, 998.0, 5.0), sample(2, 996.0, null),
            sample(3, 995.0, null), sample(4, 994.0, 6.0), sample(5, 994.0, -4.0),
        )
        val result = reviewAltitude(track, 0, 300_000)
        val rawGain = altitudeFromStart(995.0, 1000.0) - altitudeFromStart(996.0, 1000.0)
        assertEquals(5.0 + rawGain, result.ascentM!!, .001)
        assertEquals(10.0, result.descentM!!, .001)
        assertEquals(60_000L, result.longestDescent?.durationMs)
    }

    @Test fun imprintDoesNotInterpolateAcrossAChangeOfReference() {
        val track = listOf(sample(0, 1000.0, 0.0), sample(1, 996.0, null))
        val sector = hikeImprint(track, 0, emptyList(), 0.0)!!.sectors.single()
        assertNull(sector.elevation)
        assertEquals(20.0, sector.temperature!!, 0.0)
        assertEquals(60_000L, sector.observedMs)
    }

    @Test fun doNotExplainAChangeOfSourceAsAnAltitudeTrend() {
        val mixed = (0..60).map { sample(it, 1000.0 - it * .1, if (it < 30) 0.0 else null) }
        fun trend(track: List<TrackPoint>) = chartInsight("ALTITUDE", track) { it.hikeAltitude(1000.0) }
        assertNull(trend(mixed))
        assertNotNull(trend(mixed.map { it.copy(relativeAltitudeM = null) }))
        assertNotNull(trend(mixed.map { it.copy(relativeAltitudeM = 0.0) }))
    }
}
