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

internal class HikeSnapshot(private val context: Context, private val db: StoreDb) {
    private val dao = db.dao()
    private val notes = context.getSharedPreferences("hike-notes", 0)
    private val photos = context.getSharedPreferences("journal-photos", 0)
    data class Saved(val hikes: Int, val missingPhotos: Int, val shortenedNames: Int = 0)
    data class Restored(val added: Int, val existing: Int, val deleted: Int)
    private data class Attachment(val key: String, val note: String, var photo: Uri? = null)

    private data class Entry(
        val key: HikeKey, val name: String, val note: String, val photo: String?,
        val selected: Boolean, val ended: ByteArray?, val other: String? = null,
        val original: String = key.device.removePrefix(RESTORED),
    ) {
        fun conflictsWith(local: Entry) =
            (name.isNotEmpty() && local.name.isNotEmpty() && name != local.name) ||
            (note.isNotEmpty() && local.note.isNotEmpty() && note != local.note) ||
            (photo != null && local.photo != null && photo != local.photo)

        fun merge(local: Entry) = copy(
            name = name.ifEmpty { local.name }, note = note.ifEmpty { local.note },
            photo = photo ?: local.photo, selected = selected || local.selected,
            ended = ended ?: local.ended, other = local.key.device,
        )
    }

    private fun localAlias(device: String) = "copy-" + java.util.UUID.nameUUIDFromBytes(device.toByteArray())

