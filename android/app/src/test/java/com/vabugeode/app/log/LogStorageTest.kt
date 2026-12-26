package com.vabugeode.app.log

import androidx.room.Room
import com.vabugeode.app.store.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogStorageTest {
    private val app = RuntimeEnvironment.getApplication()
    private lateinit var db: StoreDb
    private val dao get() = db.dao()
    private val now = 1_800_000_000_000L

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(app, StoreDb::class.java).allowMainThreadQueries().build()
    }
    @After fun close() = db.close()

    private fun gadget(seq: Long, time: Long = now, level: Int = 2, device: String = "A") =
        GadgetLogRow(device, seq, time, 0, level, true, 1, "device-$device-$seq")
    private fun phone(time: Long, level: Int = 2, text: String = "app") =
        AppLogRow(timeMs = time, level = level, tag = "test", text = text)

    @Test fun dailyCountsAreIndependentOfFeedSizeDeviceAndClockBoundary() = runBlocking {
        val yesterday = now - 86_400_000L
        dao.putAppLog(listOf(phone(yesterday, 0), phone(yesterday + 1, 0), phone(now + 1, 1)))
        dao.putGadgetLog(listOf(gadget(1, yesterday + 1, 1), gadget(2, now, 0, "B"), gadget(3, 0, 1)))
        dao.putAppLog(List(2999) { phone(now) })
        dao.putGadgetLog(List(2999) { gadget(it + 4L) })
        for (n in 2999..3001) {
            assertEquals(LogProblems(1, 1), dao.logProblems("A", now))
            assertEquals(LogProblems(2, 0), dao.logProblems("B", now))
            assertEquals(LogProblems(1, 0), dao.logProblems(null, now))
            assertEquals(1, dao.appLogFlow(3000, true).first().count { it.timeMs == yesterday + 1 })
            assertEquals(listOf(1L), dao.gadgetLogFlow("A", true, 3000).first().filter { it.timeMs > 0 }.map { it.seq })
            dao.putAppLog(listOf(phone(now)))
            dao.putGadgetLog(listOf(gadget(10_000L + n)))
        }
        assertEquals(LogProblems(0, 1), dao.logProblems("A", now + 1))
    }

    @Test fun smallConcurrentWritesStayBoundedAndExportDoesNotBuildABigString() = runBlocking {
        dao.putGadgetLog(List(49_999) { gadget(it + 1L) })
        val first = async(Dispatchers.IO) {
            repeat(10) { dao.putGadgetLog(listOf(gadget(50_000L + it))) }
        }
        val second = async(Dispatchers.IO) {
            repeat(10) { batch -> dao.putGadgetLog(List(10) { gadget(50_010L + batch * 10 + it) }) }
        }
        first.await()
        second.await()
        assertEquals(50_000, dao.gadgetLogSize())
        val file = LogText.writeFile(app.cacheDir, db, null, ZoneOffset.UTC)
        assertEquals(50_000, file.useLines { lines -> lines.count { it.contains("device-A-") } })
        assertEquals(50_109L, dao.maxLogSeq("A"))
    }

    @Test fun filteredSnapshotAndFullExportHaveDifferentContentsAndUniqueFiles() = runBlocking {
        val dir = File(app.cacheDir, "logs").apply { mkdirs() }
        val old = File(dir, "vabugeode-log-old.txt").apply { writeText("old"); setLastModified(1000L) }
        val keep = File(dir, "other.txt").apply { writeText("other"); setLastModified(1000L) }
        val address = "AA:BB:CC:DD:EE:FF"
        dao.putAppLog(listOf(phone(now, 0, "failed $address"), phone(now, 2, "regular")))
        dao.putGadgetLog(listOf(gadget(1), gadget(1, device = "B")))
        val visible = dao.appLogFlow(3000, true).first().map(LogText::fromApp)
        val filtered = LogText.writeFile(app.cacheDir, db, visible, ZoneOffset.UTC)
        val saved = filtered.readBytes()
        val full = LogText.writeFile(app.cacheDir, db, null, ZoneOffset.UTC)
        assertNotEquals(filtered, full)
        assertArrayEquals(saved, filtered.readBytes())
        assertFalse(old.exists())
        assertTrue(keep.exists())
        val text = filtered.readText()
        assertTrue(text.contains("failed"))
        assertFalse(text.contains(address))
        assertFalse(text.contains("device-"))
        assertFalse(text.contains("regular"))
        assertFalse(text.contains("Android"))
        val all = full.readText()
        assertTrue(all.contains("device-A-1"))
        assertTrue(all.contains("device-B-1"))
        assertTrue(all.contains("regular"))
        assertFalse(all.contains(address))
    }
}
