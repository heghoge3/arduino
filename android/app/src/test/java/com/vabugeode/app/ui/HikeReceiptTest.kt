package com.vabugeode.app.ui

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.screens.hikeReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HikeReceiptTest {
    private val hike = HikeSummary("private-device", 883922L, "Секретный адрес", 883922000, 883922000,
        14.2, -3.2, 10.5, 12, 2, 61, completedAtMs = 883922000 + 31500000L)
    private val empty = hike.copy(km = 0.0, completedAtMs = null, tempMin = Double.NaN, tempMax = Double.NaN)

    @Test fun totalsOnlyAndTrueEnd() {
        assertEquals("Поход · 14,2 км · 8 ч 45 мин\nТемпература −3,2…+10,5 °C", hikeReceipt(hike))
    }

    @Test fun indoorReadingsWithoutPositionDoNotClaimZeroDistance() {
        assertEquals("Поход · 1 д 1 ч 02 мин\nТемпература +19,1 °C",
            hikeReceipt(empty.copy(endMs = hike.startMs + 90120000, tempMin = 19.1, tempMax = 19.1)))
    }

    @Test fun missingOrInvalidValuesDoNotReplaceClipboard() {
        assertNull(hikeReceipt(empty))
        assertNull(hikeReceipt(hike.copy(km = Double.POSITIVE_INFINITY, completedAtMs = -1, tempMax = -12.0)))
        assertNull(hikeReceipt(empty.copy(km = -3.0, tempMin = 2.0)))
    }

    @Test fun shortHikeDoesNotRoundToZero() {
        assertEquals("Поход · 31 м · 50 с", hikeReceipt(empty.copy(km = .031, endMs = hike.startMs + 50000)))
        assertEquals("Поход · < 1 м", hikeReceipt(empty.copy(km = .0003)))
    }
}