    private suspend fun entries(): List<Entry> {
        val states = dao.hikeStates().first().associateBy { it.device to it.hike }
        val names = dao.hikeNames().first().associateBy { it.device to it.hike }
        val selected = dao.achievementSelections().first().map { it.device to it.hike }.toSet()
        val groups = dao.hikeKeys().first().filter { it.device != VIRTUAL_ID }.mapNotNull { key ->
            val id = key.device to key.hike
            val path = "${key.device}/${key.hike}"
            val ended = states[id]?.data?.takeIf { (Codec.decodeMsg(it) as HikeStateMsg).phase == HikeStateMsg.ENDED }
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
            if (!primary.conflictsWith(local)) {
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
                    writeUTF(entry.original)
                    writeLong(hike)
                    // Older clients accepted arbitrarily long names. Keep the original in Room.
                    if (entry.name.length > MAX_HIKE_TITLE) shortened++
                    writeUTF(entry.name.take(MAX_HIKE_TITLE).dropLastWhile { it.isHighSurrogate() })
                    writeUTF(entry.note)
                    images += entry.photo
                    writeBoolean(entry.selected)
                    writePacket(entry.ended ?: byteArrayOf())
                    val points = if (other == null) dao.points(device, hike) else dao.backupPoints(device, other, hike)
                    require(points.size <= MAX_POINTS && (points.isNotEmpty() || entry.ended != null))
                    writeInt(points.size)
                    points.forEach { writePacket(it.data) }
                    val marks = if (other == null) dao.marks(device, hike) else dao.backupMarks(device, other, hike)
                    require(marks.size <= MAX_MARKS)
                    writeInt(marks.size)
                    marks.forEach { writePacket(it.data) }
                }
                val unlocks = dao.achievementUnlocks()
                require(unlocks.size <= 1024)
                writeInt(unlocks.size)
                unlocks.forEach { writeUTF(it.id); writeLong(it.unlockedMs); writeLong(it.seenMs) }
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
        try {
            BackupFile.verify(file)
            db.withTransaction {
                val present = dao.hikeKeys().first().associateBy { it.device to it.hike }
                val names = dao.hikeNames().first().associate { (it.device to it.hike) to it.name }
                // Reopening our own export must not import the second journal a second time.
                val pairedAliases = present.keys.filter { (id, hike) ->
                    id.startsWith(RESTORED) && (id.removePrefix(RESTORED) to hike) in present
                }.map { (id, hike) -> localAlias(id) to hike }.toSet()
                val unique = hashSetOf<Pair<String, Long>>()
                BackupFile.readVerified(file) {
                    repeat(bounded(MAX_HIKES)) {
                        val original = readUTF()
                        require(original != VIRTUAL_ID && !original.startsWith(RESTORED) &&
                            original.matches(Regex("[a-zA-Z0-9:_.-]{1,100}")))
                        val hike = readLong().also { require(it in 1..0xffff_ffffL) }
                        require(unique.add(original to hike))
                        val device = RESTORED + original
                        val name = readUTF().also { require(it.length <= MAX_HIKE_TITLE) }
                        val note = readUTF().also { require(it.length <= 4000) }
                        val selected = readBoolean()
                        val state = packet()
                        val end = if (state.isEmpty()) null else (Codec.decodeMsg(state) as HikeStateMsg).also {
                            require(it.phase == HikeStateMsg.ENDED && it.hike == hike)
                        }
                        val count = bounded(MAX_POINTS)
                        require(count > 0 || end != null)
                        val local = present[device to hike]
                        val source = present[original to hike]
                        val blocked = local == null && !includeDeleted &&
                            ((source == null && dao.deletedForBackup(original, hike)) || dao.deletedForBackup(device, hike))
                        // Never overwrite a device row. A longer backup may recover a partial sync
                        // into the local namespace. For an existing local copy only fill gaps.
                        val missingJournal = source != null && local == null && (
                            (name.isNotEmpty() && name != names[original to hike]) ||
                            (note.isNotEmpty() && note != notes.getString("$original/$hike", null)) ||
                            (selected && !dao.isAchievementHike(original, hike))
                        )
                        val add = !blocked && local == null && (original to hike) !in pairedAliases &&
                            (source == null || count > source.n || missingJournal)
                        val extend = local != null && count > local.n
                        if (add) {
                            dao.clearRestoredDeletion(device, hike)
                            if (end != null) dao.putHikeState(HikeStateRow(device, hike, end.revision, state))
                            if (name.isNotEmpty()) dao.putHike(HikeRow(device, hike, name))
                        }
                        attachments += if (add) Attachment("$device/$hike", note) else null
                        var last = -1L
                        batches(count, add || extend, {
                            val ts = (Codec.decodeMsg(it) as PointMsg).timeUtc
                            require(ts > last)
                            last = ts
                            PointRow(device, hike, ts, it)
                        }, dao::addMissingPoints)
                        val marks = bounded(MAX_MARKS)
                        val extendMarks = local != null && marks > dao.markCount(device, hike)
                        last = -1
                        batches(marks, add || extend || extendMarks, {
                            val id = (Codec.decodeMsg(it) as MarkMsg).id
                            require(id > last)
                            last = id.toLong()
                            MarkRow(device, hike, id, it)
                        }, dao::addMissingMarks)
                        if (add && selected && !dao.isAchievementHike(original, hike)) {
                            dao.includeAchievementHike(device, hike)
                        }
                        when {
                            blocked -> deleted++
                            !add && !extend && !extendMarks -> existing++
                        }
                    }
                    val known = dao.achievementUnlocks().map { it.id }.toSet()
                    val unlocks = List(bounded(1024)) {
                        val id = readUTF().also { require(it.length in 1..128) }
                        AchievementUnlock(id, readLong(), readLong()).also {
                            require(it.unlockedMs >= 0 && it.seenMs >= 0)
                        }
                    }
                    if (attachments.any { it != null }) dao.putAchievementUnlocks(unlocks.filter { it.id !in known })
                    val buffer = ByteArray(64 * 1024)
                    for (attachment in attachments) {
                        var remaining = bounded(MAX_PHOTO)
                        if (remaining == 0) continue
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
                    }
                }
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
            return Restored(attachments.size - existing - deleted, existing, deleted)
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

    private suspend fun <T> DataInputStream.batches(
        count: Int, add: Boolean, decode: (ByteArray) -> T, insert: suspend (List<T>) -> Unit,
    ) {
        for (start in 0 until count step 512) {
            val rows = List(minOf(512, count - start)) { decode(packet()) }
            if (add) insert(rows)
        }
    }
}
