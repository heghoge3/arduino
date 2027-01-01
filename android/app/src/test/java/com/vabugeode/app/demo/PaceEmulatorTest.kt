package com.vabugeode.app.demo

import com.vabugeode.app.data.paceTrace
import com.vabugeode.app.data.toTrackPoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PaceEmulatorTest {
    @Test fun normalSpeed() = checkStops(1)
    @Test fun accelerated() = checkStops(30)
    @Test fun fastForward() = checkStops(120)

    private fun checkStops(speed: Int) = runTest {
        val device = DemoDevice(backgroundScope, autoStart = false)
        device.speed.value = speed
        device.restart(historyMin = 44, live = true)
        advanceTimeBy(85 * 60_000L / speed)
        runCurrent()
        val track = device.recorded().first.map { it.toTrackPoint() }
        val start = device.hikeStartUtcSec * 1000
        val trace = paceTrace(track, .75)
        val rows = trace.samples.map { ((it.first - start) / 1000).toInt() to it.second }
        for (min in listOf(45, 60, 110, 125)) {
            assertEquals(1, track.count { it.tsUtcMs == start + min * 60_000L })
        }
        assertEquals(3, trace.starts.size)
        assertTrue(rows.none { it.first in 2701..3600 || it.first in 6601..7500 })
        assertTrue(rows.all { it.second in 650.0..1050.0 })
    }
}
