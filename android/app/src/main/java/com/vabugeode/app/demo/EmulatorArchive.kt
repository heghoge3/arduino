package com.vabugeode.app.demo

import com.vabugeode.app.protocol.ArchiveWire
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.TreeMap
import java.util.zip.CRC32

/** Virtual SD. A checkpoint commits both the archive and the lifecycle in one write. */
internal class EmulatorArchive {
    private data class Entry(
        val end: HikeStateMsg,
        val state: Int = COMPLETE,
        val verified: Boolean = false,
        val points: Int = 0,
        val packets: List<ByteArray> = emptyList(),
    ) {
        val revision get() = if (state == DELETED && end.endedAt == 0L) 0L else end.revision
        fun tombstone(reason: Int) = Entry(end, reason)
    }

    private val entries = TreeMap<Long, Entry>()

    fun finish(device: DemoDevice) {
        val end = device.lifecycle.value
        require(end.phase == HikeStateMsg.ENDED)
        val points = device.pointCount
        val packets = List(points + device.markCount) { index ->
            if (index < points) Codec.encode(device.pointMsg(index))
            else Codec.encode(device.markMsg(index - points))
        }
        entries[end.hike] = Entry(end, points = points, packets = packets)
    }

    fun completion(hike: Long) = entries[hike]?.takeIf { it.state == COMPLETE || it.state == LEGACY }?.end
    fun needsRecords(hike: Long) = entries[hike]?.state != COMPLETE

    // Keep the generator's existing estimate of 40 records per virtual MiB.
    internal var capacityMb = 7480L
    fun freeMb(device: DemoDevice): Long {
        val current = if (device.lifecycle.value.phase == HikeStateMsg.ENDED) 0 else device.pointCount + device.markCount
        val used = entries.values.sumOf { it.packets.size.toLong() } + current
        return (capacityMb - used / 40).coerceAtLeast(0)
    }

    private fun pressure(device: DemoDevice) = when (freeMb(device)) {
        in 0L..99L -> 2
        in 100L..200L -> 1
        else -> 0
    }

    fun reserveSpace(device: DemoDevice): Boolean {
        if (pressure(device) != 2) return true
        val evicted = mutableListOf<Entry>()
        for ((id, entry) in entries) {
            if (id == device.hikeStartUtcSec || !entry.verified || entry.state != COMPLETE) continue
            evicted += entry
            entries[id] = entry.tombstone(EVICTED)
            if (pressure(device) != 2) break
        }
        if (evicted.isNotEmpty() && !device.checkpoint()) {
            for (entry in evicted) entries[entry.end.hike] = entry
            return false
        }
        return pressure(device) != 2
    }

    fun reply(request: ArchiveWire.Request, device: DemoDevice): List<ByteArray> {
        val (op, token, hike, arg) = request
        val ready = device.powered.value && !device.sdFailed.value && device.lifecycle.value.phase != HikeStateMsg.ERROR
        return when (op) {
            ArchiveWire.LIST -> {
                // Pre-archive snapshots only retained END receipts. Never advertise these as empty tracks.
                val next = entries.tailMap(hike, false).values.firstOrNull { it.state != LEGACY }
                val lowSpace = pressure(device)
                listOf(when {
                    !ready || arg != 0L -> ArchiveWire.entry(token, 0, ERROR)
                    next == null -> ArchiveWire.entry(token, 0, 0, lowSpace = lowSpace)
                    else -> ArchiveWire.entry(token, next.end.hike, next.state, next.end.endedAt,
                        next.revision, next.points, next.packets.size - next.points, lowSpace)
                })
            }
            ArchiveWire.PAGE -> {
                val entry = entries[hike]
                if (!ready || entry?.state != COMPLETE || arg >= entry.packets.size) {
                    return listOf(ArchiveWire.end(token, hike, arg.toInt(), 0, 0, 1))
                }
                val start = arg.toInt()
                val count = minOf(ArchiveWire.PAGE_SIZE, entry.packets.size - start)
                val crc = CRC32()
                buildList {
                    for (index in start until start + count) {
                        val raw = entry.packets[index]
                        crc.update(raw)
                        add(ArchiveWire.record(token, hike, index, raw))
                    }
                    add(ArchiveWire.end(token, hike, start, count, crc.value))
                }
            }
            ArchiveWire.VERIFIED, ArchiveWire.DELETE -> {
                val ok = ready && update(hike, arg, op, device)
                listOf(ArchiveWire.status(op, token, hike, if (ok) 0 else 1))
            }
            else -> emptyList()
        }
    }

    fun legacyDelete(hike: Long, now: Long, device: DemoDevice): Boolean {
        if (!device.powered.value || device.sdFailed.value || device.lifecycle.value.phase == HikeStateMsg.ERROR) return false
        entries[hike]?.let { return update(hike, it.revision, ArchiveWire.DELETE, device) }
        // Seeded demo hikes and pre-archive imports existed only in the phone database.
        if (hike !in 1L until now || hike == device.hikeStartUtcSec) return false
        val receipt = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, hike, 0, 0)
        entries[hike] = Entry(receipt, DELETED)
        if (device.checkpoint()) return true
        entries.remove(hike)
        return false
    }

    private fun update(hike: Long, revision: Long, op: Int, device: DemoDevice): Boolean {
        val old = entries[hike] ?: return false
        if (revision != old.revision) return false
        entries[hike] = when (op) {
            ArchiveWire.VERIFIED -> {
                if (old.state != COMPLETE) return false
                if (old.verified) return true
                old.copy(verified = true)
            }
            ArchiveWire.DELETE -> {
                if (hike == device.hikeStartUtcSec) return false
                if (old.state == DELETED) return true
                old.tombstone(DELETED)
            }
            else -> return false
        }
        if (device.checkpoint()) return true
        entries[hike] = old
        return false
    }

    fun write(out: DataOutputStream, packet: (ByteArray) -> Unit) {
        out.writeInt(entries.size)
        for (entry in entries.values) {
            packet(Codec.encode(entry.end))
            out.writeByte(entry.state)
            out.writeBoolean(entry.verified)
            out.writeInt(entry.points)
            out.writeInt(entry.packets.size)
            entry.packets.forEach(packet)
        }
    }

    fun read(input: DataInputStream, legacy: List<HikeStateMsg>, count: () -> Int, packet: () -> ByteArray) {
        entries.clear()
        for (end in legacy) entries[end.hike] = Entry(end, LEGACY)
        if (input.available() == 0) return // older checkpoint
        repeat(count()) {
            val end = Codec.decodeMsg(packet()) as HikeStateMsg
            require(end.phase == HikeStateMsg.ENDED && end.hike !in entries)
            val state = input.readUnsignedByte()
            require(state in LEGACY..EVICTED)
            val verified = input.readBoolean()
            val points = count()
            val packets = List(count()) { packet() }
            require(points <= packets.size && (state == COMPLETE || packets.isEmpty()))
            entries[end.hike] = Entry(end, state, verified, points, packets)
        }
    }

    private companion object {
        const val LEGACY = 0
        const val COMPLETE = 1
        const val DELETED = 2
        const val EVICTED = 3
        const val ERROR = 4
    }
}
