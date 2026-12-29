package com.vabugeode.app.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test

class SatelliteLayoutTest {
    @Test fun everyIdentifierFitsBelowItsBarOnNarrowAndScaledScreens() {
        for (dp in listOf(202, 240, 256, 320, 340, 480))
            for (density in listOf(1f, 1.5f, 2f, 2.75f, 4f))
                for (length in 1..3)
                    for (scale in listOf(1f, 1.3f, 1.7f, 2f))
                        for (count in 1..24) {
                            val width = (dp * density).toInt()
                            val label = kotlin.math.ceil(length * 6f * density * scale).toInt()
                            val slots = satelliteSlots(width, count, label, density)
                            val rows = satelliteLabelRows(width, slots, label, density)
                            assertTrue(rows in 1..2)
                            val inner = width - 6 * density
                            val gap = minOf(3 * density, inner / slots * .35f)
                            val edge = maxOf(label.toFloat(), (inner - gap * (slots - 1)) / slots)
                            val pitch = (inner - edge) / (slots - 1)
                            assertTrue(pitch > gap)
                            assertTrue(pitch * rows >= label + 1.99f * density)
                            val last = edge / 2 + pitch * (slots - 1)
                            assertTrue(last + label / 2f <= inner + .01f)
                        }
    }
}
