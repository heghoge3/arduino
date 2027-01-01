package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeSummaryCacheTest {
    private val app = RuntimeEnvironment.getApplication()
    private val start = 1_790_000_000L

    private fun point(id: String, offset: Long, steps: Long, temp: Double, anchor: Boolean = false): PointRow {
        val message = PointMsg(start + offset, if (anchor) 60.0 else null, if (anchor) 30.0 else null,
            0, false, 0, null, null, temp, temp, 50.0, 1000.0, 0.0, null, 4000, 80, 0, null, steps, 0.0, 0.0, anchor)
        return PointRow(id, start, start + offset, Codec.encode(message))
    }
    private fun mark(text: String) =
        MarkRow("A", start, 1, Codec.encode(MarkMsg(1, start + 45, 1, null, null, text)))

    @Test fun lateMarkReplacementAndNewAnchorRefreshOnlyTheirHike() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, StoreDb::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.dao()
            dao.putPoints(listOf(point("A", 0, 0, 10.0), point("A", 60, 100, 12.0), point("B", 0, 0, 8.0)))
            val cache = HikeSummaryCache(dao)
            suspend fun summaries(stride: Int = 75) =
                cache.summaries(dao.hikeKeys().first(), emptyList(), stride).associateBy { it.device }
            val original = summaries()
            assertEquals(.075, original.getValue("A").km, .0001)
            assertEquals(0, original.getValue("A").marks)
            dao.putMarks(listOf(mark("first")))
            val marked = summaries()
            assertEquals(1, marked.getValue("A").marks)
            dao.putMarks(listOf(mark("changed")))
            val changed = summaries()
            assertNotEquals(marked.getValue("A").contentRevision, changed.getValue("A").contentRevision)
            assertEquals("changed", dao.loadMarks("A", start).single().text)
            dao.putPoints(listOf(point("A", 60, 80, 19.0, anchor = true)))
            val updated = summaries()
            assertSame(original.getValue("B"), updated.getValue("B"))
            val current = updated.getValue("A")
            assertEquals(2, current.points)
            assertEquals(.06, current.km, .0001)
            assertEquals(19.0, current.tempMax, .01)
            assertEquals(com.vabugeode.app.model.PositionSource.START, dao.loadTrack("A", start).last().src)
            assertEquals(.064, summaries(80).getValue("A").km, .0001)
            dao.deleteHike("A", start)
            assertFalse(summaries().containsKey("A"))
            dao.addMissingPoints(listOf(point("A", 0, 0, 9.0), point("A", 60, 50, 17.0)))
            dao.addMissingMarks(listOf(mark("restored")))
            val restored = summaries().getValue("A")
            assertTrue(restored.contentRevision > current.contentRevision)
            assertEquals(.0375, restored.km, .0001)
            assertEquals(1, restored.marks)
        } finally { db.close() }
    }

    @Test fun migrationFromSevenKeepsHikesAndStartsAtTheFirstLogHole() = runBlocking {
        val name = "synthetic-" + UUID.randomUUID() + ".db"
        val fixture = Room.databaseBuilder(app, StoreDb::class.java, name).allowMainThreadQueries().build()
        try {
            val dao = fixture.dao()
            dao.putPoints(listOf(point("A", 0, 0, 18.0)))
            dao.putMarks(listOf(mark("kept")))
            dao.putGadgetLog(listOf("A" to 10L, "A" to 12L, "B" to 97L, "B" to 98L).map { (id, seq) ->
                GadgetLogRow(id, seq, 0, 0, 0, false, 0, "test")
            })
            // Restore the version 7 schema on this isolated synthetic fixture.
            fixture.openHelper.writableDatabase.apply {
                execSQL("DROP TABLE hike_content")
                execSQL("DROP TABLE log_sync")
                execSQL("DROP INDEX index_gadget_log_timeMs_seq")
                version = 7
            }
        } finally { fixture.close() }
        val db = Room.databaseBuilder(app, StoreDb::class.java, name)
            .addMigrations(MIGRATION_7_8).allowMainThreadQueries().build()
        try {
            val dao = db.dao()
            assertEquals(10L, dao.logThrough("A"))
            assertEquals(98L, dao.logThrough("B"))
            assertEquals(4, dao.gadgetLogSize())
            assertEquals(1, dao.hikeKeys().first().single().n)
            assertEquals("kept", dao.loadMarks("A", start).single().text)
            assertEquals(18.0, dao.loadTrack("A", start).single().tempRaw, .01)
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }
}
