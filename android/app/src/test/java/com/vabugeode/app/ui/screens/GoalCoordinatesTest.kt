package com.vabugeode.app.ui.screens

import org.junit.Assert.*
import org.junit.Test

class GoalCoordinatesTest {
    @Test fun pastesCommonCoordinatePairsAndLeavesSingleDecimalCommasAlone() {
        for (pair in listOf("59.2, 30.1", "59.2,30.1", "59,2 30,1", "59,2; 30,1", "+59.2\n30.1", "59,2, 30,1")) {
            assertEquals(59.2 to 30.1, coordinatePair(pair))
        }
        assertEquals(-90.0 to 180.0, coordinatePair("−90, +180"))
        assertEquals(59.93, coordinate("59,93", 90))
        listOf("59,93", "59,93,30,01", "91 0", "0 -181", "0 0 0", "NaN 1", "0x1p0 1", "1e2;2").forEach {
            assertNull(it, coordinatePair(it))
        }
    }

    @Test fun readsPrintedCoordinatesAndTheGadgetDisplayInBothHemispheres() {
        for (pair in listOf(
            "S  59°55' 48.0\"  W 120°07' 24.4\"",
            "59° 55′ 48,0″ S; 120°7′24.4″ W", "s59°55'48\"\nw120°7'24.4\""
        )) {
            val (lat, lon) = requireNotNull(coordinatePair(pair))
            assertEquals(-59.93, lat, 0.0000001)
            assertEquals(-120.1234444444, lon, 0.0000001)
        }
        assertEquals(90.0 to 180.0, coordinatePair("90°0′0″N, 180°00′00″E"))
        assertEquals(0.0 to 0.0, coordinatePair("N0°00′00″ E0°00′00″"))
    }

    @Test fun rejectsAmbiguousPointsAndInvalidAngularUnits() {
        listOf("N90°0′0.1″ E80°0′0″", "S10°60′0″ E80°0′0″", "N10°0′60″ E80°0′0″",
            "10°0′0″ 80°0′0″", "W10°0′0″ N80°0′0″", "N-10°0′0″ E80°0′0″",
            "N10°0′0″ E180°1′0″", "N10°0′0″ E80°0′0″ + 1", "N59°55′48″ S30°0′0″"
        ).forEach { assertNull(it, coordinatePair(it)) }
    }

    @Test fun readsDecimalMinutesIncludingCarriedBoundaries() {
        for (text in listOf("S 59° 55.800' W 120° 07.407'", "59°55,800′S; 120°7,407′W", "s59°55.8′\nw120°7.407′")) {
            val (lat, lon) = requireNotNull(coordinatePair(text))
            assertEquals(-59.93, lat, 1e-9)
            assertEquals(-120.12345, lon, 1e-9)
        }
        assertEquals(0.0 to 180.0, coordinatePair("N0°00.000′ E180°00.000′"))
        assertEquals(-90.0 to -180.0, coordinatePair("S90°0′ W180°0′"))
    }

    @Test fun neverGuessMissingUnitsOrMixedMinutePairs() {
        for (text in listOf("N90°0.001′ W0°00′", "N0°0′ W180°00.001′", "N00°60.0′ E21°10′",
            "N0°0′ W0°0′1″", "0°0′ 0°0′", "N1°1.2 E1°2.3", "N1°0′ E-12°0′", "N0°0′ E1°0′ + 100")) {
            assertNull(text, coordinatePair(text))
        }
    }

    @Test fun noNetworkAndNoImplicitTextOrAltitudeFromGeoLinks() {
        assertEquals(59.93 to 30.31, coordinatePair("geo:59.93,30.31?z=16"))
        assertEquals(-50.0 to -180.0, coordinatePair("GEO:-50,-180"))
        listOf("geo:0,0?q=59.1,31.1", "geo:59.1,30.2,100", "geo:91.0,28.0",
            "geo:1,2;crs=other", "https://example.com/geo:1,2", "geo:1,2?z=15&x=0"
        ).forEach { assertNull(it, coordinatePair(it)) }
    }

    @Test fun copyPasteKeepsFirmwarePrecision() {
        for (value in listOf(0.0, -89.1234567, 0.0000001, -0.0000001, 90.0)) {
            val text = value.goalText()
            assertEquals(value to value, coordinatePair("$text, $text"))
        }
    }
}
