package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class BearingPointTest {
    private val origin = HikeGoal(42, 0.0, 179.999, GoalIcon.CIRCLE, true, "Исходная")
    @Test fun acrossTheDatelineAndOverThePole() {
        val east = origin.pointAt(90, 1000)!!
        assertEquals(0.0, east.first, 1e-9)
        assertEquals(-179.9920068, east.second, 1e-7)
        val polar = origin.copy(lat = 89.999, lon = 10.0).pointAt(0, 1000)!!
        assertEquals(89.9920068, polar.first, 1e-7)
        assertEquals(-170.0, polar.second, 1e-8)
    }
    @Test fun roundTripsToTheKnownInitialBearingInBothHemispheres() {
        for (lat in listOf(-89.9, -30.0, 0.0, 45.0, 89.9)) {
            val from = origin.copy(lat = lat, lon = -91.1)
            for (heading in 0..360 step 15) {
                val projected = from.pointAt(heading, 99_999)!!
                val check = directionBetween(from.lat, from.lon, projected.first, projected.second)!!
                assertEquals(99_999.0, check.metres, 1e-6)
                assertEquals(heading % 360, check.trueBearing)
            }
        }
    }
    @Test fun neverSilentlyClampsTheNumbers() {
        assertEquals(origin.pointAt(0, 10), origin.pointAt(360, 10))
        assertNull(origin.pointAt(-1, 1))
        assertNull(origin.pointAt(361, 1))
        assertNull(origin.pointAt(10, 0))
        assertNull(origin.pointAt(10, 100000))
        assertNull(origin.copy(lat = 90.0).pointAt(10, 100))
        assertNull(origin.copy(lon = Double.NaN).pointAt(10, 100))
    }
}
