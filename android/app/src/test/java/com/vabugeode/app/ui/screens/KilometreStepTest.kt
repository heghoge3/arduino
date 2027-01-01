package com.vabugeode.app.ui.screens

import org.junit.Assert.*
import org.junit.Test

class KilometreStepTest {
    @Test fun missingOrCorruptStatusCannotOfferAnActiveCounter() {
        for (invalid in listOf(null, Double.NaN, Double.POSITIVE_INFINITY, -0.1, 4_294_967.296)) {
            assertNull(nextKilometre(invalid))
        }
    }

    @Test fun theNextWholeKilometreIsAlwaysAheadUsingTheReportedMetres() {
        for (base in listOf(0L, 5000L, 153000L, 1024000L, 4294966000L)) {
            for (i in 0..999) {
                val m = base + i
                val step = requireNotNull(nextKilometre(m / 1000.0))
                assertEquals(m, step.metres)
                assertEquals(1000 - i, step.left)
                assertEquals(m + step.left, step.nextKm * 1000)
            }
        }
        assertEquals("0,001", nextKilometre(0.001)?.distance)
        assertEquals("5,999", nextKilometre(5.999)?.distance)
        assertEquals("6,000", nextKilometre(6.000)?.distance)
        assertEquals(705, nextKilometre(4_294_967.295)?.left)
    }
}
