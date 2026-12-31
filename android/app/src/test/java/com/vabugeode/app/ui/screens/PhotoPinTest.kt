package com.vabugeode.app.ui.screens

import org.junit.Assert.*
import org.junit.Test

class PhotoPinTest {
    private val a = "59/1,55/1,48000/1000"
    private val b = "120/1,7/1,24/1"
    private val zero = "0/1,0/1,0/1"

    @Test fun keepsTheHemisphereAndFractionalSeconds() {
        for (lat in listOf("N", "S")) for (lon in listOf("E", "W")) {
            val result = requireNotNull(photoCoordinates(a, lat, b, lon, "WGS-84", "A"))
            assertEquals(if (lat == "S") -59.93 else 59.93, result.first, 1e-10)
            assertEquals((if (lon == "W") -1 else 1) * (120 + 7.4/60), result.second, 1e-10)
        }
        assertEquals(90.0 to -180.0, photoCoordinates("90/1,0/1,0/1", "N", "180/1,0/1,0/1", "w"))
        assertEquals(0.0, requireNotNull(photoCoordinates(zero, "N", b, "W")).first, 0.0)
    }

    @Test fun rejectsRedactionBadMetadataAndInvalidPositions() {
        for (bad in listOf(null, "","1/1", "1/0,2/1,3/1", "-1/1,2/1,3/1", "91/1,0/1,0/1",
            "90/1,0/1,1/4294967295", "1/1,60/1,0/1", "1/1,0/1,120/2", "1/1,0/1,1/1,0/1",
            "4294967296/1,0/1,0/1", "1".repeat(200))) {
            assertNull(bad, photoCoordinates(bad, "N", b, "E"))
        }
        for (ref in listOf(null, "", "W", "South", "??")) {
            assertNull(photoCoordinates(a, ref, b, "E"))
        }
        assertNull(photoCoordinates(a, "N", b, null))
        assertNull(photoCoordinates(a, "N", b, "E", status = "V"))
        assertNull(photoCoordinates(a, "N", b, "E", datum = "Tokyo"))
        assertNull(photoCoordinates(zero, "S", zero, "E"))
        assertNull(photoCoordinates(zero, "N", "0/1,0/1,1/1000000", "E"))
    }
}
