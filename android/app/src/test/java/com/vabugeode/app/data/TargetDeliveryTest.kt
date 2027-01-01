package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TargetDeliveryTest {
    private val info = InfoMsg(0, 1, 62, 1, 60, 4000, 3000, 0, 1000, emptyList())
    private val active = HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 1, 1000, 0, 0)
    private val status = StatusMsg(
        1010, 2, Proto.F_RECORDING or Proto.F_SD_OK, 0, 0, 0, null, null, null, 0, 0,
        null, 0.0, 0.0, null, null, 0.0, 1013.0, null, null, 3800, 25.0, 75, 0, 10, 0.0, 12, 4.0, 1,
    )

    private class Device : Transport {
        override val deviceName = "test"
        override val key = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 16)
        val writes = mutableListOf<Cmd.Target>()
        var beforeWrite: (() -> Unit)? = null
        var onceCalls = 0
        var failAfterWrite = false
        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            ++onceCalls
            beforeWrite?.invoke()
            return super.sendOnce(data, allowed, submitted) && !failAfterWrite
        }
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            val cmd = Codec.decodeCmd(data)
            if (cmd is Cmd.Target) writes += cmd
            return true
        }
        fun packet(msg: DeviceMsg) {
            val channel = if (msg is StatusMsg) Channel.STATUS else Channel.EVENT
            assertTrue(incoming.tryEmit(Packet(channel, Codec.encode(msg))))
        }
    }

    private fun TestScope.ready(device: Device): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); repo.connect(); runCurrent()
        device.packet(info); device.packet(active); device.packet(status); runCurrent()
        assertTrue(repo.supportsActiveTarget())
        return repo
    }

    @Test fun changingSelectionInTheGattQueueDiscardsTheOldGoal() = runTest {
        val device = Device()
        val repo = ready(device)
        var current = true
        device.beforeWrite = { current = false }
        assertFalse(repo.setActiveTarget(active, 1.0 to 2.0) { current })
        assertTrue(device.writes.isEmpty())
    }

    @Test fun changingHikeInTheGattQueueDiscardsTheOldCommandBeforeSubmission() = runTest {
        val device = Device()
        val repo = ready(device)
        device.beforeWrite = { repo.lifecycle.value = active.copy(revision = 2) }
        assertFalse(repo.setActiveTarget(active, 1.0 to 2.0))
        assertEquals(1, device.onceCalls)
        assertTrue(device.writes.isEmpty())
        device.beforeWrite = null
        val confirmed = async { repo.setActiveTarget(active.copy(revision = 2), 3.0 to 4.0) }
        runCurrent()
        device.packet(AckMsg(Proto.CMD_ACTIVE_TARGET, Proto.ACK_OK))
        runCurrent()
        assertTrue(confirmed.await())
        assertEquals(1, device.writes.size)
        assertEquals(3.0 to 4.0, device.writes.single().position)
    }

    @Test fun receivedTargetAckWinsOverAFailedGattCompletionWithoutRetry() = runTest {
        val device = Device()
        val repo = ready(device)
        device.failAfterWrite = true
        val change = async { repo.setActiveTarget(active, 1.0 to 2.0) }
        runCurrent()
        device.packet(AckMsg(Proto.CMD_ACTIVE_TARGET, Proto.ACK_OK))
        runCurrent()
        assertTrue(change.await())
        assertEquals(1, device.writes.size)
        assertEquals(1, device.onceCalls)
    }

    @Test fun firmware61CanPrepareButCannotReceiveAnActiveDestination() = runTest {
        val device = Device()
        val repo = ready(device)
        device.packet(info.copy(fwPatch = 61))
        runCurrent()
        assertTrue(repo.supportsHikeTarget())
        assertFalse(repo.supportsActiveTarget())
        assertFalse(repo.setActiveTarget(active, null))
        assertTrue(device.writes.isEmpty())
    }

    @Test fun timeoutAndLateAckRequireReconnectBeforeAnotherWriteWithTheSameCode() = runTest {
        val device = Device()
        val repo = ready(device)
        val change = async { repo.setActiveTarget(active, 59.0 to 30.0) }
        runCurrent()
        assertEquals(1, device.writes.size)
        device.packet(AckMsg(Proto.CMD_HIKE_TARGET, Proto.ACK_OK))
        advanceTimeBy(10_001)
        assertFalse(change.await())
        device.packet(status)
        device.packet(AckMsg(Proto.CMD_ACTIVE_TARGET, Proto.ACK_OK))
        runCurrent()
        assertFalse(repo.setActiveTarget(active, null))
        assertEquals(1, device.writes.size)
        repo.disconnect()
        runCurrent()
        repo.connect()
        runCurrent()
        device.packet(info)
        device.packet(active)
        device.packet(status)
        runCurrent()
        val clear = async { repo.setActiveTarget(active, null) }
        runCurrent()
        assertEquals(2, device.writes.size)
        device.packet(AckMsg(Proto.CMD_ACTIVE_TARGET, Proto.ACK_OK))
        runCurrent()
        assertTrue(clear.await())
    }

    @Test fun disconnectFinishesPendingWriteWithoutWaitingForTimeout() = runTest {
        val device = Device()
        val repo = ready(device)
        val change = async { repo.setActiveTarget(active, 0.0 to 0.0) }
        runCurrent()
        assertTrue(repo.settingBusy.value)
        repo.disconnect()
        runCurrent()
        assertTrue(change.isCompleted)
        assertFalse(change.await())
        assertFalse(repo.settingBusy.value)
    }
}
