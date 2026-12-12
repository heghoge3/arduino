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
private const val MAX_HIKES = 10_000
private const val MAX_POINTS = 250_000
private const val MAX_MARKS = 65_536
private const val MAX_PHOTO = 32 * 1024 * 1024
private const val PHOTO_FOLDER = "restored-photos"

internal class HikeSnapshot(private val context: Context, private val db: StoreDb) {
    private val dao = db.dao()
    private val notes = context.getSharedPreferences("hike-notes", 0)
    private val photos = context.getSharedPreferences("journal-photos", 0)
    data class Saved(val hikes: Int, val missingPhotos: Int)
    data class Restored(val added: Int, val existing: Int, val deleted: Int)
    private data class Attachment(val key: String, val note: String, var photo: Uri? = null)

    suspend fun save(file: File): Saved {
        val images = mutableListOf<String?>()
        var missing = 0
        BackupFile.write(file) {
            db.withTransaction {
                val states = dao.hikeStates().first().associateBy { it.device to it.hike }
                val names = dao.hikeNames().first().associateBy { it.device to it.hike }
                val keys = dao.hikeKeys().first().filter {
                    val state = states[it.device to it.hike]?.data
                    val ended = state != null && (Codec.decodeMsg(state) as HikeStateMsg).phase == HikeStateMsg.ENDED
                    it.device != VIRTUAL_ID && (it.n > 0 || ended) &&
                        (it.device.startsWith(RESTORED) || !dao.deletedForBackup(it.device, it.hike))
                }.sortedBy { it.device.startsWith(RESTORED) }
                    .distinctBy { it.device.removePrefix(RESTORED) to it.hike }
                require(keys.size <= MAX_HIKES)
                writeInt(keys.size)
                for (key in keys) {
                    val device = key.device
                    val hike = key.hike
                    val id = device to hike
                    writeUTF(device.removePrefix(RESTORED))
                    writeLong(hike)
                    writeUTF(names[id]?.name.orEmpty().also { require(it.length <= 1024) })
                    writeUTF(notes.getString("$device/$hike", null).orEmpty())
                    images += photos.getString("$device/$hike", null)
                    writeBoolean(dao.isAchievementHike(device, hike))
                    val state = states[id]?.data
                    // A snapshot of an unfinished track is historical and can never resume recording.
                    val ended = state?.takeIf { (Codec.decodeMsg(it) as HikeStateMsg).phase == HikeStateMsg.ENDED }
                    writePacket(ended ?: byteArrayOf())
                    require(key.n in 0..MAX_POINTS && (key.n > 0 || ended != null))
                    writeInt(key.n)
                    dao.points(device, hike).forEach { writePacket(it.data) }
                    val marks = dao.marks(device, hike)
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
        return Saved(images.size, missing)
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
                val present = dao.hikeKeys().first().map { it.device to it.hike }.toHashSet()
                val unique = hashSetOf<Pair<String, Long>>()
                BackupFile.readVerified(file) {
                    repeat(bounded(MAX_HIKES)) {
                        val original = readUTF()
                        require(original != VIRTUAL_ID && !original.startsWith(RESTORED) &&
                            original.matches(Regex("[a-zA-Z0-9:_.-]{1,100}")))
                        val hike = readLong().also { require(it in 1..0xffff_ffffL) }
                        require(unique.add(original to hike))
                        val device = RESTORED + original
                        val name = readUTF().also { require(it.length <= 1024) }
                        val note = readUTF().also { require(it.length <= 4000) }
                        val selected = readBoolean()
                        val add = when {
                            original to hike in present || device to hike in present -> { existing++; false }
                            !includeDeleted && (dao.deletedForBackup(original, hike) ||
                                dao.deletedForBackup(device, hike)) -> { deleted++; false }
                            else -> true
                        }
                        attachments += if (add) Attachment("$device/$hike", note) else null
                        val state = packet()
                        if (state.isNotEmpty()) {
                            val msg = Codec.decodeMsg(state) as HikeStateMsg
                            require(msg.phase == HikeStateMsg.ENDED && msg.hike == hike)
                            if (add) dao.putHikeState(HikeStateRow(device, hike, msg.revision, state))
                        }
                        val count = bounded(MAX_POINTS)
                        require(count > 0 || state.isNotEmpty())
                        var last = -1L
                        batches(count, add, {
                            val ts = (Codec.decodeMsg(it) as PointMsg).timeUtc
                            require(ts > last)
                            last = ts
                            PointRow(device, hike, ts, it)
                        }, dao::putPoints)
                        last = -1
                        batches(bounded(MAX_MARKS), add, {
                            val id = (Codec.decodeMsg(it) as MarkMsg).id
                            require(id > last)
                            last = id.toLong()
                            MarkRow(device, hike, id, it)
                        }, dao::putMarks)
                        if (add && name.isNotEmpty()) dao.putHike(HikeRow(device, hike, name))
                        if (add && selected) dao.includeAchievementHike(device, hike)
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
                        if (photo == null || attachment == null) continue
                        val suffix = requireNotNull(photo.photoExtension())
                        val named = File(photo.parentFile, photo.name + "." + suffix)
                        check(photo.renameTo(named))
                        staged += named
                        attachment.photo = FileProvider.getUriForFile(context, context.packageName + ".files", named)
                    }
                }
            }
            committed = true
            val added = attachments.filterNotNull()
            val noteEdit = notes.edit()
            val photoEdit = photos.edit()
            added.forEach {
                noteEdit.putString(it.key, it.note.ifEmpty { null })
                photoEdit.putString(it.key, it.photo?.toString())
            }
            noteEdit.apply()
            photoEdit.apply()
            return Restored(added.size, existing, deleted)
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
