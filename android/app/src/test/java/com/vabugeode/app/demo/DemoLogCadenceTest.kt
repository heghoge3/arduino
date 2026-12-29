package com.vabugeode.app.demo

import com.vabugeode.app.protocol.Cmd
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DemoLogCadenceTest {
    @Test fun historyReportsCurrentModeAtFirmwareIntervalsEvenWithDebugOff() = runTest {
        val dev = DemoDevice(backgroundScope, autoStart = false)
        fun check(mode: EmulatorRestMode, debug: Boolean, seconds: Int) {
            dev.setRestMode(mode)
            dev.handle(Cmd.SetDebug(debug))
            val from = dev.logCount
            dev.restart(historyMin = 20, live = false)
            val messages = (from until dev.logCount).map { dev.logMsg(it) }
            val states = messages.filter { it.text.startsWith("ST ") }
            val weather = messages.filter { it.text.startsWith("ENV ") }
            val expected = (seconds..1200 step seconds).map(Int::toLong)
            assertEquals(expected, states.map { it.uptimeSec })
            assertEquals(expected, weather.map { it.uptimeSec })
            val gps = if (mode == EmulatorRestMode.REST) "gps=0" else "gps=1"
            assertTrue(states.all { gps in it.text && it.level == 2 })
            assertTrue(weather.all { it.level == 2 && "NaN" !in it.text })
        }
        check(EmulatorRestMode.WALK, true, 60)
        check(EmulatorRestMode.REST, true, 300)
        check(EmulatorRestMode.WALK, false, 600)
        check(EmulatorRestMode.REST, false, 600)
    }

    @Test fun extraMessagesDoNotChangeStepsOrGps() = runTest {
        fun device(debug: Boolean) = DemoDevice(backgroundScope, autoStart = false).apply {
            handle(Cmd.SetDebug(debug))
            restart(historyMin = 90, live = false)
        }
        val on = device(true)
        val off = device(false)
        assertTrue(on.logCount > off.logCount)
        assertEquals(on.pointCount, off.pointCount)
        for (index in 0 until on.pointCount) {
            val a = on.pointMsg(index)
            val b = off.pointMsg(index)
            assertEquals(a.steps, b.steps)
            assertEquals(a.lat, b.lat)
            assertEquals(a.lon, b.lon)
        }
    }
}
