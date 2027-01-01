package com.vabugeode.app.demo

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.zip.CRC32
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LargeCheckpointTest {
    private class Disk(val payload: ByteArray) : EmulatorStorage {
        var writes = 0
        override fun load() = payload
        override fun save(bytes: ByteArray): Boolean { writes++; return true }
    }

    // Expand the point section of an actual checkpoint. Keep the rest of the
    // serialized format intact and recompute the checksum like the writer.
    private fun fixture(device: DemoDevice, extra: Int = 0, claimed: Int? = null): Disk {
        device.restart(historyMin = 1, day = LocalDate.of(2026, 12, 27), live = false)
        val source = device.snapshot()
        val packet = Codec.encode(device.pointMsg(0))
        val at = (8..source.size - packet.size).first { i ->
            packet.indices.all { j -> source[i + j] == packet[j] }
        } - 8
        val old = ByteBuffer.wrap(source)
        assertEquals(device.pointCount, old.getInt(at))
        assertEquals(packet.size, old.getInt(at + 4))
        val output = ByteBuffer.allocate(source.size + extra * (4 + packet.size))
        output.put(source, 0, at)
        output.putInt(claimed ?: (device.pointCount + extra))
        repeat(extra) { output.putInt(packet.size).put(packet) }
        output.put(source, at + 4, source.size - at - 12)
        val crc = CRC32()
        crc.update(output.array(), 0, output.position())
        output.putLong(crc.value)
        return Disk(output.array())
    }

    @Test fun activeHikeBeyondTheFormerLimitIsReadable() = runTest {
        val device = DemoDevice(backgroundScope, autoStart = false)
        val disk = fixture(device, extra = 200_000)
        val restored = DemoDevice(backgroundScope, storage = disk)
        assertEquals(HikeStateMsg.ACTIVE, restored.lifecycle.value.phase)
        assertEquals(device.pointCount + 200_000, restored.pointCount)
        assertEquals(device.markCount, restored.markCount)
        assertEquals(0, disk.writes)
    }

    @Test fun impossibleCountWithAValidChecksumCannotReplaceSavedData() = runTest {
        for (claim in listOf(-1, 200_001, Int.MAX_VALUE)) {
            val disk = fixture(DemoDevice(backgroundScope, autoStart = false), claimed = claim)
            val restored = DemoDevice(backgroundScope, storage = disk)
            assertEquals(HikeStateMsg.ERROR, restored.lifecycle.value.phase)
            assertFalse(restored.checkpoint())
            assertEquals(0, disk.writes)
        }
    }
}
