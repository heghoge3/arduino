package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import java.util.zip.CRC32
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class ArchivePublicationRaceTest {
    private val key = "device"
    private val start = 1_798_000_000L
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    private val dao get() = db.dao()
    private var verified = 0
    private var imported = 0
    private var complete = false
    private val later = ArchiveRow(key, start, 8, start + 80, 1, 0, 1, true, true)
    private val starts = mutableListOf<Int>()

    @After fun close() = db.close()

    private fun sample(n: Int) = Codec.encode(PointMsg(start + n, null, null, 0, false, 0,
        null, null, 20.0, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0))

    private suspend fun sync(points: Int = 33, interfere: suspend (ArchiveWire.Request) -> Unit = {}) {
        lateinit var session: ArchiveSession
        fun emit(bytes: ByteArray) = session.receive(ArchiveWire.reply(bytes)!!)
        session = ArchiveSession(dao, key, send = { data ->
            val r = ArchiveWire.parseRequest(data)!!
            interfere(r)
            when (r.op) {
                ArchiveWire.LIST -> emit(if (r.hike == 0L)
                    ArchiveWire.entry(r.token, start, 1, start + 50, 7, points, 0)
                    else ArchiveWire.entry(r.token, 0, 0))
                ArchiveWire.PAGE -> {
                    val first = r.arg.toInt()
                    starts += first
                    val count = minOf(ArchiveWire.PAGE_SIZE, points - first)
                    val crc = CRC32()
                    repeat(count) {
                        val raw = sample(first + it)
                        crc.update(raw)
                        emit(ArchiveWire.record(r.token, start, first + it, raw))
                    }
                    emit(ArchiveWire.end(r.token, start, first, count, crc.value))
                }
                ArchiveWire.VERIFIED -> {
                    verified++
                    emit(ArchiveWire.status(r.op, r.token, start, 0))
                }
            }
            true
        }, progress = { complete = it.complete }, deleted = {}, imported = { imported++ })
        session.run(null)
    }

    private suspend fun deleted() {
        assertTrue(dao.deletion(key, start)!!.deleted)
        assertNull(dao.archive(key, start))
        assertEquals(0, dao.stagedCount(key, start))
        assertTrue(dao.points(key, start).isEmpty())
    }

    @Test fun deletionDuringFirstPageLeavesNoOrphanedPrefix() = runTest {
        sync { if (it.op == ArchiveWire.PAGE && it.arg == 0L) dao.confirmDeletion(key, start, localOnly = true) }
        deleted()
        assertEquals(0, verified)
        assertEquals(0, imported)
    }

    @Test fun deletionDuringLastPageLeavesNoOrphanedTail() = runTest {
        sync { if (it.op == ArchiveWire.PAGE && it.arg == 32L) dao.confirmDeletion(key, start, localOnly = true) }
        deleted()
        assertEquals(0, verified)
    }

    @Test fun deletionDuringConfirmationCannotRestoreTheReceipt() = runTest {
        sync { if (it.op == ArchiveWire.VERIFIED) dao.confirmDeletion(key, start, localOnly = true) }
        deleted()
        assertEquals(1, verified)
        assertEquals(1, imported)
    }

    @Test fun changedReceiptStopsFirstAndLaterPages() = runTest {
        for (page in listOf(0L, 32L)) {
            db.clearAllTables()
            sync {
                if (it.op == ArchiveWire.PAGE && it.arg == page) {
                    dao.clearStage(key, start)
                    dao.saveArchive(later)
                }
            }
            assertEquals(later, dao.archive(key, start))
            assertEquals(0, dao.stagedCount(key, start))
            assertEquals(0, verified)
            assertFalse(complete)
        }
    }

    @Test fun cancelledDeletionResumesOnlyPreviouslyCommittedPages() = runTest {
        sync {
            if (it.op == ArchiveWire.PAGE && it.arg == 32L) {
                dao.queueDeletion(DeletionRow(key, start, false, false))
            }
        }
        assertEquals(32, dao.stagedCount(key, start))
        assertEquals(0, verified)
        dao.cancelDeletion(key, start)
        starts.clear()
        sync()
        assertEquals(listOf(32), starts)
        assertEquals(1, verified)
        assertEquals(33, dao.points(key, start).size)
    }

    @Test fun pageWriteFailureDoesNotAdvanceReceiptOrLosePrefix() = runTest {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TEMP TRIGGER fail_page BEFORE INSERT ON archive_stage
            WHEN NEW.seq=33 BEGIN SELECT RAISE(ABORT, 'no space'); END""")
        sync(34)
        assertEquals(32, dao.stagedCount(key, start))
        assertEquals(32, dao.archive(key, start)!!.received)
        assertEquals(0, verified)
        sql.execSQL("DROP TRIGGER fail_page")
        starts.clear()
        sync(34)
        assertEquals(listOf(32), starts)
        assertEquals(1, verified)
        assertEquals(34, dao.points(key, start).size)
    }

    @Test fun zeroSampleHikeStillPublishesItsEndingExactlyOnce() = runTest {
        sync(0)
        sync(0)
        assertTrue(complete)
        assertEquals(1, imported)
        assertEquals(1, verified)
        assertEquals(start, dao.latestHikeState(key)?.hike)
    }
}
