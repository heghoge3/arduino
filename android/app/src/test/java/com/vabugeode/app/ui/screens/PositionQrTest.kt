package com.vabugeode.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PositionQrTest {
    @Test fun onlyFiniteValidPointsThatSurviveRoundingAreOffered() {
        for ((lat, lon) in listOf(
            0.0 to -0.0, -0.00000004 to 0.00000004, 90.01 to 0.0, 0.0 to -180.01,
            Double.NaN to 1.0, 1.0 to Double.POSITIVE_INFINITY
        )) assertNull(PositionQr.at(lat, lon))
    }

    @Test fun plainGeoTextRoundTripsThroughManualEntry() {
        for ((lat, lon) in listOf(
            -90.0 to -180.0, 90.0 to 180.0, 0.0 to -1.0, -1.0 to 0.0,
            60.1510643 to 30.5262899, -0.0000001 to -0.0000001
        )) {
            val qr = requireNotNull(PositionQr.at(lat, lon))
            assertEquals(lat to lon, coordinatePair(qr.uri))
        }
        assertEquals("geo:0.0000000,1.1234568", PositionQr.at(-0.0, 1.12345678)?.uri)
    }

    @Test fun matrixMatchesAnIndependentlyDecodedSample() {
        val qr = requireNotNull(PositionQr.at(60.1510643, 30.5262899))
        val grid = buildString {
            repeat(PositionQr.SIZE) { y ->
                repeat(PositionQr.SIZE) { x -> append(if (qr[x, y]) '1' else '0') }
            }
        }
        assertEquals(841, grid.length)
        assertEquals(568258010, grid.hashCode())
    }
}
