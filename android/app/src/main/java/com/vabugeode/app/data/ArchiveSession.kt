package com.vabugeode.app.data

import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.zip.CRC32

data class ArchiveProgress(
    val active: Boolean = false,
    val message: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val lowSpace: Int = 0,
    val complete: Boolean = false,
)

internal class DeletionAttempt(var submitted: Boolean = false)

internal suspend fun StoreDao.withDeletionClaim(
    device: String, hike: Long, action: suspend (DeletionAttempt) -> Boolean,
): Boolean {
    val attempt = DeletionAttempt()
    var claimed = false
    try {
        // Cancellation can race the Room commit. Only release a claim we actually acquired.
        withContext(NonCancellable) { claimed = claimDeletion(device, hike) == 1 }
        if (!claimed) return false
        currentCoroutineContext().ensureActive()
        return action(attempt)
    } finally {
        if (claimed && !attempt.submitted) withContext(NonCancellable) {
            releaseUnsentDeletion(device, hike)
        }
    }
}

/** One transport epoch. A late reply cannot satisfy a new request. */
internal class ArchiveSession(
    private val dao: StoreDao,
    private val device: String,
    private val send: suspend (ByteArray) -> Boolean,
    private val progress: (ArchiveProgress) -> Unit,
    private val deleted: suspend (Long) -> Unit,
    private val imported: suspend (Long) -> Unit,
    private val sendDeletion: suspend (ByteArray, () -> Unit) -> Boolean = { bytes, submitted ->
        send(bytes).also { if (it) submitted() }
    },
) {
    private val packets = Channel<ArchiveWire.Reply>(64)
    private var token = kotlin.random.Random.nextLong(1, 0xffffffffL)
    private var state = ArchiveProgress(true, "Проверка архива")
    fun receive(reply: ArchiveWire.Reply) {
        if (reply.token == token) packets.trySend(reply)
    }

    private suspend fun <T: Any> exchange(
        op: Int, hike: Long, arg: Long = 0, transmit: suspend (ByteArray) -> Boolean = send,
        read: suspend () -> T,
    ): T {
        repeat(3) { attempt ->
            token = token % 0xffffffffL + 1
            while (packets.tryReceive().isSuccess) Unit
            try {
                if (transmit(ArchiveWire.request(op, token, hike, arg))) {
                    withTimeoutOrNull(12_000) { read() }?.let { return it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 2) throw e
            }
            delay(300L * (attempt + 1))
        }
        error("Архив не ответил")
    }

    private suspend fun response(op: Int, hike: Long? = null) = packets.receive().also {
        check(it.token == token && it.op == op && (hike == null || it.hike == hike))
    }

    private suspend fun command(op: Int, row: ArchiveRow) = exchange(op, row.hike, row.revision) {
        val b = response(op, row.hike).body
        check(b.remaining() == 1)
        b.u8() == 0
    }

    private suspend fun delete(row: ArchiveRow): Boolean = dao.withDeletionClaim(device, row.hike) { attempt ->
        val ok = exchange(ArchiveWire.DELETE, row.hike, row.revision, transmit = { bytes ->
            // Retry only a rejected write. A fresh LIST reconciles a lost ACK.
            if (attempt.submitted) false else sendDeletion(bytes) { attempt.submitted = true }
        }) {
            val b = response(ArchiveWire.DELETE, row.hike).body
            check(b.remaining() == 1)
            b.u8() == 0
        }
        if (ok) deleted(row.hike) else attempt.submitted = false
        ok
    }

    private suspend fun page(row: ArchiveRow): List<ArchiveRecord> =
        exchange(ArchiveWire.PAGE, row.hike, row.received.toLong()) {
            val crc = CRC32()
            val count = minOf(ArchiveWire.PAGE_SIZE, row.points + row.marks - row.received)
            val records = List(count) { offset ->
                val index = row.received + offset
                val b = response(ArchiveWire.PAGE, row.hike).body
                check(b.int == index)
                val raw = ByteArray(b.remaining()).also { b.get(it) }
                crc.update(raw)
                val msg = Codec.decodeMsg(raw)
                if (index < row.points) {
                    check(msg is PointMsg)
                    ArchiveRecord(device, row.hike, index, 0, msg.timeUtc, msg.startAnchor, raw)
                } else {
                    check(msg is MarkMsg)
                    ArchiveRecord(device, row.hike, index, 1, msg.id.toLong(), false, raw)
                }
            }
            val end = response(ArchiveWire.END, row.hike).body
            check(end.remaining() == 10 && end.int == row.received && end.u8() == count &&
                end.u32() == crc.value && end.u8() == 0)
            records
        }

    // PAGE CRC covers the transfer. On a subsequent session also check that the
    // stored bytes still decode to the exact keys and roles used for publication.
    private suspend fun validPrefix(row: ArchiveRow): Boolean {
        var next = 0
        val batchSize = 256
        while (true) {
            val first = if (next == 0) Int.MIN_VALUE else next
            val records = dao.stagedPackets(device, row.hike, first, batchSize)
            for (record in records) {
                if (next >= row.received || record.seq != next) return false
                val msg = try {
                    Codec.decodeMsg(record.data)
                } catch (_: ProtocolException) {
                    return false
                }
                if (next < row.points) {
                    if (record.kind != 0 || msg !is PointMsg || record.recordKey != msg.timeUtc ||
                        record.anchor != msg.startAnchor) return false
                } else {
                    if (record.kind != 1 || msg !is MarkMsg || record.recordKey != msg.id.toLong() ||
                        record.anchor) return false
                }
                next++
            }
            if (records.size < batchSize) return next == row.received
        }
    }

    private suspend fun download(entry: ArchiveRow) {
        val saved = dao.archive(device, entry.hike)
        var row = saved?.takeIf { it.copy(received=0, complete=false, acknowledged=false) == entry } ?: entry
        // Never overwrite or authorize cleanup of a different archive reusing an ID.
        if (saved?.complete == true) check(row.complete)
        if (row.complete) check(row.received == row.points + row.marks)
        if (row.acknowledged) {
            check(row.complete)
            return
        }
        if (!row.complete) {
            // Resume only from a contiguous staged prefix. A stale cursor would otherwise
            // skip missing samples or leave the same hike stuck on every reconnect.
            if (row.received != 0 && (row.received !in 1..(row.points + row.marks) ||
                    !validPrefix(row))) {
                row = entry
            }
            // savePage replaces the previous staging area atomically on its first page.
            if (row.points + row.marks == 0) dao.savePage(row, emptyList(), saved)
            while (row.received < row.points + row.marks) {
                if (dao.deletedForBackup(device, row.hike)) return
                val records = page(row)
                row = row.copy(received = row.received + records.size)
                dao.savePage(row, records, saved)
                progress(state.copy(message="Записей получено ${row.received} из ${row.points + row.marks}"))
            }
            if (dao.deletedForBackup(device, row.hike)) return
            val msg = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, row.revision, row.hike, row.ended, 0)
            check(dao.publishArchive(row, HikeStateRow(device, row.hike, row.revision, Codec.encode(msg)))) {
                "Архив содержит повторяющиеся записи"
            }
            imported(row.hike)
        }
        // A lost ACK repeats only VERIFIED, never the download.
        check(command(ArchiveWire.VERIFIED, row))
        check(dao.acknowledgeArchive(device, row.hike, row.revision, row.ended, row.points, row.marks) == 1)
    }

    suspend fun run(current: Long?): Set<Long> {
        progress(state)
        val entries = linkedMapOf<Long, Pair<Int, ArchiveRow>>()
        var cursor = 0L
        while (true) {
            val reply = exchange(ArchiveWire.LIST, cursor) { response(ArchiveWire.LIST) }
            val b = reply.body
            check(b.remaining() == 18)
            val kind = b.u8()
            val row = ArchiveRow(device, reply.hike, ended=b.u32(), revision=b.u32(), points=b.int,
                marks=b.int, received=0, complete=false, acknowledged=false)
            state = state.copy(lowSpace=b.u8())
            progress(state)
            if (kind == 0 && reply.hike == 0L) break
            // A directory/card error has no usable cursor. Abort before any mutations.
            check(reply.hike > cursor)
            if (kind != ArchiveWire.LIST_FAILED) {
                check(kind in 1..3 && row.points >= 0 && row.marks >= 0 &&
                    row.points.toLong() + row.marks <= Int.MAX_VALUE)
            }
            entries[row.hike] = kind to row
            cursor = row.hike
        }

        // A recurring inventory can contain thousands of unchanged hikes. Fetch immutable
        // receipts in batches below SQLite's variable limit. All exceptions still take
        // the normal path, including any tombstone, pending deletion or changed revision.
        val settled = mutableSetOf<Long>()
        if (entries.size > 1) {
            for (ids in entries.keys.chunked(512)) {
                for (saved in dao.settledArchives(device, ids)) {
                    val pair = entries[saved.hike] ?: continue
                    if (pair.first == 1 && saved.copy(received=0, complete=false, acknowledged=false) == pair.second) {
                        settled += saved.hike
                    }
                }
            }
        }

        // Absence or automatic eviction is never authority to remove a local copy.
        val downloads = mutableListOf<ArchiveRow>()
        var failed = false
        for ((hike, pair) in entries) {
            if (hike in settled) continue
            val (kind, row) = pair
            // Keep the ID in the inventory so no legacy fallback targets it.
            if (kind == ArchiveWire.LIST_FAILED) {
                failed = true
                continue
            }
            val pending = dao.deletion(device, hike)
            if (pending?.deleted == true) continue
            if (kind == 2 || pending != null) {
                if (current == hike) continue
                val local = dao.archive(device, hike)
                if (local != null && (local.revision != row.revision || local.ended != row.ended)) {
                    failed = true
                    continue
                }
                if (kind == 2) deleted(hike) else if (!delete(row)) failed = true
            } else if (kind == 1) downloads.add(row)
        }
        state = state.copy(total=downloads.size + settled.size, completed=settled.size,
            message="Синхронизация походов")
        for (row in downloads.asReversed()) {
            progress(state)
            try {
                download(row)
                state = state.copy(completed=state.completed+1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.vabugeode.app.log.AppLog.w("SYNC", "Поход ${row.hike} не подтверждён: ${e.message}")
                failed = true
            }
        }
        val pending = dao.pendingDeletionCount(device)
        progress(state.copy(
            active = false, complete = !failed && pending == 0,
            message = when {
                pending > 0 -> "Ожидают удаления: $pending. Проверьте связь и архив прибора"
                failed -> "Архив загружен не полностью"
                else -> "Синхронизация завершена"
            },
        ))
        return entries.keys
    }
}
