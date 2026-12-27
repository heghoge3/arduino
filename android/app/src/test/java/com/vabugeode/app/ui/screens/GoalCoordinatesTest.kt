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

    @Test fun copyPasteKeepsFirmwarePrecision() {
        for (value in listOf(0.0, -89.1234567, 0.0000001, -0.0000001, 90.0)) {
            val text = value.goalText()
            assertEquals(value to value, coordinatePair("$text, $text"))
        }
    }
}
