package com.vabugeode.app.ui

import com.vabugeode.app.ui.components.solarMarkerCenter
import org.junit.Assert.*
import org.junit.Test

class SolarMarkerCenterTest {
    @Test fun ordinaryMarkersDoNotMove() {
        assertEquals(70f, solarMarkerCenter(70f, 20f, 120f, 200f, 36f), 0f)
        assertEquals(70f, solarMarkerCenter(70f, null, null, 200f, 36f), 0f)
    }

    @Test fun nearEventsBothFitAtTheEdgesAndAtEveryZoom() {
        for (width in listOf(160f, 320f, 480f, 900f)) {
            for (slot in listOf(18f, 32f, 48f, 72f)) {
                for (delta in listOf(0.1f, 1f, 4f, 10f, slot - 1f)) {
                    for (left in listOf(0f, 3f, width / 2, width - delta)) {
                        val right = left + delta
                        val a = solarMarkerCenter(left, null, right, width, slot)
                        val b = solarMarkerCenter(right, left, null, width, slot)
                        assertTrue(a >= slot / 2)
                        assertTrue(b <= width - slot / 2)
                        assertEquals(slot, b - a, 0.001f)
                    }
                }
            }
        }
    }

    @Test fun firstPairStaysOffTheYAxisLabel() {
        val a = solarMarkerCenter(42f, null, 46f, 320f, 22f, 42f)
        val b = solarMarkerCenter(46f, 42f, null, 320f, 22f, 42f)
        assertTrue(a >= 42f)
        assertEquals(22f, b - a, 0.001f)
    }

    @Test fun veryNarrowSpaceUsesOriginalCollisionGuard() {
        assertEquals(64f, solarMarkerCenter(64f, 58f, null, 80f, 46f), 0f)
        assertEquals(64f, solarMarkerCenter(64f, 58f, 68f, 160f, 46f), 0f)
    }
}
