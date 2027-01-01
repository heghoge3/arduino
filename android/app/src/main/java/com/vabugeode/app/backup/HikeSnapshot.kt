package com.vabugeode.app.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.flow.first
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

private const val RESTORED = "restored:"
internal const val MAX_HIKE_TITLE = 1024
private const val MAX_HIKES = 10_000
private const val MAX_POINTS = 250_000
private const val MAX_MARKS = 65_536
private const val MAX_PHOTO = 32 * 1024 * 1024
private const val PHOTO_FOLDER = "restored-photos"

private val formattedPointLimit by lazy {
    String.format(java.util.Locale.US, "%,d", MAX_POINTS).replace(',', '\u00a0')
}

internal class TooManyHikePoints(restoring: Boolean) : IllegalArgumentException() {
    val explanation: String
    init {
        val problem = "В одном походе больше $formattedPointLimit точек."
        explanation = if (restoring) "Восстановление отменено. $problem Данные на телефоне сохранены."
            else "Копия не создана. $problem Прежние копии сохранены."
    }
}

// Only a changed pair whose upper bound exceeds the limit needs a union count.
// Wait until the photos arrive, as different journals are exported separately.
internal class ImportPointLimit {
    private val checks = mutableListOf<suspend () -> Boolean>()

    fun record(devicePoints: Int, restoredPoints: Int, extraIfCombined: suspend () -> Int) {
        val remaining = MAX_POINTS - devicePoints
        if (restoredPoints > remaining) checks += {
            remaining < 0 || restoredPoints > MAX_POINTS || extraIfCombined() > remaining
        }
    }

    suspend fun exceeded() = checks.any { it() }
}

internal fun backupPointCount(count: Int, restoring: Boolean): Int {
    require(count >= 0)
    if (count > MAX_POINTS) throw TooManyHikePoints(restoring)
    return count
}

internal class HikeSnapshot(private val context: Context, private val db: StoreDb) {
    private val dao = db.dao()
    private val notes = context.getSharedPreferences("hike-notes", 0)
    private val photos = context.getSharedPreferences("journal-photos", 0)
    data class Saved(val hikes: Int, val missingPhotos: Int, val shortenedNames: Int = 0)
    data class Restored(val added: Int, val existing: Int, val deleted: Int, val tooLargeForBackup: Boolean = false) {
        fun summary(): String {
            val status = buildString {
                append("Восстановлено $added")
                if (!tooLargeForBackup || existing > 0) append(" · уже есть $existing")
                if (!tooLargeForBackup || deleted > 0) append(" · пропущено удалённых $deleted")
            }
            return if (tooLargeForBackup) "$status\nВ походе более $formattedPointLimit точек.\nНовую копию создать нельзя." else status
        }
    }
    private class Attachment(
        val key: String, val note: String, var photo: Uri? = null,
        val restoreWithPhoto: (suspend () -> Unit)? = null,
    )

    private data class Journal(val name: String, val note: String, val photo: String?) {
        fun conflictsWith(local: Journal) =
            (name.isNotEmpty() && local.name.isNotEmpty() && name != local.name) ||
            (note.isNotEmpty() && local.note.isNotEmpty() && note != local.note) ||
            (photo != null && local.photo != null && photo != local.photo)
    }

    private data class Entry(
        val key: HikeKey, val name: String, val note: String, val photo: String?,
        val selected: Boolean, val ended: ByteArray?, val other: String? = null,
        val original: String = key.device.removePrefix(RESTORED),
    ) {
        val journal get() = Journal(name, note, photo)

        fun merge(local: Entry) = copy(
            name = name.ifEmpty { local.name }, note = note.ifEmpty { local.note },
            photo = photo ?: local.photo, selected = selected || local.selected,
            ended = ended ?: local.ended, other = local.key.device,
        )
    }

