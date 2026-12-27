package com.vabugeode.app.astro

import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class SolarPositionTest {
    private val example = ZonedDateTime.parse("2003-10-17T19:30:30Z")

    @Test fun nrelSpaExampleAndOppositeShadow() {
        // Reda & Andreas, SPA report, appendix A.5 (NOAA here, without refraction).
        val sun = checkNotNull(SunCalc.positionAt(example, 39.742476, -105.1786))
        assertEquals(39.87, sun.elevation, 0.3)
        assertEquals(194, sun.azimuth)
        assertEquals(14, sun.shadow)
    }

    @Test fun sameInstantAcrossMidnightAndBothSidesOfDateLine() {
        val local = example.withZoneSameInstant(ZoneOffset.ofHours(12))
        val west = SunCalc.positionAt(example, -35.0, -180.0)!!
        val east = SunCalc.positionAt(local, -35.0, 180.0)!!
        assertEquals(west.azimuth, east.azimuth)
        assertEquals(west.elevation, east.elevation, 1e-9)
        assertEquals(west.elevation, SunCalc.altitudeAt(local, -35.0, -180.0), 1e-9)
    }

    @Test fun southernHemisphereNoonHasSoutherlyShadow() {
        val noon = ZonedDateTime.parse("2026-06-21T12:00:00Z")
        assertTrue(SunCalc.positionAt(noon, -35.0, 0.0)!!.shadow!! in 178..182)
        assertNull(SunCalc.positionAt(noon.plusHours(12), -35.0, 0.0)!!.shadow)
        assertNull(SunCalc.positionAt(noon, 23.4, 0.0)!!.shadow)
        assertNull(SunCalc.positionAt(noon, 90.0, 0.0)!!.shadow)
        assertNull(SunCalc.positionAt(noon, 0.0, 179.9)!!.shadow)
    }

    @Test fun suppressUnreliableBearings() {
        assertNull(SunCalc.positionAt(example, 91.0, 0.0))
        assertNull(SunCalc.positionAt(example, 55.0, Double.NaN))
        assertNull(SunCalc.SolarPosition(4.99, 100).shadow)
        assertNull(SunCalc.SolarPosition(80.01, 100).shadow)
        assertEquals(0, SunCalc.SolarPosition(36.0, 180).shadow)
    }
}
