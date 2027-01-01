package com.vabugeode.app.data

import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HikeLifecycleSessionTest {
    @Test fun queuedStartCannotCrossToAnotherDeviceWithTheSameIdleState() = runTest {
        fun idle() = HikeLifecycleTest.Gadget().apply {
            life = life.copy(phase = HikeStateMsg.IDLE, hike = 0, revision = 1)
        }
        val gate = CompletableDeferred<Unit>()
        val first = idle()
        val second = idle()
        val wire = object : Transport by first {
            override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
                if (!allowed()) return false
                return send(data).also { if (it) submitted() }
            }
            override suspend fun send(data: ByteArray): Boolean {
                if (Codec.decodeCmd(data) is Cmd.HikeAction) {
                    gate.await()
                    return false
                }
                return first.send(data)
            }
        }
        val repo = ProtocolDeviceRepository(backgroundScope, wire, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        val active = async { repo.changeHike(HikeStateMsg.START) }
        runCurrent()
        assertTrue(repo.hikeBusy.value)
        val queued = async { repo.changeHike(HikeStateMsg.START) }
        runCurrent()
        assertFalse(queued.isCompleted)
        repo.use(object : Transport by second { override val key = "another" })
        runCurrent()
        repo.connect()
        runCurrent()
        // The new instrument can send its state before the previous GATT write returns.
        second.snapshot()
        runCurrent()
        assertTrue(repo.lifecycleFresh.value && repo.statusFresh.value)
        assertFalse(repo.stats.value.syncing)
        gate.complete(Unit)
        runCurrent()
        assertFalse(active.await())
        assertFalse(queued.await())
        assertEquals(0, second.actions)
        assertFalse(repo.lifecyclePending.value)
        assertTrue(repo.changeHike(HikeStateMsg.START))
        assertEquals(1, second.actions)
    }
}
