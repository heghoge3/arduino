package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SnapshotGapsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build()
    }
    private val dao get() = db.dao()
    private val file by lazy { File.createTempFile("gaps", ".polymer", context.cacheDir) }
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val original = "tracker"
    private val local = "restored:tracker"
    private val start = 1_798_000_000L

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun point(n: Int, id: String = original, value: Double = 20.0): PointRow {
        val raw = Codec.encode(PointMsg(start + n, null, null, 0, false, 0, null, null,
            value, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0))
        return PointRow(id, start, start + n, raw)
    }

    private fun mark(n: Int, id: String = original, title: String = "Точка") =
        MarkRow(id, start, n, Codec.encode(MarkMsg(n, start + n, 1, null, null, title)))

    private suspend fun seed(points: Int = 3) {
        dao.putPoints(List(points) { point(it) })
        dao.putMarks(listOf(mark(1), mark(3)))
        val end = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, start + points, 0)
        dao.putHikeState(HikeStateRow(original, start, 1, Codec.encode(end)))
        snapshot.save(file)
    }

    private suspend fun revision() = dao.hikeKeys().first().single { it.device == local }.revision

    @Test fun missingLastKeyInEqualDeviceTrackRestoresExactPacketsAcrossBufferedPages() = runBlocking {
        seed(1025)
        dao.deletePoints(original, start)
        dao.putPoints(List(1024) { point(it, value = 5.0) } + point(1200))
        assertEquals(1, snapshot.restore(file, false).added)
        val restored = dao.points(local, start)
        assertEquals(1025, restored.size)
        restored.forEachIndexed { n, row -> assertArrayEquals(point(n).data, row.data) }
        assertEquals(start + 1200, dao.points(original, start).last().ts)
        assertEquals(1, snapshot.restore(file, false).existing)
    }

    @Test fun equalMarksWithDifferentIdsRestorePointsAndMissingMarkAsLocalCopy() = runBlocking {
        seed()
        dao.deleteMarks(original, start)
        dao.putMarks(listOf(mark(1), mark(4)))
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(listOf(1, 3), dao.marks(local, start).map { it.id })
        assertEquals(listOf(1, 4), dao.marks(original, start).map { it.id })
        assertEquals(3, dao.points(local, start).size)
    }

    @Test fun shorterBackupFillsBothLocalGapsWithoutTouchingLocalEdits() = runBlocking {
        seed()
        dao.deleteHike(original, start)
        dao.putPoints(listOf(point(0, local, 9.0), point(2, local), point(3, local), point(4, local)))
        dao.putMarks(listOf(mark(1, local, "Своя"), mark(2, local), mark(4, local)))
        dao.putHike(HikeRow(local, start, "Дневник"))
        val before = revision()
        assertEquals(1, snapshot.restore(file, false).added)
        val rows = dao.points(local, start)
        assertEquals((0L..4L).map { start + it }, rows.map { it.ts })
        assertArrayEquals(point(0, local, 9.0).data, rows.first().data)
        assertEquals(listOf(1, 2, 3, 4), dao.marks(local, start).map { it.id })
        assertArrayEquals(mark(1, local, "Своя").data, dao.marks(local, start).first().data)
        assertEquals("Дневник", dao.hikeNames().first().single().name)
        assertEquals(before + 1, revision())
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(before + 1, revision())
    }

    @Test fun endedReceiptIsRecoveredWhenAllPacketsExist() = runBlocking {
        seed()
        dao.deleteHikeState(original, start)
        assertEquals(1, snapshot.restore(file, false).added)
        assertNotNull(dao.latestHikeState(local))
        assertNull(dao.latestHikeState(original))
        assertEquals(1, snapshot.restore(file, false).existing)
    }

    @Test fun oneRevisionPerLargeImportAndNoChangesOnReplay() = runBlocking {
        seed(10_241)
        val before = dao.hikeKeys().first().single().revision
        dao.deleteHike(original, start)
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(10_241, dao.points(local, start).size)
        assertEquals(before + 1, revision())
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(before + 1, revision())
    }

    @Test fun seekingForLastMarkKeepsNextHikeAlignedAndPreservesLocalState() = runBlocking {
        seed(513)
        val earlier = start - 60
        dao.putPoints(listOf(PointRow(original, earlier, earlier, point(-60).data)))
        snapshot.save(file)
        dao.deleteMarks(original, start)
        dao.deleteHike(original, earlier)
        assertEquals(2, snapshot.restore(file, false).added)
        assertEquals(listOf(1, 3), dao.marks(local, start).map { it.id })
        assertEquals(earlier, dao.points(local, earlier).single().ts)
        dao.deleteHikeState(local, start)
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(start, dao.latestHikeState(local)?.hike)
        assertEquals(2, snapshot.restore(file, false).existing)
    }

    @Test fun missingMarksWithMalformedTailRollBackAllChanges() = runBlocking {
        seed()
        dao.deleteMarks(original, start)
        BackupFile.write(file) {
            writeInt(1)
            writeUTF(original)
            writeLong(start)
            writeUTF("")
            writeUTF("")
            writeBoolean(false)
            writeInt(0)
            writeInt(1)
            val pkt = point(0).data
            writeInt(pkt.size)
            write(pkt)
            writeInt(1)
            val pin = mark(1).data
            writeInt(pin.size)
            write(pin)
            writeInt(-1)
        }
        assertTrue(runCatching { snapshot.restore(file, false) }.isFailure)
        assertTrue(dao.points(local, start).isEmpty())
        assertTrue(dao.marks(local, start).isEmpty())
        assertEquals(3, dao.points(original, start).size)
    }

    @Test fun noRecoveryAcrossDeletionWithoutConsentEvenWithDisjointKeys() = runBlocking {
        seed()
        dao.putPoints(listOf(point(9, local)))
        assertTrue(dao.confirmDeletion(local, start, localOnly = true))
        dao.deleteMarks(original, start)
        assertEquals(1, snapshot.restore(file, false).deleted)
        assertTrue(dao.points(local, start).isEmpty())
        assertTrue(dao.deletedForBackup(local, start))
    }
}
