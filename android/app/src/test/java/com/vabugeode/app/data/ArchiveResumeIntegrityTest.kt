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
class ArchiveResumeIntegrityTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val dbName = "archive-resume-test.db"
    private val key = "test"
    private val start = 1_798_000_000L
    private var points = 31
    private val marks = 3
    private var verified = 0
    private val requests = mutableListOf<Int>()
    private lateinit var db: StoreDb
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.databaseBuilder(context, StoreDb::class.java, dbName).allowMainThreadQueries()
            .setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    private fun reopen() {
        db.close()
        open()
    }
    @After fun close() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private fun raw(i: Int) = Codec.encode(when {
        i < points -> PointMsg(start + i, null, null, 0, false, 0, null, null, 20.0, 20.0,
            50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0,
            startAnchor = i == 0,
            altitude = if (i % 2 == 0) null else PointAltitude(1.0, 2.0, 3.0, 0, 2, null))
        else -> MarkMsg(i - points + 1, start + i, 1, null, null, "Метка")
    })

    private suspend fun sync(stopAt: Int = -1): Boolean {
        var complete = false
        lateinit var session: ArchiveSession
        fun emit(bytes: ByteArray) = session.receive(ArchiveWire.reply(bytes)!!)
        session = ArchiveSession(dao, key, send = { bytes ->
            val r = ArchiveWire.parseRequest(bytes)!!
            when (r.op) {
                ArchiveWire.LIST -> emit(if (r.hike == 0L)
                    ArchiveWire.entry(r.token, start, 1, start + points + marks, 1, points, marks)
                    else ArchiveWire.entry(r.token, 0, 0))
                ArchiveWire.PAGE -> {
                    val first = r.arg.toInt()
                    if (first == stopAt) return@ArchiveSession false
                    requests += first
                    val count = minOf(ArchiveWire.PAGE_SIZE, points + marks - first)
                    val crc = CRC32()
                    repeat(count) {
                        val packet = raw(first + it)
                        crc.update(packet)
                        emit(ArchiveWire.record(r.token, start, first + it, packet))
                    }
                    emit(ArchiveWire.end(r.token, start, first, count, crc.value))
                }
                ArchiveWire.VERIFIED -> {
                    verified++
                    emit(ArchiveWire.status(r.op, r.token, start, 0))
                }
            }
            true
        }, progress = { complete = it.complete }, deleted = {}, imported = {})
        session.run(null)
        return complete
    }

    private suspend fun corrupt(sql: String) {
        assertFalse(sync(stopAt = 32))
        assertEquals(32, dao.stagedCount(key, start))
        db.openHelper.writableDatabase.execSQL("UPDATE archive_stage SET $sql")
        reopen()
        requests.clear()
        assertTrue(sync())
        assertEquals(listOf(0, 32), requests)
        assertEquals(1, verified)
        dao.points(key, start).forEachIndexed { n, point ->
            assertEquals(start + n, point.ts)
            assertArrayEquals(raw(n), point.data)
        }
        assertEquals(points, dao.points(key, start).size)
        assertEquals(listOf(1, 2, 3), dao.marks(key, start).map { it.id })
    }

    @Test fun brokenPacketIsNotPublishedAfterRestart() = runTest { corrupt("data=X'0205' WHERE seq=7") }
    @Test fun changedTimestampCannotMisplaceASample() = runTest { corrupt("recordKey=77 WHERE seq=8") }
    @Test fun changedAnchorCannotOverrideAnotherPoint() = runTest { corrupt("anchor=0 WHERE seq=0") }
    @Test fun wrongKindCannotDropARecordSilently() = runTest { corrupt("kind=8 WHERE seq=3") }
    @Test fun wrongMarkIdCannotMoveAMark() = runTest { corrupt("recordKey=77 WHERE seq=31") }
    @Test fun damagedMarkCannotAuthorizeCleanup() = runTest { corrupt("data=X'0204' WHERE seq=31") }

    @Test fun multipleStopsKeepExactPrefixAndDoNotRequestItAgain() = runTest {
        points = 4097
        for (next in listOf(512, 2048, 4096)) {
            assertFalse(sync(stopAt = next))
            assertEquals(0, verified)
            assertEquals(next, dao.stagedCount(key, start))
            assertTrue(dao.points(key, start).isEmpty())
            reopen()
        }
        assertTrue(sync())
        assertEquals((0..4096 step 32).toList(), requests)
        assertEquals(1, verified)
        val rows = dao.points(key, start)
        assertEquals(points, rows.size)
        rows.forEachIndexed { i, point -> assertArrayEquals(raw(i), point.data) }
        assertEquals(3, dao.marks(key, start).size)
        assertEquals(0, dao.stagedCount(key, start))
        assertTrue(dao.archive(key, start)!!.acknowledged)
    }
}
