package com.vabugeode.app.demo

import com.vabugeode.app.protocol.ArchiveWire
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.VirtualTransport
import java.util.zip.CRC32
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmulatorArchiveTest {
    private class Disk : EmulatorStorage {
        var bytes: ByteArray? = null
        var failed = false
        override fun load() = bytes
        override fun save(bytes: ByteArray): Boolean {
            if (failed) return false
            this.bytes = bytes
            return true
        }
    }

    private fun DemoDevice.action(op: Int): Int {
        val state = lifecycle.value
        return handle(Cmd.HikeAction(op, state.hike, state.revision, state.revision))
    }

    private fun DemoDevice.response(op: Int, hike: Long = 0, arg: Long = 0) =
        archive.reply(ArchiveWire.Request(op, 123, hike, arg), this).single()

    @Test fun offlineFinishAndNextStartPreserveExactArchivedPagesAcrossPowerCycle() = runTest {
        val disk = Disk()
        val device = DemoDevice(backgroundScope, storage = disk)
        device.restart(historyMin = 12, live = false)
        assertTrue(device.shutdown(finish = true))
        val end = device.lifecycle.value
        val (points, marks) = device.recorded()
        val packets = (points + marks).map { Codec.encode(it) }
        assertTrue(packets.size > ArchiveWire.PAGE_SIZE)
        device.reboot()
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.START))
        val restored = DemoDevice(backgroundScope, storage = disk)
        val active = restored.lifecycle.value
        val transport = VirtualTransport(backgroundScope, restored)
        val responses = mutableListOf<ByteArray>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            transport.incoming.collect { responses += it.data }
        }
        transport.connect()
        advanceTimeBy(800)
        assertTrue(transport.send(ArchiveWire.request(ArchiveWire.LIST, 1, 0)))
        assertArrayEquals(ArchiveWire.entry(1, end.hike, 1, end.endedAt, end.revision, points.size, marks.size),
            responses.single())
        for (start in packets.indices step ArchiveWire.PAGE_SIZE) {
            responses.clear()
            val token = start + 2L
            assertTrue(transport.send(ArchiveWire.request(ArchiveWire.PAGE, token, end.hike, start.toLong())))
            val page = packets.drop(start).take(ArchiveWire.PAGE_SIZE)
            assertEquals(page.size + 1, responses.size)
            val crc = CRC32()
            page.forEachIndexed { index, packet ->
                assertArrayEquals(ArchiveWire.record(token, end.hike, start + index, packet), responses[index])
                crc.update(packet)
            }
            assertArrayEquals(ArchiveWire.end(token, end.hike, start, page.size, crc.value), responses.last())
        }
        assertEquals(active, restored.lifecycle.value)
        assertArrayEquals(ArchiveWire.entry(123, 0, 0), restored.response(ArchiveWire.LIST, end.hike))
    }

    @Test fun deletingRequiresDurableStorageCorrectRevisionAndNonCurrentHike() = runTest {
        val disk = Disk()
        val device = DemoDevice(backgroundScope, storage = disk)
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.START))
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.FINISH))
        val end = device.lifecycle.value
        fun delete(rev: Long = end.revision) =
            device.response(ArchiveWire.DELETE, end.hike, rev).last().toInt()
        assertEquals(1, delete())
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.START))
        assertEquals(1, delete(end.revision + 1))
        device.setSdFailure(true)
        assertArrayEquals(ArchiveWire.entry(123, 0, 4), device.response(ArchiveWire.LIST))
        device.setSdFailure(false)
        disk.failed = true
        assertEquals(1, delete())
        assertEquals(end, device.archivedEnd(end.hike))
        disk.failed = false
        assertEquals(0, delete())
        assertEquals(0, delete())
        val restored = DemoDevice(backgroundScope, storage = disk)
        assertNull(restored.archivedEnd(end.hike))
        assertArrayEquals(ArchiveWire.entry(123, end.hike, 2, end.endedAt, end.revision), restored.response(ArchiveWire.LIST))
        assertArrayEquals(ArchiveWire.end(123, end.hike, 0, 0, 0, 1), restored.response(ArchiveWire.PAGE, end.hike))
    }

    @Test fun legacyDemoDeletionCreatesPersistentTombstoneWithoutInventingAnEndTime() = runTest {
        val disk = Disk()
        val device = DemoDevice(backgroundScope, storage = disk)
        val hike = device.statusMsg(0).timeUtc - 86400
        assertEquals(Proto.ACK_OK, device.handle(Cmd.DeleteHike(hike)))
        val restored = DemoDevice(backgroundScope, storage = disk)
        assertArrayEquals(ArchiveWire.entry(123, hike, 2), restored.response(ArchiveWire.LIST))
        assertEquals(Proto.ACK_OK, restored.handle(Cmd.DeleteHike(hike)))
    }

    @Test fun onlyPersistentlyVerifiedOldHikesCanBeEvictedAndThenDeleted() = runTest {
        val disk = Disk()
        val device = DemoDevice(backgroundScope, storage = disk)
        device.restart(historyMin = 12, live = false)
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.FINISH))
        val first = device.lifecycle.value
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.START))
        assertEquals(Proto.ACK_OK, device.action(HikeStateMsg.FINISH))
        device.archive.capacityMb = 100
        assertEquals(Proto.ACK_BUSY, device.action(HikeStateMsg.START))
        disk.failed = true
        assertEquals(1, device.response(ArchiveWire.VERIFIED, first.hike, first.revision).last().toInt())
        disk.failed = false
        assertEquals(Proto.ACK_BUSY, device.action(HikeStateMsg.START))
        assertEquals(0, device.response(ArchiveWire.VERIFIED, first.hike, first.revision).last().toInt())
        val restored = DemoDevice(backgroundScope, storage = disk)
        restored.archive.capacityMb = 100
        assertEquals(Proto.ACK_OK, restored.action(HikeStateMsg.START))
        assertArrayEquals(ArchiveWire.entry(123, first.hike, 3, first.endedAt, first.revision, lowSpace = 1),
            restored.response(ArchiveWire.LIST))
        assertEquals(Proto.ACK_OK, restored.handle(Cmd.DeleteHike(first.hike)))
        assertArrayEquals(ArchiveWire.entry(123, first.hike, 2, first.endedAt, first.revision, lowSpace = 1),
            restored.response(ArchiveWire.LIST))
    }
}
