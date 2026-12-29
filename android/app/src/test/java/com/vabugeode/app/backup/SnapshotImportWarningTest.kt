package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.store.StoreDb
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SnapshotImportWarningTest {
    @Test fun warnOnlyForDistinctKeysThatWillBeExportedTogether() = runBlocking {
        val forecast = ImportPointLimit()
        repeat(1000) { forecast.record(120_000, 130_000) { fail("Unexpected query"); 0 } }
        assertFalse(forecast.exceeded())
        var calls = 0
        forecast.record(150_000, 150_001) { calls++; 100_000 }
        forecast.record(250_000, 1) { calls++; 0 }
        assertEquals(0, calls)
        assertFalse(forecast.exceeded())
        assertEquals(2, calls)
        val over = ImportPointLimit()
        over.record(150_000, 150_001) { 100_001 }
        over.record(250_000, 1) { fail("No need to count another hike"); 0 }
        assertTrue(over.exceeded())
        for ((device, local) in listOf(250_001 to 0, 0 to 250_001)) {
            val one = ImportPointLimit()
            one.record(device, local) { fail("One version is already too big"); 0 }
            assertTrue(one.exceeded())
        }
    }

    @Test fun statusKeepsActualCountsAndSeparatesSuccessfulRestoreFromAFutureSave() {
        val ok = HikeSnapshot.Restored(3, 5, 1)
        val warning = ok.copy(tooLargeForBackup = true).summary()
        assertTrue(warning.startsWith(ok.summary()))
        assertFalse(ok.summary().contains("250\u00a0000"))
        assertTrue(warning.contains("250\u00a0000"))
        assertTrue(warning.contains("Новую копию"))
        assertFalse(warning.contains("отменено"))
        val simple = HikeSnapshot.Restored(1, 0, 0, true)
        assertEquals("Восстановлено 1", simple.summary().lineSequence().first())
        assertTrue(simple.copy(tooLargeForBackup = false).summary().contains("пропущено удалённых 0"))
    }

    @Test fun smallImportReadsTheRegistryOnceAndDoesNotCountUnions() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        var watch = false
        var registryReads = 0
        var unions = 0
        val db = Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, _ ->
                val query = sql.trimStart().lowercase()
                if (watch && query.startsWith("select k.device, k.hike")) registryReads++
                if (watch && query.startsWith("select count(*) from points p") && "not exists" in query) unions++
            }, { it.run() }).build()
        val snapshot = HikeSnapshot(context, db)
        val file = File.createTempFile("small", ".polymer", context.cacheDir)
        try {
            val h = 1_798_000_000L
            fun point(hike: Long, time: Long) = PointRow("mountain", hike, time, Codec.encode(PointMsg(
                time, null, null, 0, false, 0, null, null, 15.0, 12.0, 50.0, 970.0,
                null, null, 3800, 53, 0, null, 51, 0.0, 0.0,
            )))
            db.dao().putPoints((0..40).map { point(h + it, h + it + 30) })
            assertEquals(41, snapshot.save(file).hikes)
            db.clearAllTables()
            db.dao().putPoints((0..40).map { point(h + it, h + it) })
            watch = true
            assertEquals(HikeSnapshot.Restored(41, 0, 0), snapshot.restore(file, false))
            assertEquals(1, registryReads)
            assertEquals(0, unions)
            assertEquals(HikeSnapshot.Restored(0, 41, 0), snapshot.restore(file, false))
            assertEquals(2, registryReads)
            assertEquals(0, unions)
        } finally {
            db.close()
            file.delete()
        }
    }
}
