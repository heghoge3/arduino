package com.vabugeode.app.demo

import com.vabugeode.app.data.MarkDelivery
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.VirtualTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarkEmulatorTest {
    private val mark = Cmd.Mark(MarkType.TEXT.ordinal, "Лагерь")
    private class Disk : EmulatorStorage {
        var fail = false
        var data: ByteArray? = null
        override fun load() = data
        override fun save(bytes: ByteArray): Boolean {
            if (fail) return false
            data = bytes
            return true
        }
    }

    private fun start(device: DemoDevice) {
        val life = device.lifecycle.value
        assertEquals(Proto.ACK_OK, device.handle(Cmd.HikeAction(HikeStateMsg.START, life.hike, life.revision, 1)))
    }

    @Test fun gpsIsTakenFromCurrentStatusAndNeverSubstitutedFromTrack() = runTest {
        val device = DemoDevice(backgroundScope)
        start(device)
        advanceTimeBy(900)
        val current = device.statusMsg(0)
        assertNotNull(current.lat)
        assertEquals(Proto.ACK_OK, device.handle(mark))
        val first = device.markMsg(0)
        assertEquals(1, first.id)
        assertEquals(current.lat, first.lat)
        assertEquals(current.lon, first.lon)
        device.setRestMode(EmulatorRestMode.REST)
        assertEquals(Proto.ACK_OK, device.handle(mark))
        assertNull(device.markMsg(1).lat)
        assertNull(device.markMsg(1).lon)
        device.setRestMode(EmulatorRestMode.WALK)
        for (minute in listOf(130, 199)) {
            device.restart(historyMin = minute, live = false)
            assertEquals(Proto.ACK_OK, device.handle(mark))
            val blind = device.markMsg(device.markCount - 1)
            assertNull(blind.lat); assertNull(blind.lon)
        }
    }

    @Test fun commandCommitsImmediatelyRollsBackOnFailureAndDoesNotSkipIds() = runTest {
        val disk = Disk()
        val device = DemoDevice(backgroundScope, storage = disk)
        start(device)
        disk.fail = true
        assertEquals(Proto.ACK_BUSY, device.handle(mark))
        assertEquals(0, device.markCount)
        disk.fail = false
        assertEquals(Proto.ACK_OK, device.handle(mark))
        val restored = DemoDevice(backgroundScope, storage = disk)
        assertEquals(1, restored.markCount)
        assertEquals(1, restored.markMsg(0).id)
        assertEquals("Лагерь", restored.markMsg(0).text)
    }

    @Test fun idlePausePowerSdAndInvalidPayloadsAreRejectedWithoutRows() = runTest {
        val device = DemoDevice(backgroundScope)
        assertEquals(Proto.ACK_BUSY, device.handle(mark))
        start(device)
        assertEquals(Proto.ACK_BAD_ARGS, device.handle(mark.copy(type = 7)))
        assertEquals(Proto.ACK_BAD_ARGS, device.handle(mark.copy(text = "я".repeat(31))))
        assertEquals(Proto.ACK_BAD_ARGS, device.handle(mark.copy(text = "a\u0000")))
        device.setSdFailure(true)
        assertEquals(Proto.ACK_BUSY, device.handle(mark))
        device.setSdFailure(false)
        assertEquals(Proto.ACK_OK, device.handle(Cmd.Record(false)))
        assertEquals(Proto.ACK_BUSY, device.handle(mark))
        assertEquals(Proto.ACK_OK, device.handle(Cmd.Record(true)))
        device.losePower()
        assertEquals(Proto.ACK_BUSY, device.handle(mark))
        assertEquals(0, device.markCount)
    }

    @Test fun lostAckStillProducesOneRealMarkBeforeAndAfterReconnect() = runTest {
        val device = DemoDevice(backgroundScope)
        start(device)
        val transport = VirtualTransport(backgroundScope, device)
        val repo = ProtocolDeviceRepository(backgroundScope, transport, emptyList(), elapsedMs = { testScheduler.currentTime })
        repo.connect(); advanceTimeBy(5_000)
        device.loseNextReply.value = true
        repo.addMark(MarkType.TEXT, mark.text)
        advanceTimeBy(9_000)
        assertFalse(device.loseNextReply.value)
        assertEquals(MarkDelivery.UNKNOWN, repo.markDelivery.value)
        assertEquals(mark.text, repo.marks.value.single().text)
        repo.disconnect(); runCurrent(); repo.connect(); advanceTimeBy(5_000)
        assertEquals(1, device.markCount)
        assertEquals(mark.text, repo.marks.value.single().text)
        assertTrue(repo.submitMark(MarkType.MARK, "", repo.markDestination))
        advanceTimeBy(1_000)
        assertEquals(MarkDelivery.ACCEPTED, repo.markDelivery.value)
        assertEquals(2, repo.marks.value.size)
    }
}
