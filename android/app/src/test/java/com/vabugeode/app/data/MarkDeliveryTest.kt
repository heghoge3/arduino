package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarkDeliveryTest {
    private val info = InfoMsg(0, 1, 61, 1, 60, 4000, 3000, 0, 1000, emptyList())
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
        val writes = mutableListOf<Cmd.Mark>()
        var queue: CompletableDeferred<Unit>? = null
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            queue?.await()
            val cmd = Codec.decodeCmd(data)
            if (cmd is Cmd.Mark) writes += cmd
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
        assertNull(repo.markBlocker())
        return repo
    }

    @Test fun alreadyConnectedTransportCanNotifyImmediatelyDuringRepositoryStartup() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val device = Device().apply { connect() }
        val repo = ProtocolDeviceRepository(scope, device, emptyList(), elapsedMs = { testScheduler.currentTime })
        assertEquals(LinkState.CONNECTED, repo.link.value)
        device.packet(info); device.packet(active); device.packet(status)
        assertTrue(repo.submitMark(MarkType.MARK, "", repo.markDestination))
        assertEquals(1, device.writes.size)
        device.packet(AckMsg(Proto.CMD_MARK, Proto.ACK_OK))
        assertEquals(MarkDelivery.ACCEPTED, repo.markDelivery.value)
    }

    @Test fun noGpsAllowsTextButOnlyMatchingAckConfirmsAndOnlyMarkCreatesRows() = runTest {
        val device = Device()
        val repo = ready(device)
        val dest = repo.markDestination
        assertTrue(repo.submitMark(MarkType.TEXT, "Вода", dest))
        assertFalse(repo.submitMark(MarkType.TEXT, "Вода", dest))
        runCurrent()
        assertEquals(1, device.writes.size)
        device.packet(AckMsg(Proto.CMD_GET_INFO, Proto.ACK_OK)); runCurrent()
        assertEquals(MarkDelivery.PENDING, repo.markDelivery.value)
        device.packet(AckMsg(Proto.CMD_MARK, Proto.ACK_OK)); runCurrent()
        assertEquals(MarkDelivery.ACCEPTED, repo.markDelivery.value)
        assertFalse(repo.submitMark(MarkType.TEXT, "Вода", dest))
        assertTrue(repo.marks.value.isEmpty())
        val received = MarkMsg(1, 1010, MarkType.TEXT.ordinal, null, null, "Вода")
        repeat(2) { device.packet(received) }
        advanceTimeBy(1_501)
        assertNull(repo.marks.value.single().lat)
        assertEquals("Вода", repo.marks.value.single().text)
        assertEquals(MarkDelivery.IDLE, repo.markDelivery.value)
        assertFalse(repo.log.value.any { it.hex.contains("Вода".encodeToByteArray().toHex()) })
    }

    @Test fun lostReplyIsNeverRetriedOrAppliedToAnotherCommand() = runTest {
        val device = Device()
        val repo = ready(device)
        repo.addMark(MarkType.MARK, ""); runCurrent()
        device.packet(MarkMsg(2, 1010, 0, 55.0, 37.0, "")); runCurrent()
        advanceTimeBy(8_001)
        assertEquals(MarkDelivery.UNKNOWN, repo.markDelivery.value)
        assertEquals(2, repo.marks.value.single().id)
        device.packet(status); device.packet(AckMsg(Proto.CMD_MARK, Proto.ACK_OK)); runCurrent()
        assertFalse(repo.submitMark(MarkType.MARK, "", repo.markDestination))
        assertEquals(MarkDelivery.UNKNOWN, repo.markDelivery.value)
        repo.disconnect(); runCurrent(); repo.connect(); runCurrent()
        device.packet(info); device.packet(active); device.packet(status); runCurrent()
        assertEquals(MarkDelivery.CHECK_LIST, repo.markDelivery.value)
        assertEquals(1, device.writes.size)
        assertTrue(repo.submitMark(MarkType.TEXT, "Стоянка", repo.markDestination)); runCurrent()
        device.packet(AckMsg(Proto.CMD_MARK, Proto.ACK_BUSY)); runCurrent()
        assertEquals(MarkDelivery.BUSY, repo.markDelivery.value)
        assertEquals(2, device.writes.size)
    }

    @Test fun pausedOrStaleOrFailedSdOrWrongHikeCannotSubmit() = runTest {
        val device = Device()
        val repo = ready(device)
        val shown = repo.markDestination
        fun rejected() {
            assertFalse(repo.submitMark(MarkType.MARK, "", repo.markDestination))
        }
        device.packet(status.copy(seq = 2, flags = Proto.F_SD_OK)); runCurrent(); rejected()
        device.packet(status.copy(seq = 3, flags = Proto.F_RECORDING)); runCurrent(); rejected()
        device.packet(status.copy(seq = 4, alerts = Proto.AL_SD_ERROR)); runCurrent(); rejected()
        device.packet(status); runCurrent(); rejected() // delayed pre-fault notification
        device.packet(status.copy(seq = 5)); device.packet(active.copy(phase = HikeStateMsg.ENDED)); runCurrent(); rejected()
        device.packet(active.copy(hike = 1234)); runCurrent(); rejected()
        device.packet(active.copy(revision = 2)); runCurrent()
        assertNull(repo.markBlocker())
        assertFalse(repo.submitMark(MarkType.MARK, "", shown))
        assertFalse(repo.submitMark(MarkType.TEXT, "A\u0000B", repo.markDestination))
        advanceTimeBy(ProtocolDeviceRepository.STATUS_FRESH_MS); rejected()
        repo.disconnect(); runCurrent(); rejected()
        assertTrue(device.writes.isEmpty())
    }

    @Test fun waitingForAnotherWriteCannotCrossRevisionConnectionOrBackgroundOrSendLate() = runTest {
        val device = Device()
        val repo = ready(device)
        for (cause in listOf("delay", "background", "revision", "reconnect", "switch")) {
            val gate = CompletableDeferred<Unit>()
            device.queue = gate
            repo.refreshInfo(); runCurrent()
            assertTrue(cause, repo.submitMark(MarkType.MARK, "", repo.markDestination))
            runCurrent()
            when (cause) {
                "delay" -> advanceTimeBy(2_001)
                "background" -> { repo.foreground = false; repo.foreground = true }
                "revision" -> device.packet(active.copy(revision = 2))
                "reconnect" -> {
                    repo.disconnect(); runCurrent(); repo.connect(); runCurrent()
                    device.packet(info); device.packet(active.copy(revision = 2)); device.packet(status)
                }
                "switch" -> repo.use(Device())
            }
            runCurrent()
            gate.complete(Unit); runCurrent()
            assertTrue(cause, device.writes.isEmpty())
            assertFalse(cause, repo.markDelivery.value.blocked)
        }
    }

    @Test fun disconnectedAfterWriteReportsUncertainDeliveryAndNeverReplays() = runTest {
        val device = Device()
        val repo = ready(device)
        repo.addMark(MarkType.TEXT, "тропа"); runCurrent()
        repo.disconnect(); runCurrent()
        assertEquals(MarkDelivery.CHECK_LIST, repo.markDelivery.value)
        repo.connect(); runCurrent()
        device.packet(info); device.packet(active); device.packet(status); runCurrent()
        advanceTimeBy(30_000)
        assertEquals(1, device.writes.size)
    }

    @Test fun acceptedWithoutARowWarnsWithoutWritingAgainThenClearsOnSync() = runTest {
        val device = Device()
        val repo = ready(device)
        device.packet(MarkMsg(1, 1000, 0, 55.0, 37.0, "")); runCurrent()
        repo.addMark(MarkType.MARK, ""); runCurrent()
        device.packet(AckMsg(Proto.CMD_MARK, Proto.ACK_OK)); runCurrent()
        advanceTimeBy(1501)
        assertEquals(MarkDelivery.AWAITING_ROW, repo.markDelivery.value)
        device.packet(MarkMsg(1, 1000, 0, 55.0, 37.0, "")); runCurrent()
        assertEquals(MarkDelivery.AWAITING_ROW, repo.markDelivery.value)
        device.packet(MarkMsg(2, 1010, 0, 55.1, 37.1, "")); runCurrent()
        assertEquals(MarkDelivery.IDLE, repo.markDelivery.value)
        assertEquals(1, device.writes.size)
    }
}
