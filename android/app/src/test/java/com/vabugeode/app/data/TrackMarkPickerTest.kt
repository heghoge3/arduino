package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test

class TrackMarkPickerTest {
    private val a = TrackPoint(100_000, 61.0, 30.0, null, 9, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 1.0, 80, 0, 0.0, PositionSource.GPS, null)
    private val b = a.copy(tsUtcMs = 130_000, lat = 61.0002)
    private val middle = a.copy(tsUtcMs = 115_000, lat = 61.0001)

    @Test fun neverSeekThroughRejectedRows() {
        for (invalid in listOf(
            middle.copy(hdop = 5.1), middle.copy(hdop = Double.NaN), middle.copy(sats = 3),
            middle.copy(src = PositionSource.PDR), middle.copy(src = PositionSource.START),
            middle.copy(measurementGap = true), middle.copy(uncertain = true),
            middle.copy(spoof = true), middle.copy(lat = 0.0, lon = 0.0),
        )) {
            val picker = TrackMarkPicker(listOf(a, invalid, b))
            assertEquals(listOf(a,b), picker.fixes)
            assertNull(picker.indexAt(110_000))
            assertNull(picker.indexAt(115_000))
            assertNull(picker.indexAt(121_000))
            assertEquals(1, picker.indexAt(b.tsUtcMs))
        }
    }

    @Test fun backwardsTimeAndRepeatedSamples() {
        val corrected = TrackMarkPicker(listOf(a, b, middle, b))
        assertEquals(listOf(a, middle), corrected.fixes)
        assertFalse(corrected.canSeek)
        assertNull(corrected.indexAt(middle.tsUtcMs))
        val repeated = TrackMarkPicker(listOf(a, middle, middle.copy(lat = 60.0), b))
        assertEquals(listOf(a, b), repeated.fixes)
        assertNull(repeated.indexAt(middle.tsUtcMs))
        assertFalse(TrackMarkPicker(emptyList()).canSeek)
        assertFalse(TrackMarkPicker(listOf(b)).canSeek)
    }

    @Test fun freezeOriginalListAndRespectTimeBoundaries() {
        val source = mutableListOf(a,b)
        val picker = TrackMarkPicker(source)
        source[0] = middle
        source.clear()
        assertTrue(picker.canSeek)
        assertEquals(listOf(a,b), picker.fixes)
        for (time in 99_999L..130_001L) {
            val expected = when (time) {
                99_999L, 130_001L -> null
                in a.tsUtcMs..115_000L -> 0
                else -> 1
            }
            assertEquals(expected, picker.indexAt(time))
        }
        assertNull(TrackMarkPicker(listOf(a, b.copy(lon = 33.0))).indexAt(115_000))
        assertNull(TrackMarkPicker(listOf(a, b.copy(tsUtcMs = 130_001))).indexAt(115_000))
    }
}
