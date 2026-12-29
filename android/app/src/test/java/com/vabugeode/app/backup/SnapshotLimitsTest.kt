package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.store.StoreDb
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SnapshotLimitsTest {
    @Test fun pointLimitAppliesSymmetricallyWithoutReportingAFileSizeFailure() {
        for (restore in listOf(false, true)) {
            assertEquals(250_000, backupPointCount(250_000, restore))
            assertEquals(0, backupPointCount(0, restore))
            val negative = runCatching { backupPointCount(-1, restore) }.exceptionOrNull()
            assertTrue(negative is IllegalArgumentException && negative !is TooManyHikePoints)
            val failure = runCatching { backupPointCount(250_001, restore) }.exceptionOrNull()
            assertTrue(failure is TooManyHikePoints)
            val text = (failure as TooManyHikePoints).explanation
            assertTrue(text.contains("250\u00a0000"))
            assertTrue(text.startsWith(if (restore) "Восстановление отменено" else "Копия не создана"))
        }
    }

    @Test fun oversizedSecondHikeRollsBackTheFirstHikeAndKeepsThePreviousCopy() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build()
        val snapshot = HikeSnapshot(context, db)
        val file = File.createTempFile("over", ".polymer", context.cacheDir)
        val previous = File.createTempFile("previous", ".polymer", context.cacheDir)
        try {
            snapshot.save(previous)
            val original = previous.readBytes()
            BackupFile.write(file) {
                writeInt(2)
                for (i in 0..1) {
                    val h = 1_798_000_000L + i
                    writeUTF("mountain")
                    writeLong(h)
                    writeUTF("")
                    writeUTF("")
                    writeBoolean(false)
                    writeInt(0)
                    writeInt(if (i == 0) 1 else 250_001)
                    if (i == 1) break
                    val p = Codec.encode(PointMsg(h, null, null, 0, false, 0, null, null,
                        17.0, 15.0, 39.0, 1000.0, null, null, 3750, 45, 0, null, 0, 0.0, 0.0))
                    writeInt(p.size)
                    write(p)
                    writeInt(0)
                }
            }
            val failure = runCatching { snapshot.restore(file, false) }.exceptionOrNull()
            assertTrue(failure is TooManyHikePoints)
            assertTrue(db.dao().hikeKeys().first().isEmpty())
            assertArrayEquals(original, previous.readBytes())
            assertEquals(0, snapshot.restore(previous, false).added)
        } finally {
            db.close()
            file.delete()
            previous.delete()
        }
    }
}
