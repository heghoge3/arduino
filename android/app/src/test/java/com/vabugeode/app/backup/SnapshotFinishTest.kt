package com.vabugeode.app.backup

import androidx.room.Room
import androidx.room.withTransaction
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
class SnapshotFinishTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var watch = false
    private var stateReads = 0
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, _ ->
                val query = sql.trimStart().lowercase()
                if (watch && query.startsWith("select") && "from hike_states" in query) stateReads++
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val file by lazy { File.createTempFile("finish", ".polymer", context.cacheDir) }
    private val source = "mountain"
    private val local = "restored:mountain"
    private val h = 1_798_000_000L

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun state(phase: Int, hike: Long = h, version: Long = 2L): HikeStateRow {
        val ended = phase == HikeStateMsg.ENDED
        val s = HikeStateMsg(phase, if (ended) HikeStateMsg.ARCHIVE else HikeStateMsg.SNAPSHOT,
            version, hike, if (ended) hike + 1200 else 0, 0)
        return HikeStateRow(source, hike, version, Codec.encode(s))
    }

    @Test fun anOlderPhoneStateDoesNotHideTheOnlyEndOfTheHike() = runBlocking {
        for (phase in listOf(HikeStateMsg.ACTIVE, HikeStateMsg.RECOVERY)) {
            db.clearAllTables()
            val p = PointMsg(h, null, null, 0, false, 0, null, null, 7.0, 6.0,
                50.0, 1000.0, null, null, 3800, 50, 0, null, 30, 0.0, 0.0)
            dao.putPoints(listOf(PointRow(source, h, h, Codec.encode(p))))
            val end = state(HikeStateMsg.ENDED)
            dao.putHikeState(end)
            assertEquals(1, snapshot.save(file).hikes)
            val previous = state(phase, version = 1)
            dao.putHikeState(previous)
            assertEquals(1, snapshot.restore(file, false).added)
            assertArrayEquals(end.data, dao.latestHikeState(local)!!.data)
            assertArrayEquals(previous.data, dao.latestHikeState(source)!!.data)
            assertArrayEquals(Codec.encode(p), dao.points(local, h).single().data)
            val keys = dao.hikeKeys().first()
            assertEquals(1, snapshot.restore(file, false).existing)
            assertEquals(keys, dao.hikeKeys().first())
            assertEquals(1, snapshot.save(file).hikes)
            db.clearAllTables()
            assertEquals(1, snapshot.restore(file, false).added)
            assertArrayEquals(end.data, dao.latestHikeState(local)!!.data)
        }
    }

    @Test fun metadataOnlyHikeStillRecoversItsEndWithoutMutatingTrackedState() = runBlocking {
        val end = state(HikeStateMsg.ENDED)
        dao.putHikeState(end)
        snapshot.save(file)
        val active = state(HikeStateMsg.ACTIVE, version = 1)
        dao.putHikeState(active)
        assertEquals(1, snapshot.restore(file, false).added)
        assertArrayEquals(active.data, dao.latestHikeState(source)!!.data)
        assertArrayEquals(end.data, dao.latestHikeState(local)!!.data)
        assertTrue(dao.points(local, h).isEmpty())
    }

    @Test fun existingEndsDoNotCauseDuplicatesOrOneStateReadPerHike() = runBlocking {
        val count = 41
        db.withTransaction {
            repeat(count) { i -> dao.putHikeState(state(HikeStateMsg.ENDED, h - i * 3600, i + 1L)) }
        }
        assertEquals(count, snapshot.save(file).hikes)
        dao.putHikeState(state(HikeStateMsg.ENDED, h, version = 500))
        watch = true
        assertEquals(count, snapshot.restore(file, false).existing)
        watch = false
        assertNull(dao.latestHikeState(local))
        assertEquals(500L, dao.latestHikeState(source)!!.revision)
        assertTrue("hike state reads = $stateReads", stateReads in 1..2)
    }
}