    // Reject metadata the reader cannot reopen before rotating a known-good copy.
    private val sourcePattern = Regex("[a-zA-Z0-9:_.-]{1,100}")
    private fun checkSource(id: String) {
        require(id != VIRTUAL_ID && !id.startsWith(RESTORED) && id.matches(sourcePattern))
    }
    private fun checkHike(hike: Long) = require(hike in 1..0xffff_ffffL)
    private fun checkNote(note: String) = require(note.length <= 4000)
    private fun checkUnlock(unlock: AchievementUnlock) {
        require(unlock.id.length in 1..128 && unlock.unlockedMs >= 0 && unlock.seenMs >= 0)
    }

    private fun localAlias(device: String) = "copy-" + java.util.UUID.nameUUIDFromBytes(device.toByteArray())

    private suspend fun entries(): List<Entry> {
        val states = dao.hikeStates().first().associateBy { it.device to it.hike }
        val names = dao.hikeNames().first().associateBy { it.device to it.hike }
        val selected = dao.achievementSelections().first().map { it.device to it.hike }.toSet()
        val groups = dao.hikeKeys().first().filter { it.device != VIRTUAL_ID }.mapNotNull { key ->
            val id = key.device to key.hike
            val path = "${key.device}/${key.hike}"
            val ended = states[id]?.data?.takeIf {
                val state = Codec.decodeMsg(it) as HikeStateMsg
                if (state.phase == HikeStateMsg.ENDED) require(state.hike == key.hike)
                state.phase == HikeStateMsg.ENDED
            }
            // Pending deletions and locally retained journals are still real records.
            if (key.n == 0 && ended == null) null else Entry(
                key, names[id]?.name.orEmpty(), notes.getString(path, null).orEmpty(),
                photos.getString(path, null), id in selected, ended,
            )
        }.groupBy { it.original to it.key.hike }
        val result = mutableListOf<Entry>()
        for ((_, versions) in groups) {
            if (versions.size == 1) {
                result += versions.single()
                continue
            }
            val primary = versions.single { !it.key.device.startsWith(RESTORED) }
            val local = versions.single { it.key.device.startsWith(RESTORED) }
            if (!primary.journal.conflictsWith(local.journal)) {
                result += primary.merge(local)
            } else {
                // Preserve independent edits as two local entries within the existing file format.
                var alias = localAlias(local.key.device)
                while (alias to local.key.hike in groups) alias = localAlias(alias)
                result += primary
                result += local.copy(original = alias)
            }
        }
        return result
    }

    // Firmware can append a manual start in the same second as a sample
    // without GPS. Keep all sensor readings and any pre-existing position.
    private fun PointRow.completesStart(old: PointRow): Boolean {
        if (data.contentEquals(old.data) || !isAnchor()) return false
        val current = Codec.decodeMsg(old.data) as? PointMsg ?: return false
        val manual = Codec.decodeMsg(data) as PointMsg
        if (current.startAnchor || current.lat != null || current.lon != null || current.src != 0 ||
            manual.spoof || manual.uncertain ||
            (manual.lat ?: return false) !in -90.0..90.0 || (manual.lon ?: return false) !in -180.0..180.0) return false
        val height = current.altitude ?: manual.altitude?.takeIf { it.relativeM != null }
        return current.copy(startAnchor = true, lat = manual.lat, lon = manual.lon, altitude = height) == manual
    }

    // With a smaller MTU the same measurement arrives without its nine-byte
    // altitude extension. Never splice samples or replace a conflicting value.
    private fun PointRow.completes(short: PointRow): Boolean {
        if (short.data.size != Proto.POINT_SIZE || data.size != Proto.POINT_ALT_SIZE) return completesStart(short)
        if (!short.data.indices.all { short.data[it] == data[it] }) return completesStart(short)
        return (Codec.decodeMsg(data) as PointMsg).altitude?.relativeM != null
    }

