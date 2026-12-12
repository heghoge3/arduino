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
        dao.confirmDeletion(device, hike)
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
}
