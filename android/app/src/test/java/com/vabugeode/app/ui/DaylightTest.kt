package com.vabugeode.app.ui

import com.vabugeode.app.data.HikePace
import com.vabugeode.app.ui.screens.lightDistanceKm
import org.junit.Assert.*
import org.junit.Test

class DaylightTest {
    @Test fun reserveAndMovement() {
        val pace = HikePace(1000.0, 900)
        assertEquals(2.0, lightDistanceKm(3_600_000, 30, pace)!!, 0.001)
        assertEquals(0.0, lightDistanceKm(60_000, 15, pace)!!, 0.001)
        assertNull(lightDistanceKm(0, 15, pace))
        assertNull(lightDistanceKm(3_600_000, 30, pace.copy(distanceMeters = 35.0)))
        assertNull(lightDistanceKm(3_600_000, 30, pace.copy(secondsPerKm = 0)))
    }
}
