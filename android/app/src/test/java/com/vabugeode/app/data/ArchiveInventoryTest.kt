package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class ArchiveInventoryTest {
    private val key = "a"
    private val first = 1_798_000_000L
    private var reads = 0
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }
            .setQueryCallback({ sql, _ ->
                if (sql.trimStart().startsWith("SELECT", true) &&
                    sql.contains("archive_", true)) reads++
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val requests = mutableListOf<ArchiveWire.Request>()
    private var last = ArchiveProgress()
    private var progressEvents = 0
    private val removed = mutableListOf<Long>()

    @After fun close() = db.close()

    private fun receipt(n: Int) = ArchiveRow(key, first + n, 3, first + n + 60,
        0, 0, 0, complete = true, acknowledged = true)

    private fun seed(count: Int) {
        db.runInTransaction {
            val sql = db.openHelper.writableDatabase
            repeat(count) { n ->
                val row = receipt(n)
                sql.execSQL("INSERT INTO archive_sync VALUES (?,?,?,?,0,0,0,1,1)",
                    arrayOf(key, row.hike, row.revision, row.ended))
                val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE,
                    row.revision, row.hike, row.ended, 0)
                sql.execSQL("INSERT INTO hike_states VALUES (?,?,?,?)",
                    arrayOf(key, row.hike, row.revision, Codec.encode(state)))
            }
        }
    }

    private suspend fun sync(count: Int, remoteDelete: Long = -1) {
        lateinit var session: ArchiveSession
        fun emit(bytes: ByteArray) = session.receive(ArchiveWire.reply(bytes)!!)
        session = ArchiveSession(dao, key, send = { data ->
            val r = ArchiveWire.parseRequest(data)!!
            requests += r
            if (r.op == ArchiveWire.LIST) {
                val n = if (r.hike == 0L) 0 else (r.hike - first + 1).toInt()
                val row = receipt(n)
                emit(if (n < count) ArchiveWire.entry(r.token, row.hike,
                    if (row.hike == remoteDelete) 2 else 1, row.ended, row.revision, 0, 0)
                    else ArchiveWire.entry(r.token, 0, 0))
            } else emit(ArchiveWire.status(r.op, r.token, r.hike, 0))
            true
        }, progress = { progressEvents++; last = it }, deleted = { removed += it; dao.confirmDeletion(key, it) },
            imported = { fail("Unexpected reimport of $it") })
        reads = 0
        assertEquals(count, session.run(null).size)
    }

    @Test fun matchingReceiptsRequireBatchesInsteadOfTwoReadsPerHike() = runTest {
        val n = 1201
        seed(n)
        sync(n)
        assertTrue(last.complete)
        assertEquals(n, last.completed)
        assertEquals(n, last.total)
        assertEquals(n + 1, requests.size)
        assertTrue(requests.all { it.op == ArchiveWire.LIST })
        assertEquals(4, reads)
        assertEquals(n + 3, progressEvents)
    }

    @Test fun mixedDirectoryStillHandlesDeletionRevisionAndUnconfirmedReceipt() = runTest {
        seed(65)
        dao.queueDeletion(DeletionRow(key, first + 5, false, false))
        dao.queueDeletion(DeletionRow("b", first + 6, false, false))
        dao.saveArchive(receipt(7).copy(acknowledged = false))
        dao.saveArchive(receipt(8).copy(revision = 4))
        sync(65, first + 9)
        assertFalse(last.complete)
        assertEquals(setOf(first + 5, first + 9), removed.toSet())
        assertEquals(listOf(first + 5), requests.filter { it.op == ArchiveWire.DELETE }.map { it.hike })
        assertEquals(listOf(first + 7), requests.filter { it.op == ArchiveWire.VERIFIED }.map { it.hike })
        assertTrue(dao.archive(key, first + 7)!!.acknowledged)
        assertEquals(4L, dao.archive(key, first + 8)!!.revision)
        assertEquals(1, dao.pendingDeletionCount("b"))
    }

    @Test fun malformedReceiptCannotBeCountedAsComplete() = runTest {
        seed(32)
        dao.saveArchive(receipt(1).copy(received = 1))
        dao.saveArchive(receipt(2).copy(complete = false))
        sync(32)
        assertFalse(last.complete)
        assertEquals(30, last.completed)
        assertTrue(requests.all { it.op == ArchiveWire.LIST })
    }
}
