package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeSnapshotTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: StoreDb
    private lateinit var file: File
    private val device = "AA:BB:CC:DD:EE:FF"
    private val restored = "restored:$device"
    private val dao get() = db.dao()

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build()
        file = File.createTempFile("backup", ".polymer", context.cacheDir)
    }

    @After fun close() {
        db.close()
        file.delete()
    }

    private suspend fun seed(): Long {
        val recorder = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        recorder.restart(historyMin = 20, day = LocalDate.now().minusDays(1), live = false)
        val hike = recorder.hikeStartUtcSec
        val points = recorder.recorded().first
        dao.putPoints(points.map { PointRow(device, hike, it.timeUtc, Codec.encode(it)) })
        dao.putPoints(listOf(PointRow(VIRTUAL_ID, hike, points.first().timeUtc, Codec.encode(points.first()))))
        dao.putMarks(listOf(MarkRow(device, hike, 1, Codec.encode(MarkMsg(1, hike, 1, null, null, "А")))))
        val end = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, hike, hike + 1200, 0)
        dao.putHikeState(HikeStateRow(device, hike, 1, Codec.encode(end)))
        dao.putHike(HikeRow(device, hike, "Поход"))
        context.getSharedPreferences("hike-notes", 0).edit().putString("$device/$hike", "Залив").apply()
        return hike
    }

    @Test fun roundTripSkipsExistingAndRestoresMetadataOnce() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val hike = seed()
        val count = dao.points(device, hike).size
        dao.includeAchievementHike(device, hike)
        assertEquals(1, snapshot.save(file).hikes)
        assertEquals(1, snapshot.restore(file, true).existing)
        dao.removeSelection(device, hike)
        dao.deleteHike(device, hike)
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(count, dao.points(restored, hike).size)
        assertEquals(1, dao.marks(restored, hike).size)
        assertTrue(dao.isAchievementHike(restored, hike))
        assertEquals(hike, dao.latestHikeState(restored)?.hike)
        assertEquals("Поход", dao.hikeNames().first().single().name)
        assertEquals("Залив", context.getSharedPreferences("hike-notes", 0).getString("$restored/$hike", null))
    }

    @Test fun deletedRequiresConsentAndTombstoneSurvives() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val hike = seed()
        snapshot.save(file)
        dao.confirmDeletion(device, hike, localOnly = true)
        assertEquals(1, snapshot.restore(file, false).deleted)
        assertTrue(dao.points(restored, hike).isEmpty())
        assertEquals(1, snapshot.restore(file, true).added)
        assertTrue(dao.deletedForBackup(device, hike))
        assertTrue(dao.points(device, hike).isEmpty())
    }

    @Test fun rejectCorruptionAndOversizeBeforeWriting() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val hike = seed()
        snapshot.save(file)
        dao.deleteHike(device, hike)
        file.writeBytes(file.readBytes().also { it[9] = 0 })
        assertTrue(runCatching { snapshot.restore(file, true) }.isFailure)
        assertTrue(dao.points(restored, hike).isEmpty())
        val target = ByteArrayOutputStream()
        assertTrue(runCatching { BackupFile.copy(ByteArray(5).inputStream(), target, 4) }.isFailure)
        assertEquals(0, target.size())
    }

    @Test fun rotationKeepsThreeDistinctCopies() = runBlocking {
        val dir = File(context.cacheDir, "rotate").apply { mkdirs() }
        try {
            for (i in listOf(1, 2, 3, 4, 4)) {
                val temp = File(dir, "pending.tmp")
                BackupFile.write(temp) { writeInt(i) }
                HikeBackups.rotate(temp)
            }
            val files = dir.listFiles().orEmpty().filter { it.extension == "polymer" }.sortedBy { it.name }
            assertEquals(listOf(2, 3, 4), files.map { BackupFile.readVerified(it) { readInt() } })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun validChecksumMalformedBodyRollsBack() = runBlocking {
        val hike = 123456L
        BackupFile.write(file) {
            writeInt(1)
            writeUTF(device)
            writeLong(hike)
            writeUTF("A")
            writeUTF("")
            writeBoolean(false)
            val state = Codec.encode(HikeStateMsg(HikeStateMsg.ENDED, 0, 1, hike, hike + 60, 0))
            writeInt(state.size)
            write(state)
            writeInt(0)
            writeInt(-1)
        }
        assertTrue(runCatching { HikeSnapshot(context, db).restore(file, true) }.isFailure)
        assertNull(dao.latestHikeState(restored))
    }

    @Test fun restoredJournalAndNewDeviceSamplesSurviveSecondTransfer() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val h = seed()
        val original = dao.points(device, h)
        val notes = context.getSharedPreferences("hike-notes", 0)
        snapshot.save(file)
        dao.deleteHike(device, h)
        notes.edit().clear().commit()
        assertEquals(1, snapshot.restore(file, false).added)
        dao.includeAchievementHike(restored, h)
        dao.putPoints(original.take(1))
        dao.putMarks(listOf(MarkRow(device, h, 2, Codec.encode(MarkMsg(2, h+2, 1, null, null, "Б")))))
        assertEquals(1, snapshot.save(file).hikes)
        db.clearAllTables()
        notes.edit().clear().commit()
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals("Поход", dao.hikeNames().first().single().name)
        assertEquals("Залив", notes.getString("$restored/$h", null))
        assertTrue(dao.isAchievementHike(restored, h))
        assertEquals(original.size, dao.points(restored, h).size)
        assertEquals(listOf(1, 2), dao.marks(restored, h).map { it.id })
        assertNotNull(dao.latestHikeState(restored))
    }

    @Test fun importedPhotoSurvivesRestoreThenSyncAndSecondTransfer() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val h = seed()
        val pts = dao.points(device,h)
        val photos = context.getSharedPreferences("journal-photos", 0)
        val source = File(context.cacheDir, "source.png")
        source.outputStream().use {
            android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        photos.edit().putString("$device/$h", android.net.Uri.fromFile(source).toString()).commit()
        assertEquals(0, snapshot.save(file).missingPhotos)
        db.clearAllTables()
        photos.edit().clear().commit()
        assertEquals(1, snapshot.restore(file,false).added)
        assertNotNull(photos.getString("$restored/$h", null))
        dao.putPoints(pts)
        assertEquals(0, snapshot.save(file).missingPhotos)
        db.clearAllTables()
        photos.edit().clear().commit()
        assertEquals(1, snapshot.restore(file,false).added)
        val uri = android.net.Uri.parse(photos.getString("$restored/$h", null)!!)
        assertArrayEquals(source.readBytes(), context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun differentLocalJournalsRemainSeparateAcrossTransfers() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val h = seed()
        val pts = dao.points(device, h)
        snapshot.save(file)
        dao.deleteHike(device, h)
        snapshot.restore(file, false)
        dao.putPoints(pts)
        dao.putHike(HikeRow(device, h, "Новый дневник"))
        assertEquals(2, snapshot.save(file).hikes)
        assertEquals(2, snapshot.restore(file, false).existing)
        assertEquals(2, snapshot.save(file).hikes)
        db.clearAllTables()
        assertEquals(2, snapshot.restore(file, false).added)
        assertEquals(setOf("Новый дневник", "Поход"), dao.hikeNames().first().map { it.name }.toSet())
        assertEquals(2, snapshot.save(file).hikes)
        assertEquals(2, snapshot.restore(file, false).existing)
    }

    @Test fun deviceSyncBeforeRestoreDoesNotHideAnArchivedJournal() = runBlocking {
        val snapshot = HikeSnapshot(context, db)
        val h = seed()
        snapshot.save(file)
        dao.deleteHikeName(device, h)
        context.getSharedPreferences("hike-notes", 0).edit().clear().commit()
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals("Поход", dao.hikeNames().first().single { it.device == restored }.name)
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(1, snapshot.save(file).hikes)
    }

    @Test fun explicitReimportClearsOnlyTheLocalTombstone() = runBlocking {
        val h = seed()
        val s = HikeSnapshot(context, db)
        s.save(file)
        dao.confirmDeletion(device, h, localOnly = true)
        assertEquals(1, s.restore(file, true).added)
        assertTrue(dao.confirmDeletion(restored, h))
        assertEquals(1, s.restore(file, false).deleted)
        assertEquals(1, s.restore(file, true).added)
        assertFalse(dao.deletedForBackup(restored, h))
        assertTrue(dao.deletedForBackup(device, h))
        dao.includeAchievementHike(restored, h)
        assertTrue(dao.isAchievementHike(restored, h))
    }

    @Test fun partialDeviceAndRestoredTracksCanBeRecoveredWithoutOverwriting() = runBlocking {
        val s = HikeSnapshot(context, db)
        val h = seed()
        val pts = dao.points(device, h)
        s.save(file)
        dao.deletePoints(device, h)
        dao.putPoints(pts.take(1))
        assertEquals(1, s.restore(file, false).added)
        assertEquals(1, dao.points(device, h).size)
        assertEquals(pts.size, dao.points(restored, h).size)
        dao.deletePoints(restored,h)
        dao.putHike(HikeRow(restored,h,"Своё название"))
        assertEquals(1, s.restore(file, false).added)
        assertEquals(pts.size, dao.points(restored, h).size)
        assertEquals("Своё название", dao.hikeNames().first().single { it.device == restored }.name)
        assertEquals(1, s.restore(file, false).existing)
    }

    @Test fun cancellableDeletionAndLegacyNameStillExport() = runBlocking {
        val h = seed()
        val title = "Я".repeat(MAX_HIKE_TITLE + 1)
        dao.putHike(HikeRow(device, h, title))
        dao.queueDeletion(DeletionRow(device,h,false,false))
        val s = HikeSnapshot(context, db)
        val saved = s.save(file)
        assertEquals(1, saved.hikes)
        assertEquals(1, saved.shortenedNames)
        assertEquals(title, dao.hikeNames().first().single().name)
        db.clearAllTables()
        assertEquals(1, s.restore(file, false).added)
        assertEquals(MAX_HIKE_TITLE, dao.hikeNames().first().single().name.length)
    }
}
