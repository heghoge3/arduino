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
class TrackPublicationTest {
    private var reads = 0
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }
            .setQueryCallback({ sql, _ ->
                if (sql.trimStart().startsWith("SELECT", true) &&
                    listOf("archive_deletes", "track_sync", "points", "marks").any { sql.contains(it, true) }) reads++
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val start = 1_798_000_000L
    private val sql get() = db.openHelper.writableDatabase

    @After fun close() = db.close()

    private fun point(n: Int, id: String = "a", temp: Double = 20.0, anchor: Boolean = false) =
        PointRow(id, start, start + n, Codec.encode(PointMsg(start + n, null, null, 0, false, 0,
            null, null, temp, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0,
            startAnchor = anchor)))

    private fun mark(n: Int, id: String = "a", text: String = "Точка") =
        MarkRow(id, start, n, Codec.encode(MarkMsg(n, start + n, 1, null, null, text)))

    private fun checkpoint(n: Int, id: String = "a") = TrackSyncRow(id, start, start + n)

    private fun monitor() {
        sql.execSQL("CREATE TEMP TABLE writes (tableName TEXT)")
        for (t in listOf("points", "marks", "track_sync", "hike_content")) {
            sql.execSQL("CREATE TEMP TRIGGER count_$t AFTER INSERT ON $t BEGIN INSERT INTO writes VALUES ('$t'); END")
        }
        reads = 0
    }

    private fun writes() = sql.query("SELECT COUNT(*) FROM writes").use { it.moveToNext(); it.getInt(0) }

    @Test fun replayDoesNotRewriteSamplesMarksReceiptsOrCacheRevisions() = runBlocking {
        val points = List(4097) { point(it) }
        val marks = List(513) { mark(it) }
        dao.saveTrackSync(points, checkpoint(4096))
        dao.putMarks(marks)
        monitor()
        dao.saveTrackSync(points, checkpoint(4096))
        dao.putMarks(marks)
        assertEquals(0, writes())
        assertTrue("Unexpected per-record reads: $reads", reads <= 16)
        dao.saveTrackSync(points + point(6, temp = 11.0), checkpoint(4096))
        dao.putMarks(marks + mark(9, text = "Лагерь"))
        assertEquals(4, writes())
        assertArrayEquals(point(6, temp = 11.0).data, dao.points("a", start)[6].data)
        assertArrayEquals(mark(9, text = "Лагерь").data, dao.marks("a", start)[9].data)
    }

    @Test fun unchangedFinalBatchNeedsNoNewRevision() = runBlocking {
        dao.putPoints(listOf(point(1)))
        monitor()
        dao.putPoints(listOf(point(1, temp = 19.0), point(1)))
        assertEquals(0, writes())
    }

    @Test fun delayedMixedBatchCannotResurrectDeletedHikeOrDropAnotherDevice() = runBlocking {
        dao.putPoints(listOf(point(0)))
        assertTrue(dao.confirmDeletion("a", start, localOnly = true))
        dao.queueDeletion(DeletionRow("b", start, false, false))
        dao.saveTrackSync(listOf(point(1), point(2, "b"), point(3, "c")), checkpoint(1))
        dao.putMarks(listOf(mark(1), mark(2, "b"), mark(3, "c")))
        assertTrue(dao.points("a", start).isEmpty())
        assertTrue(dao.marks("a", start).isEmpty())
        assertNull(dao.trackSyncThrough("a", start))
        dao.cancelDeletion("b", start)
        for ((i, d) in listOf(2 to "b", 3 to "c")) {
            assertEquals(start + i, dao.points(d, start).single().ts)
            assertEquals(i, dao.marks(d, start).single().id)
        }
    }

    @Test fun retainedJournalIsNotOverwrittenByLateDataAfterRemoteDeletion() = runBlocking {
        dao.putPoints(listOf(point(1)))
        dao.putMarks(listOf(mark(1)))
        assertFalse(dao.confirmDeletion("a", start, hasJournal = true))
        dao.putPoints(listOf(point(1, temp = 3.0)))
        dao.putMarks(listOf(mark(1, text = "Старый пакет")))
        assertArrayEquals(point(1).data, dao.points("a", start).single().data)
        assertArrayEquals(mark(1).data, dao.marks("a", start).single().data)
    }

    @Test fun manualAnchorWinsAcrossAndInsideBatchesAndCanBeCorrected() = runBlocking {
        dao.putPoints(listOf(point(1, anchor = true), point(1), point(2, anchor = true)))
        dao.putPoints(listOf(point(2)))
        assertArrayEquals(point(1, anchor = true).data, dao.points("a", start)[0].data)
        assertArrayEquals(point(2, anchor = true).data, dao.points("a", start)[1].data)
        val changed = point(2, temp = 21.0, anchor = true)
        dao.putPoints(listOf(changed))
        assertArrayEquals(changed.data, dao.points("a", start)[1].data)
    }

    @Test fun checkpointFailureRollsBackAllRowsAndRevisions() = runBlocking {
        dao.saveTrackSync(listOf(point(0)), checkpoint(0))
        monitor()
        sql.execSQL("CREATE TEMP TRIGGER fail_sync BEFORE INSERT ON track_sync BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertTrue(runCatching {
            dao.saveTrackSync(listOf(point(0, temp = 8.0), point(1)), checkpoint(1))
        }.isFailure)
        assertEquals(0, writes())
        assertEquals(start, dao.trackSyncThrough("a", start))
        assertArrayEquals(point(0).data, dao.points("a", start).single().data)
    }
}
