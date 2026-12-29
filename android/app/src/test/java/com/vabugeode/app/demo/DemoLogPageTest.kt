package com.vabugeode.app.demo

import com.vabugeode.app.protocol.Cmd
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DemoLogPageTest {
    @Test fun rotationDoesNotChangeThePageAlreadyBeingSent() = runTest {
        val dev = DemoDevice(backgroundScope, autoStart = false)
        dev.restart(historyMin = 0, live = false)
        repeat(5_010) { dev.handle(Cmd.GetInfo) }
        assertEquals(5_000, dev.logCount)
        val first = dev.logMsg(0).seq
        val page = dev.logPage(first - 1, 200)
        assertEquals(500, dev.logPage(0, null).size)
        assertTrue(dev.logPage(first + 4_999, 100).isEmpty())
        assertEquals(first + 4_999, dev.logPage(first + 4_998, 100).single().seq)
        repeat(211) { dev.handle(Cmd.GetInfo) }
        assertEquals((first until first + 200).toList(), page.map { it.seq })
        assertEquals(first + 211, dev.logPage(first, 1).single().seq)
        dev.handle(Cmd.SetDebug(false))
        val oldest = dev.logMsg(0)
        repeat(20) { dev.handle(Cmd.GetInfo) }
        assertEquals(5_000, dev.logCount)
        assertEquals(oldest, dev.logMsg(0))
    }
}