    private suspend fun completePointKeys(
        device: String, hike: Long, rows: List<PointRow>, matched: (Int) -> Unit,
    ): List<Long> {
        val times = rows.map { it.ts }
        if (rows.none { it.data.size == Proto.POINT_ALT_SIZE || it.isAnchor() }) {
            return dao.existingPointKeys(device, hike, times).also { matched(it.size) }
        }
        val current = dao.pointBatch(device, hike, times).associateBy { it.ts }
        // An altitude or start repair replaces a row and adds no new key.
        matched(current.size)
        return rows.mapNotNull { incoming ->
            val saved = current[incoming.ts] ?: return@mapNotNull null
            saved.ts.takeUnless { incoming.completes(saved) }
        }
    }

    // A paged anti-join scans the unconsumed local tail again on each page
    // when both tracks have the same keys. Each input now reads at most N rows
    // after the last emitted key. Their first N distinct keys form this page.
    private suspend fun <T : Any> backupPage(
        device: String, other: String?, size: Int, key: (T) -> Long,
        page: suspend (String) -> List<T>, choose: (T, T) -> T,
    ): List<T> {
        val primary = page(device)
        if (other == null) return primary
        val local = page(other)
        var a = 0
        var b = 0
        return List(size) {
            val left = primary.getOrNull(a)
            val right = local.getOrNull(b)
            when {
                left == null -> local[b++]
                right == null || key(left) < key(right) -> primary[a++]
                key(right) < key(left) -> local[b++]
                else -> choose(primary[a++], local[b++])
            }
        }
    }

    // Keyset paging keeps the heap bounded on multi-day hikes. Validate the exact
    // packet keys accepted by restore before an automatic export enters rotation.
    private suspend fun <T> DataOutputStream.writeRecords(
        count: Int, page: suspend (Long, Int) -> List<T>, key: (T) -> Long, bytes: (T) -> ByteArray,
        decodedKey: (ByteArray) -> Long,
    ) {
        writeInt(count)
        var last = -1L
        for (start in 0 until count step 512) {
            val size = minOf(512, count - start)
            val batch = page(last, size)
            check(batch.size == size)
            for (record in batch) {
                val raw = bytes(record)
                val id = key(record)
                require(id > last && decodedKey(raw) == id)
                writePacket(raw)
                last = id
            }
        }
    }

    suspend fun save(file: File): Saved {
        val images = mutableListOf<String?>()
        var missing = 0
        var shortened = 0
        BackupFile.write(file) {
            db.withTransaction {
                val entries = entries()
                require(entries.size <= MAX_HIKES)
                writeInt(entries.size)
                for (entry in entries) {
                    val device = entry.key.device
                    val other = entry.other
                    val hike = entry.key.hike
                    checkSource(entry.original)
                    checkHike(hike)
                    checkNote(entry.note)
                    writeUTF(entry.original)
                    writeLong(hike)
                    // Older clients accepted arbitrarily long names. Keep the original in Room.
                    if (entry.name.length > MAX_HIKE_TITLE) shortened++
                    writeUTF(entry.name.take(MAX_HIKE_TITLE).dropLastWhile { it.isHighSurrogate() })
                    writeUTF(entry.note)
                    images += entry.photo
                    writeBoolean(entry.selected)
                    writePacket(entry.ended ?: byteArrayOf())
                    val points = entry.key.n + (other?.let { dao.extraPoints(device, it, hike) } ?: 0)
                    backupPointCount(points, restoring = false)
                    require(points > 0 || entry.ended != null)
                    writeRecords(points, { after, n ->
                        backupPage(device, other, n, PointRow::ts,
                            { dao.backupPoints(it, null, hike, after, n) }) { p, q -> if (q.completes(p)) q else p }
                    }, PointRow::ts, PointRow::data) { (Codec.decodeMsg(it) as PointMsg).timeUtc }
                    val marks = dao.markCount(device, hike) + (other?.let { dao.extraMarks(device, it, hike) } ?: 0)
                    require(marks in 0..MAX_MARKS)
                    writeRecords(marks, { after, n ->
                        backupPage(device, other, n, { it.id.toLong() },
                            { dao.backupMarks(it, null, hike, after, n) }) { m, _ -> m }
                    }, { it.id.toLong() }, MarkRow::data) { (Codec.decodeMsg(it) as MarkMsg).id.toLong() }
                }
                val unlocks = dao.achievementUnlocks()
                require(unlocks.size <= 1024)
                writeInt(unlocks.size)
                unlocks.forEach {
                    checkUnlock(it)
                    writeUTF(it.id)
                    writeLong(it.unlockedMs)
                    writeLong(it.seenMs)
                }
            }
            // SAF providers may be slow or offline. Do not block Room while reading photos.
            images.forEach { uri ->
                if (uri == null) writeInt(0)
                else {
                    val image = File.createTempFile("photo", ".tmp", context.cacheDir)
                    try {
                        val ok = runCatching {
                            checkNotNull(context.contentResolver.openInputStream(Uri.parse(uri))).use { source ->
                                image.outputStream().use { BackupFile.copy(source, it, MAX_PHOTO.toLong()) }
                            }
                            image.photoExtension() != null
                        }.getOrDefault(false)
                        if (ok) {
                            writeInt(image.length().toInt())
                            image.inputStream().use { it.copyTo(this) }
                        } else {
                            missing++
                            writeInt(0)
                        }
                    } finally { image.delete() }
                }
            }
        }
        BackupFile.verify(file)
        return Saved(images.size, missing, shortened)
    }

