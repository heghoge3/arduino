package com.vabugeode.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun displaysRoundedZeroWithoutSignOrDecimalPlaces() {
        for (value in listOf(0.0, -0.0, 0.04, -0.04)) {
            assertEquals("0", Fmt.num(value))
            assertEquals("0", Fmt.signed(value))
        }
        assertEquals("0", Fmt.num(-0.004, 2))
        assertEquals("0", Fmt.signed(-0.4, 0))
    }

    @Test
    fun keepsPrecisionAndSignOfNonzeroReadings() {
        assertEquals("-0,1", Fmt.num(-0.05))
        assertEquals("−0,1", Fmt.signed(-0.05))
        assertEquals("+0,1", Fmt.signed(0.05))
        assertEquals("1,20", Fmt.num(1.2, 2))
        assertEquals("—", Fmt.signed(Double.NaN))
    }
}
