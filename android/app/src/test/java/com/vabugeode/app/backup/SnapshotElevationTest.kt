package com.vabugeode.app.backup

import androidx.room.Room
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
class SnapshotElevationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy { Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build() }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val file by lazy { File.createTempFile("altitude", ".polymer", context.cacheDir) }
    private val source = "mountain"
    private val local = "restored:mountain"
    private val h = 1_798_000_000L
    private val alt = PointAltitude(84.0, -6.2, 4102.0, 5, 3, 1.8)
    private val fill = setOf(0, 511, 512, 1024)

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun sample(i: Int) = PointMsg(h + i, 45.1234567, 30.0, 1, false, 0,
        null, null, -8.13, -7.0, 60.5, 630.0, null, null, 3770, 62, 9, 1.3, i.toLong(),
        183.5, 3.2, gpsPolicy = 2, altitude = if (i == 2) alt.copy(relativeM = -30.0) else null)

    private fun incoming(i: Int) = sample(i).copy(altitude = alt).let { p ->
        when (i) {
            1 -> p.copy(tempRaw = -8.12)
            3 -> p.copy(altitude = alt.copy(relativeM = null))
            4 -> p.copy(lat = 45.1234568)
            5 -> p.copy(speedKmh = 3.4)
            6 -> p.copy(breakBefore = true)
            else -> if (i in fill || i == 2) p else p.copy(altitude = null)
        }
    }

    private fun rows(unit: String, rich: Boolean, range: IntRange = 0..1024) = range.map { i ->
        PointRow(unit, h, h + i, Codec.encode(if (rich) incoming(i) else sample(i)))
    }

    private suspend fun revision(unit: String) = dao.hikeKeys().first().single { it.device == unit }.revision

    private suspend fun assertEnriched() {
        val records = dao.points(local, h)
        assertEquals(1025, records.size)
        records.forEachIndexed { i, r ->
            assertArrayEquals("sample $i", Codec.encode(if (i in fill) incoming(i) else sample(i)), r.data)
        }
    }

    @Test fun mergedExportPrefersCompatibleExtensionOnlyAndKeepsSourceUntouched() = runBlocking {
        dao.putPoints(rows(source, false))
        dao.putPoints(rows(local, true))
        val before = revision(source)
        assertEquals(1, snapshot.save(file).hikes)
        assertEquals(before, revision(source))
        dao.points(source, h).forEachIndexed { i, r -> assertArrayEquals(Codec.encode(sample(i)), r.data) }
        dao.points(local, h).forEachIndexed { i, r -> assertArrayEquals(Codec.encode(incoming(i)), r.data) }
        db.clearAllTables()
        assertEquals(1, snapshot.restore(file, false).added)
        assertEnriched()
    }

    @Test fun equalKeysWithExtraAltitudeInLastPageCreateLocalCopyOnly() = runBlocking {
        dao.putPoints(rows(source, false, 0..1023) + rows(source, true, 1024..1024))
        snapshot.save(file)
        dao.putPoints(rows(source, false))
        val before = revision(source)
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(before, revision(source))
        assertEquals(1025, dao.points(local, h).size)
        assertArrayEquals(Codec.encode(incoming(1024)), dao.points(local, h).last().data)
        assertArrayEquals(Codec.encode(sample(1024)), dao.points(source, h).last().data)
        val restored = revision(local)
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(restored, revision(local))
    }

    @Test fun repeatedImportFillsOnlyCompatibleLocalHolesAndTouchesRevisionOnce() = runBlocking {
        dao.putPoints(rows(source, true))
        snapshot.save(file)
        db.clearAllTables()
        dao.putPoints(rows(local, false))
        val before = revision(local)
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals(before + 1, revision(local))
        assertEnriched()
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(before + 1, revision(local))
        assertTrue(dao.points(source, h).isEmpty())
    }

    @Test fun conflictingOrUnavailableElevationDoesNotCauseAnotherCopyOrDowngrade() = runBlocking {
        for ((saved, current) in listOf(true to false, false to true)) {
            db.clearAllTables()
            dao.putPoints(rows(source, saved, 1..6))
            snapshot.save(file)
            dao.putPoints(rows(source, current, 1..6))
            assertEquals(1, snapshot.restore(file, false).existing)
            assertTrue(dao.points(local, h).isEmpty())
        }
    }

    @Test fun deniedDeletionAndMalformedTailProtectExistingRecords() = runBlocking {
        dao.putPoints(rows(source, true, 0..0))
        snapshot.save(file)
        dao.putPoints(rows(source, false, 0..0) + rows(local, false, 0..0))
        assertTrue(dao.confirmDeletion(local, h, localOnly = true))
        assertEquals(1, snapshot.restore(file, false).deleted)
        assertTrue(dao.points(local, h).isEmpty())
        assertEquals(1, snapshot.restore(file, true).added)
        dao.putPoints(rows(local, false, 0..0))
        val before = revision(local)
        BackupFile.write(file) {
            writeInt(1)
            writeUTF(source)
            writeLong(h)
            writeUTF("")
            writeUTF("")
            writeBoolean(false)
            writeInt(0)
            writeInt(1)
            val packet = Codec.encode(incoming(0))
            writeInt(packet.size)
            write(packet)
            writeInt(0)
            writeInt(-1)
        }
        assertTrue(runCatching { snapshot.restore(file, false) }.isFailure)
        assertArrayEquals(Codec.encode(sample(0)), dao.points(local, h).single().data)
        assertEquals(before, revision(local))
    }
}
