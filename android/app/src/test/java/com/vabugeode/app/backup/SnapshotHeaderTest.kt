package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.PointMsg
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
class SnapshotHeaderTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy { Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build() }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val dir by lazy { File(context.cacheDir, "automatic").apply { mkdirs() } }
    private val temp get() = File(dir, "pending.tmp")
    private val h = 1_798_000_000L

    @After fun close() {
        db.close()
        dir.deleteRecursively()
    }

    private suspend fun seed(device: String = "watch", key: Long = h) {
        val p = PointMsg(h, null, null, 0, false, 0, null, null, 20.0, 20.0,
            50.0, 1000.0, null, null, 3750, 62, 0, null, 30, 0.0, 0.0)
        dao.putPoints(listOf(PointRow(device, key, h, Codec.encode(p))))
    }

    private suspend fun rotate() {
        try {
            assertEquals(1, snapshot.save(temp).hikes)
            HikeBackups.rotate(temp)
        } finally {
            temp.delete()
        }
    }

    @Test fun anInvalidKeyCannotDisplaceTheOnlyReadableAutomaticCopy() = runBlocking {
        seed()
        rotate()
        val previous = dir.listFiles()!!.single()
        val bytes = previous.readBytes()
        for ((key, time) in listOf(
            "watch" to 0L, "watch" to 0x1_0000_0000L, "restored:virtual" to h,
            "restored:restored:watch" to h, "x".repeat(101) to h, "watch/one" to h,
        )) {
            db.clearAllTables()
            seed(key, time)
            assertTrue(runCatching { rotate() }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(previous, dir.listFiles()!!.single())
            assertArrayEquals(bytes, previous.readBytes())
        }
        db.clearAllTables()
        assertEquals(1, snapshot.restore(previous, false).added)
    }

    @Test fun invalidNotesAndUnlockHeadersAreRejectedBeforePublication() = runBlocking {
        val notes = context.getSharedPreferences("hike-notes", 0)
        seed()
        notes.edit().putString("watch/$h", "А".repeat(4001)).commit()
        assertTrue(runCatching { rotate() }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(4001, notes.getString("watch/$h", null)!!.length)
        notes.edit().clear().commit()
        for (u in listOf(
            AchievementUnlock("", 1), AchievementUnlock("x".repeat(129), 1),
            AchievementUnlock("synthetic", -1), AchievementUnlock("synthetic", 1, -1),
        )) {
            db.clearAllTables()
            seed()
            dao.putAchievementUnlocks(listOf(u))
            assertTrue(runCatching { rotate() }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(u, dao.achievementUnlocks().single())
            assertTrue(dir.listFiles()!!.isEmpty())
        }
    }

    @Test fun boundaryMetadataCanBeReadBack() = runBlocking {
        val id = "x".repeat(100)
        val note = "А".repeat(4000)
        val u = AchievementUnlock("u".repeat(128), 0)
        val notes = context.getSharedPreferences("hike-notes", 0)
        seed(id)
        notes.edit().putString("$id/$h", note).commit()
        dao.putAchievementUnlocks(listOf(u))
        rotate()
        db.clearAllTables()
        notes.edit().clear().commit()
        assertEquals(1, snapshot.restore(dir.listFiles()!!.single(), false).added)
        assertEquals(note, notes.getString("restored:$id/$h", null))
        assertEquals(u, dao.achievementUnlocks().single())
    }
}
