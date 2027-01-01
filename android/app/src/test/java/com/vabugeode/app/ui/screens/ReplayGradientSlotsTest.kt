package com.vabugeode.app.ui.screens

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReplayGradientSlotsTest {
    @Test fun changingTheNumberOfFragmentsNeverShowsAnOldTrackOrReinstallsALayer() {
        val installed = mutableSetOf<Int>()
        val visible = mutableSetOf<Int>()
        val slots = ReplayGradientSlots()
        val random = Random(107)
        val counts = (0..64).toList() + (64 downTo 0).toList() + List(500) { random.nextInt(65) }
        for (size in counts) {
            slots.sync(size, install = { assertTrue(installed.add(it)) }, hide = { assertTrue(visible.remove(it)) })
            for (slot in 0 until size) {
                assertTrue(slot in installed)
                visible.add(slot)
            }
            assertEquals((0 until size).toSet(), visible)
        }
        assertEquals(64, installed.size)
    }

    @Test fun replacingTheBasemapCreatesFreshSlotsEvenAtTheSameCount() {
        repeat(2) {
            val installed = mutableListOf<Int>()
            val slots = ReplayGradientSlots()
            repeat(50) { slots.sync(4, { installed += it }, { error("still active") }) }
            assertEquals(listOf(0, 1, 2, 3), installed)
        }
    }
}
