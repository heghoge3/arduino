package com.vabugeode.app.data

import android.location.Location
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkLocationTest {
    @Test fun onlyNewPreciseGpsCanBecomeAMark() {
        val point = Location("gps").apply {
            latitude = 59.9
            longitude = 30.3
            accuracy = 8f
            elapsedRealtimeNanos = 100L
        }
        assertTrue(point.usableMark(80, 200))
        assertFalse(point.usableMark(101, 200))
        assertFalse(point.usableMark(0, 99))
        assertFalse(point.usableMark(0, 16_000_000_000L))
        point.accuracy = 26f
        assertFalse(point.usableMark(80, 200))
        point.accuracy = 8f
        point.provider = "network"
        assertFalse(point.usableMark(80, 200))
        point.provider = "gps"
        point.latitude = 0.0
        point.longitude = 0.0
        assertFalse(point.usableMark(80, 200))
    }
}