    suspend fun restore(file: File, includeDeleted: Boolean): Restored {
        val attachments = mutableListOf<Attachment?>()
        val staged = mutableListOf<File>()
        var existing = 0
        var deleted = 0
        var committed = false
        val pointLimit = ImportPointLimit()
        var tooLargeForBackup = false
        try {
            BackupFile.verify(file)
            db.withTransaction {
                val present = dao.hikeKeys().first().associateBy { it.device to it.hike }
                val names = dao.hikeNames().first().associate { (it.device to it.hike) to it.name }
                val states = dao.hikeStates().first().associateBy { it.device to it.hike }
                fun journal(device: String, hike: Long) = Journal(
                    names[device to hike].orEmpty(), notes.getString("$device/$hike", null).orEmpty(),
                    photos.getString("$device/$hike", null),
                )
                // Reopening our own export must not import the second journal a second time.
                val pairedAliases = present.keys.filter { (id, hike) ->
                    id.startsWith(RESTORED) && (id.removePrefix(RESTORED) to hike) in present
                }.map { (id, hike) -> localAlias(id) to hike }.toSet()
                val unique = hashSetOf<Pair<String, Long>>()
                BackupFile.readVerified(file) {
                    repeat(bounded(MAX_HIKES)) {
                        val original = readUTF().also(::checkSource)
                        val hike = readLong().also(::checkHike)
                        require(unique.add(original to hike))
                        val device = RESTORED + original
                        val name = readUTF().also { require(it.length <= MAX_HIKE_TITLE) }
                        val note = readUTF().also(::checkNote)
                        val selected = readBoolean()
                        val state = packet()
                        val end = if (state.isEmpty()) null else (Codec.decodeMsg(state) as HikeStateMsg).also {
                            require(it.phase == HikeStateMsg.ENDED && it.hike == hike)
                        }
                        val count = backupPointCount(readInt(), restoring = true)
                        require(count > 0 || end != null)
                        val local = present[device to hike]
                        val source = present[original to hike]
                        val blocked = local == null && !includeDeleted &&
                            ((source == null && dao.deletedForBackup(original, hike)) || dao.deletedForBackup(device, hike))
                        // A longer log can still be missing keys from a shorter backup.
                        // Preserve the original and never overwrite a local edit on conflict.
                        val missingJournal = source != null && local == null && (
                            (name.isNotEmpty() && name != names[original to hike]) ||
                            (note.isNotEmpty() && note != notes.getString("$original/$hike", null)) ||
                            (selected && !dao.isAchievementHike(original, hike))
                        )
                        val skip = blocked || (local == null && (original to hike) in pairedAliases)
                        // This phone may still have the ACTIVE or RECOVERY snapshot from
                        // before a second phone finished the same hike. Never change that state.
                        val missingEnd = !skip && end != null && if (local != null) {
                            device to hike !in states
                        } else {
                            val current = states[original to hike]?.let { Codec.decodeMsg(it.data) as? HikeStateMsg }
                            current?.phase != HikeStateMsg.ENDED || current.hike != hike
                        }
                        var mode = when {
                            skip -> ImportMode.SKIP
                            local != null -> ImportMode.MERGE
                            source == null || count > source.n || missingJournal || missingEnd -> ImportMode.COPY
                            else -> ImportMode.COMPARE
                        }
                        val start = if (mode == ImportMode.COMPARE) offset() else 0L
                        var restoredPoints = (local?.n ?: 0) + count
                        val changed = readTrack(count, original, device, hike, mode) { matched ->
                            if (mode == ImportMode.MERGE) restoredPoints -= matched
                        }
                        if (mode == ImportMode.COMPARE && changed) {
                            seek(start)
                            mode = ImportMode.COPY
                            readTrack(count, original, device, hike, mode)
                        }
                        val add = mode == ImportMode.COPY
                        suspend fun createLocal() {
                            dao.clearRestoredDeletion(device, hike)
                            if (name.isNotEmpty()) dao.putHike(HikeRow(device, hike, name))
                            if (end != null) dao.putHikeState(HikeStateRow(device, hike, end.revision, state))
                            if (selected && !dao.isAchievementHike(original, hike)) {
                                dao.includeAchievementHike(device, hike)
                            }
                        }
                        if (add) createLocal()
                        else if (missingEnd) {
                            dao.putHikeState(HikeStateRow(device, hike, end.revision, state))
                        }
                        if (changed) dao.touchHikes(listOf(HikeContent(device, hike)))
                        val path = "$device/$hike"
                        attachments += when {
                            add -> Attachment(path, note)
                            // The legacy format stores all photos after all tracks. A device
                            // sync may have supplied every sample, but not the only photo.
                            mode == ImportMode.COMPARE && !photos.contains("$original/$hike") ->
                                Attachment(path, note) {
                                    val resume = offset()
                                    seek(start)
                                    if (readTrack(count, original, device, hike, ImportMode.COPY)) {
                                        dao.touchHikes(listOf(HikeContent(device, hike)))
                                    }
                                    seek(resume)
                                    createLocal()
                                    existing--
                                }
                            else -> null
                        }
                        if (changed) {
                            val attachment = attachments.last()
                            pointLimit.record(source?.n ?: 0, restoredPoints) {
                                val current = journal(device, hike)
                                val imported = if (attachment == null) current else Journal(
                                    name.ifEmpty { current.name }, note, attachment.photo?.toString(),
                                )
                                if (journal(original, hike).conflictsWith(imported)) 0
                                else dao.extraPoints(original, device, hike)
                            }
                        }
                        when {
                            blocked -> deleted++
                            !add && !changed && !missingEnd -> existing++
                        }
                    }
                    val known = dao.achievementUnlocks().map { it.id }.toSet()
                    val unlocks = List(bounded(1024)) {
                        AchievementUnlock(readUTF(), readLong(), readLong()).also(::checkUnlock)
                    }
                    val buffer = ByteArray(64 * 1024)
                    for ((index, attachment) in attachments.withIndex()) {
                        var remaining = bounded(MAX_PHOTO)
                        if (remaining == 0) {
                            if (attachment?.restoreWithPhoto != null) attachments[index] = null
                            continue
                        }
                        val photo = attachment?.let {
                            val dir = File(context.filesDir, PHOTO_FOLDER).apply { mkdirs() }
                            File.createTempFile("photo", ".img", dir).also { staged += it }
                        }
                        photo?.outputStream().use { target ->
                            while (remaining > 0) {
                                val n = minOf(buffer.size, remaining)
                                readFully(buffer, 0, n)
                                target?.write(buffer, 0, n)
                                remaining -= n
                            }
                        }
                        if (photo == null) continue
                        val suffix = requireNotNull(photo.photoExtension())
                        val named = File(photo.parentFile, photo.name + "." + suffix)
                        check(photo.renameTo(named))
                        staged += named
                        attachment.photo = FileProvider.getUriForFile(context, context.packageName + ".files", named)
                        attachment.restoreWithPhoto?.invoke()
                    }
                    if (attachments.any { it != null }) dao.putAchievementUnlocks(unlocks.filter { it.id !in known })
                }
                tooLargeForBackup = pointLimit.exceeded()
                // Only previously absent local keys. Persist links before publishing rows in Room.
                // A stopped import can then be retried without an existing row blocking its journal.
                val added = attachments.filterNotNull()
                if (added.isNotEmpty()) {
                    val noteEdit = notes.edit()
                    val photoEdit = photos.edit()
                    added.forEach {
                        noteEdit.putString(it.key, it.note.ifEmpty { null })
                        photoEdit.putString(it.key, it.photo?.toString())
                    }
                    check(noteEdit.commit() && photoEdit.commit())
                }
            }
            committed = true
            return Restored(attachments.size - existing - deleted, existing, deleted, tooLargeForBackup)
        } finally {
            if (!committed) staged.forEach { it.delete() }
        }
    }

