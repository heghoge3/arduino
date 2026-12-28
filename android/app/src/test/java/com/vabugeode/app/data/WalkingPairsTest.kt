package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class WalkingPairsTest {
    @Test fun calibrationIsPerHundredMetresAndRoundingIsDoneOnce() {
        assertEquals(325, walkingPairs(500.38, 65))
        assertEquals(330, walkingPairs(500.38, 66))
        assertEquals(33, walkingPairs(50.0, 65))
        assertEquals(1, walkingPairs(1.0, 35))
        assertEquals(120, walkingPairs(100.0, 120))
    }
    @Test fun invalidLengthAndRateDoNotBecomeAPace() {
        for (d in listOf(-1.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.MAX_VALUE)) {
            assertNull(walkingPairs(d, 65))
        }
        for (rate in listOf(-1, 0, 34, 121)) assertNull(walkingPairs(500.0, rate))
    }
}
