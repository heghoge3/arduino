package com.vabugeode.app.store

import androidx.room.Room
import com.vabugeode.app.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class ArchiveMergeTest {
    private val key = "a"
    private val start = 1_798_000_000L
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    private val dao get() = db.dao()
    private val sql get() = db.openHelper.writableDatabase

    @After fun close() = db.close()

    private fun point(i: Int, anchor: Boolean = false, value: Double = 20.0) =
        PointRow(key, start, start + i, Codec.encode(PointMsg(start + i, null, null, 0, false, 0,
            null, null, value, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0,
            startAnchor = anchor)))

    private fun mark(i: Int, text: String = "Точка") =
        MarkRow(key, start, i, Codec.encode(MarkMsg(i, start + i, 1, null, null, text)))

    private fun monitor() {
        sql.execSQL("CREATE TEMP TABLE writes (tableName TEXT)")
        for (t in listOf("points", "marks", "hike_content")) {
            sql.execSQL("CREATE TEMP TRIGGER count_$t AFTER INSERT ON $t BEGIN INSERT INTO writes VALUES ('$t'); END")
        }
    }

    private fun writes() = sql.query("SELECT COUNT(*) FROM writes").use { it.moveToNext(); it.getInt(0) }

    private suspend fun publish(points: List<PointRow>, marks: List<MarkRow> = emptyList()): Boolean {
        val records = points.mapIndexed { i, p ->
            val anchor = (Codec.decodeMsg(p.data) as PointMsg).startAnchor
            ArchiveRecord(key, start, i, 0, p.ts, anchor, p.data)
        } + marks.mapIndexed { i, m ->
            ArchiveRecord(key, start, i + points.size, 1, m.id.toLong(), false, m.data)
        }
        val row = ArchiveRow(key, start, 8, start + 7200, points.size, marks.size,
            records.size, complete = false, acknowledged = false)
        val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 8, start, row.ended, 0)
        dao.stageRecords(records)
        dao.saveArchive(row)
        return dao.publishArchive(row, HikeStateRow(key, start, 8, Codec.encode(state)))
    }

    @Test fun noWritesToPayloadOrRevisionIfEntireTrackWasAlreadyStored() = runBlocking {
        val points = List(4097) { point(it) }
        val marks = List(513) { mark(it) }
        dao.putPoints(points)
        dao.putMarks(marks)
        monitor()
        assertTrue(publish(points, marks))
        assertEquals(0, writes())
        assertTrue(dao.archive(key, start)!!.complete)
        assertEquals(0, dao.stagedCount(key, start))
        assertEquals(4097, dao.points(key, start).size)
        assertEquals(513, dao.marks(key, start).size)
        assertNotNull(dao.latestHikeState(key))
    }

    @Test fun sameSecondWinnerIsSelectedBeforeComparingToCurrentPayload() = runBlocking {
        dao.putPoints(listOf(point(0, true), point(1), point(2, true), point(3)))
        monitor()
        assertTrue(publish(listOf(point(0), point(0, true), point(1, true), point(1),
            point(2, true), point(2), point(3), point(3, true))))
        val points = dao.points(key, start)
        assertEquals(4, points.size)
        points.forEachIndexed { i, p -> assertArrayEquals(point(i, true).data, p.data) }
        assertEquals(3, writes())
    }

    @Test fun changedPacketsAreWrittenAndLocalExtrasSurvive() = runBlocking {
        dao.putPoints(listOf(point(0), point(1), point(2), point(5)))
        dao.putMarks(listOf(mark(1), mark(2), mark(4)))
        monitor()
        assertTrue(publish(listOf(point(0), point(1, value = 14.0), point(2)),
            listOf(mark(1), mark(2, "Привал"))))
        val points = dao.points(key, start)
        assertEquals(listOf(0L, 1L, 2L, 5L), points.map { it.ts - start })
        assertArrayEquals(point(1, value = 14.0).data, points[1].data)
        assertEquals(listOf(1, 2, 4), dao.marks(key, start).map { it.id })
        assertArrayEquals(mark(2, "Привал").data, dao.marks(key, start)[1].data)
        assertEquals(3, writes())
    }

    @Test fun freshRowsAndMarksInvalidateOnlyOnce() = runBlocking {
        monitor()
        assertTrue(publish(listOf(point(0), point(1), point(2)), listOf(mark(1), mark(2))))
        assertEquals(6, writes())
    }

    @Test fun badDuplicatesCannotPassPublicationOrOverwriteLiveReadings() = runBlocking {
        dao.putPoints(listOf(point(0)))
        monitor()
        assertFalse(publish(listOf(point(0), point(0, value = 14.0))))
        assertFalse(publish(listOf(point(0)), listOf(mark(1), mark(1, "Ошибка"))))
        assertArrayEquals(point(0).data, dao.points(key, start).single().data)
        assertEquals(0, writes())
    }
}