    private fun File.photoExtension(): String? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth.toLong() * options.outHeight > 200_000_000L) return null
        return android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(options.outMimeType) ?: "img"
    }

    private fun DataOutputStream.writePacket(data: ByteArray) {
        require(data.size <= 512)
        writeInt(data.size)
        write(data)
    }

    private fun DataInputStream.bounded(max: Int) = readInt().also { require(it in 0..max) }
    private fun DataInputStream.packet() = ByteArray(bounded(512)).also { readFully(it) }

    private enum class ImportMode { SKIP, COPY, COMPARE, MERGE }

    /** Validate every packet, including skipped entries. COPY and MERGE only write local keys. */
    private suspend fun DataInputStream.readTrack(
        count: Int, original: String, device: String, hike: Long, mode: ImportMode,
        matched: (Int) -> Unit = {},
    ): Boolean {
        val against = if (mode == ImportMode.COMPARE) original else device
        var last = -1L
        val points = batches(count, mode, { raw ->
            val ts = (Codec.decodeMsg(raw) as PointMsg).timeUtc
            require(ts > last)
            last = ts
            PointRow(device, hike, ts, raw)
        }, PointRow::ts, { completePointKeys(against, hike, it, matched) }) { rows ->
            // The transaction keeps the comparison and this local-only write together.
            if (mode == ImportMode.MERGE) dao.replacePoints(rows) else dao.insertMissingPoints(rows)
        }
        last = -1
        val marks = batches(bounded(MAX_MARKS), mode, { raw ->
            val id = (Codec.decodeMsg(raw) as MarkMsg).id
            require(id > last)
            last = id.toLong()
            MarkRow(device, hike, id, raw)
        }, MarkRow::id, { dao.existingMarkKeys(against, hike, it.map(MarkRow::id)) }, dao::insertMissingMarks)
        return points || marks
    }

    private suspend fun <T, K> DataInputStream.batches(
        count: Int, mode: ImportMode, decode: (ByteArray) -> T, key: (T) -> K,
        existing: suspend (List<T>) -> List<K>, insert: suspend (List<T>) -> Unit,
    ): Boolean {
        var changed = false
        for (start in 0 until count step 512) {
            val rows = List(minOf(512, count - start)) { decode(packet()) }
            if (mode == ImportMode.SKIP || (mode == ImportMode.COMPARE && changed)) continue
            if (mode == ImportMode.COPY) {
                insert(rows)
            } else {
                val found = existing(rows)
                if (found.size == rows.size) continue
                if (mode == ImportMode.MERGE) {
                    val keys = found.toHashSet()
                    insert(rows.filterNot { key(it) in keys })
                }
            }
            changed = true
        }
        return changed
    }
}
