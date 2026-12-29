package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SnapshotExportTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var monitor = false
    private val lookupSizes = mutableListOf<Int>()
    private val pageSizes = mutableListOf<Int>()
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, args ->
                val query = sql.lowercase().trimStart()
                if (monitor && (query.startsWith("select * from points ") || query.startsWith("select * from marks "))) {
                    if (" ts in (" in query) lookupSizes += args.size - 2
                    else pageSizes += if (" limit " in query) (args.last() as Number).toInt() else Int.MAX_VALUE
                }
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val file by lazy { File.createTempFile("export", ".polymer", context.cacheDir) }
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val start = 1_798_000_000L
    private val source = "device"
    private val local = "restored:device"

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun point(i: Int, id: String = source, temp: Double = 20.0) =
        PointRow(id, start, start + i, Codec.encode(PointMsg(start + i, null, null, 0, false, 0,
            null, null, temp, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0)))
    private fun mark(i: Int, id: String = source, text: String = "Точка") =
        MarkRow(id, start, i, Codec.encode(MarkMsg(i, start + i, 1, null, null, text)))

    private suspend fun roundTrip(lookups: List<Int> = emptyList()) {
        monitor = true
        assertEquals(1, snapshot.save(file).hikes)
        monitor = false
        db.clearAllTables()
        assertEquals(1, snapshot.restore(file, false).added)
        val rows = dao.points(local, start)
        val marks = dao.marks(local, start)
        assertEquals(1025, rows.size)
        assertEquals(513, marks.size)
        rows.forEachIndexed { i, row -> assertArrayEquals(point(i).data, row.data) }
        marks.forEachIndexed { i, row -> assertArrayEquals(mark(i).data, row.data) }
        assertEquals(listOf(512, 512, 1, 512, 1), pageSizes)
        assertEquals(lookups, lookupSizes)
    }

    @Test fun ordinaryExportBoundsEachRoomRead() = runBlocking {
        dao.putPoints(List(1025) { point(it) })
        dao.putMarks(List(513) { mark(it) })
        roundTrip()
    }

    @Test fun mergedExportKeepsPrimaryDataAcrossPageBoundaries() = runBlocking {
        dao.putPoints(List(513) { point(it * 2) })
        dao.putMarks(List(257) { mark(it * 2) })
        dao.putPoints(List(512) { point(it * 2 + 1, local) } + point(512, local, 13.0))
        dao.putMarks(List(256) { mark(it * 2 + 1, local) } + mark(512, local, "Локальная"))
        roundTrip(listOf(256, 256, 1))
    }

    @Test fun malformedPacketCannotReplaceAValidAutomaticCopy() = runBlocking {
        dao.putPoints(listOf(point(0), PointRow(source, start, start + 1, byteArrayOf(2, 5))))
        assertTrue(runCatching { snapshot.save(file) }.isFailure)
    }

    @Test fun mismatchedPointAndMarkKeysCannotPublishUnrestorableFile() = runBlocking {
        dao.putPoints(listOf(point(0), PointRow(source, start, start + 1, point(0).data)))
        assertTrue(runCatching { snapshot.save(file) }.isFailure)
        dao.putPoints(listOf(point(1)))
        dao.putMarks(listOf(mark(1), MarkRow(source, start, 2, mark(1).data)))
        assertTrue(runCatching { snapshot.save(file) }.isFailure)
    }

    @Test fun wrongEndingCannotPoisonOtherHikesInTheCopy() = runBlocking {
        dao.putPoints(listOf(point(0)))
        val end = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start + 1, start + 20, 0)
        dao.putHikeState(HikeStateRow(source, start, 1, Codec.encode(end)))
        assertTrue(runCatching { snapshot.save(file) }.isFailure)
    }
}
