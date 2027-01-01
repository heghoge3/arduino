package com.vabugeode.app.store

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class FreshPacketTest {
    private var reads = 0
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }
            .setQueryCallback({ sql, _ ->
                if (sql.trimStart().startsWith("SELECT", true) &&
                    listOf("archive_deletes", "points", "marks").any { sql.contains(it, true) }) reads++
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val sql get() = db.openHelper.writableDatabase

    @After fun close() = db.close()

    private fun point(i: Int, id: String = "a") = PointRow(id, 100, 100L + i, byteArrayOf(i.toByte()))
    private fun mark(i: Int, id: String = "a") = MarkRow(id, 100, i, byteArrayOf(i.toByte()))

    @Test fun ordinaryOneAtATimeTrafficDoesNotRequireSeparateSelects() = runBlocking {
        sql.execSQL("CREATE TEMP TABLE writes (tableName TEXT)")
        for (t in listOf("points", "marks", "hike_content")) {
            sql.execSQL("CREATE TEMP TRIGGER count_$t AFTER INSERT ON $t BEGIN INSERT INTO writes VALUES ('$t'); END")
        }
        reads = 0
        repeat(360) { i ->
            dao.putPoints(listOf(point(i)))
            if (i % 12 == 0) dao.putMarks(listOf(mark(i)))
        }
        assertEquals(0, reads)
        assertEquals(780, sql.query("SELECT COUNT(*) FROM writes").use { it.moveToNext(); it.getInt(0) })
        assertEquals(360, dao.points("a", 100).size)
        assertEquals(30, dao.marks("a", 100).size)
    }

    @Test fun sameKeysAreIsolatedAcrossDeletedPendingAndNormalDevices() = runBlocking {
        assertTrue(dao.confirmDeletion("a", 100, localOnly = true))
        dao.queueDeletion(DeletionRow("b", 100, false, false))
        for (d in listOf("a", "b", "c")) {
            dao.putPoints(listOf(point(1, d)))
            dao.putMarks(listOf(mark(1, d)))
        }
        dao.cancelDeletion("b", 100)
        assertTrue(dao.points("a", 100).isEmpty())
        assertTrue(dao.marks("a", 100).isEmpty())
        for (d in listOf("b", "c")) {
            assertEquals(101L, dao.points(d, 100).single().ts)
            assertEquals(1, dao.marks(d, 100).single().id)
        }
    }

    @Test fun revisionFailureRollsBackAFreshSinglePacket() = runBlocking {
        sql.execSQL("CREATE TEMP TRIGGER fail_rev BEFORE INSERT ON hike_content BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertTrue(runCatching { dao.putPoints(listOf(point(0))) }.isFailure)
        assertTrue(runCatching { dao.putMarks(listOf(mark(0))) }.isFailure)
        assertTrue(dao.points("a", 100).isEmpty())
        assertTrue(dao.marks("a", 100).isEmpty())
    }
}
