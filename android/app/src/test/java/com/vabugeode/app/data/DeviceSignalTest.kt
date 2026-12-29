package com.vabugeode.app.data

import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceSignalTest {
    private class Wire(val gadget: HikeLifecycleTest.Gadget = HikeLifecycleTest.Gadget()) : Transport by gadget {
        var before: CompletableDeferred<Unit>? = null
        var sent = 0
        var response: Int? = Proto.ACK_OK
        var completion = true

        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            if (Codec.decodeCmd(data) != Cmd.Find) return gadget.sendOnce(data, allowed, submitted)
            before?.await()
            if (!allowed()) return false
            submitted()
            sent++
            response?.let { gadget.emit(AckMsg(Proto.CMD_FIND, it)) }
            return completion
        }
    }

    private fun TestScope.connect(wire: Wire): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, wire, emptyList(),
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        advanceTimeBy(700)
        assertTrue(repo.firmwareConfirmed.value)
        return repo
    }

    @Test fun oneToneEvenWhenCompletionIsLostOrTappedTwice() = runTest {
        val wire = Wire().apply { completion = false; before = CompletableDeferred() }
        val repo = connect(wire)
        val session = repo.targetSession
        val first = async { repo.ringConnectedDevice(wire.key, session) }
        runCurrent()
        assertFalse(repo.ringConnectedDevice(wire.key, session))
        wire.before!!.complete(Unit)
        assertTrue(first.await())
        assertFalse(repo.ringConnectedDevice(wire.key, session))
        assertEquals(1, wire.sent)
        advanceTimeBy(4_000)
        assertTrue(repo.ringConnectedDevice(wire.key, session))
        assertEquals(2, wire.sent)
    }

    @Test fun rejectsAnotherDeviceAndClosedOrStaleConfirmations() = runTest {
        val wire = Wire()
        val repo = connect(wire)
        val session = repo.targetSession
        assertFalse(repo.ringConnectedDevice("other", session))
        assertFalse(repo.ringConnectedDevice(wire.key, session - 1))
        for (pause in listOf(true, false)) {
            wire.before = CompletableDeferred()
            val attempt = async { repo.ringConnectedDevice(wire.key, session) }
            runCurrent()
            if (pause) {
                repo.foreground = false
                repo.foreground = true
            } else advanceTimeBy(2_000)
            wire.before!!.complete(Unit)
            assertFalse(attempt.await())
        }
        wire.gadget.disconnect()
        runCurrent()
        assertFalse(repo.ringConnectedDevice(wire.key, session))
        assertEquals(0, wire.sent)
    }

    @Test fun refusalIsNotSuccessAndMissingAckCannotBeReused() = runTest {
        val wire = Wire()
        val repo = connect(wire)
        val session = repo.targetSession
        for (reply in listOf(Proto.ACK_BUSY, Proto.ACK_UNSUPPORTED, Proto.ACK_NOT_BONDED, null)) {
            wire.response = reply
            assertFalse(repo.ringConnectedDevice(wire.key, session))
        }
        wire.gadget.emit(AckMsg(Proto.CMD_FIND, Proto.ACK_OK))
        runCurrent()
        assertFalse(repo.ringConnectedDevice(wire.key, session))
        assertEquals(4, wire.sent)
    }
}
