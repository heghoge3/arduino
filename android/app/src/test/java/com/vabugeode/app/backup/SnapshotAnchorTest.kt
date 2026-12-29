package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.data.loadTrack
import com.vabugeode.app.model.PositionSource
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
class SnapshotAnchorTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy { Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build() }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val file by lazy { File.createTempFile("anchor", ".polymer", context.cacheDir) }
    private val source = "camp"
    private val local = "restored:camp"
    private val h = 1_798_000_000L
    private val unset = PointMsg(h, null, null, 0, false, 0, null, null, 3.17, 1.52,
        92.4, 1010.8, 24.9, null, 3921, 84, 0, null, 5, Double.NaN, 0.0, gpsPolicy = 2)
    private val anchor = unset.copy(startAnchor = true, lat = 0.0, lon = 24.0837512)
    private val alt = PointAltitude(18.0, 3.2, null, 4, 0, null)

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun row(id: String, p: PointMsg) = PointRow(id, h, p.timeUtc, Codec.encode(p))

    @Test fun anOrdinaryPointInTheSameSecondCannotHideManualStartOnExport() = runBlocking {
        dao.putPoints(listOf(row(source, unset), row(local, anchor)))
        assertEquals(1, snapshot.save(file).hikes)
        assertArrayEquals(Codec.encode(unset), dao.points(source, h).single().data)
        assertArrayEquals(Codec.encode(anchor), dao.points(local, h).single().data)
        db.clearAllTables()
        assertEquals(1, snapshot.restore(file, false).added)
        val p = dao.loadTrack(local, h).single()
        assertEquals(PositionSource.START, p.src)
        assertEquals(0.0, p.lat, 0.0)
        assertEquals(24.0837512, p.lon, 1e-8)
        assertEquals(3.17, p.tempRaw, 1e-8)
    }

    @Test fun anArchivedStartAddsOnlyToTheLocalCopyOnceIncludingExtendedSamples() = runBlocking {
        for ((before, after) in listOf(null to null, null to alt, alt to alt)) {
            for (id in listOf(source, local)) {
                db.clearAllTables()
                val manual = anchor.copy(altitude = after)
                val point = unset.copy(altitude = before)
                dao.putPoints(listOf(row(source, manual)))
                snapshot.save(file)
                db.clearAllTables()
                dao.putPoints(listOf(row(id, point)))
                assertEquals(1, snapshot.restore(file, false).added)
                if (id == source) assertArrayEquals(Codec.encode(point), dao.points(source, h).single().data)
                assertArrayEquals(Codec.encode(manual), dao.points(local, h).single().data)
                val restoredKeys = dao.hikeKeys().first()
                assertEquals(1, snapshot.restore(file, false).existing)
                assertEquals(restoredKeys, dao.hikeKeys().first())
            }
        }
    }

    @Test fun otherAnchorsCoordinatesSensorsAndConflictingAltitudesAreKept() = runBlocking {
        val pairs = listOf(
            anchor to unset,
            anchor to anchor.copy(lon = -30.0),
            unset.copy(lat = 1.0, lon = 2.0) to anchor,
            unset.copy(src = 1, lat = 1.0, lon = 2.0) to anchor,
            unset.copy(src = 3) to anchor,
            unset to anchor.copy(lat = 91.0),
            unset to anchor.copy(lon = -181.0),
            unset to anchor.copy(altitude = alt.copy(relativeM = null)),
            unset to anchor.copy(tempRaw = 3.18),
            unset to anchor.copy(steps = 6),
            unset to anchor.copy(measurementGap = true),
            unset.copy(altitude = alt) to anchor,
            unset.copy(altitude = alt) to anchor.copy(altitude = alt.copy(relativeM = 30.0)),
        )
        val old = pairs.mapIndexed { i, pair -> row(local, pair.first.copy(timeUtc = h + i)) }
        dao.putPoints(pairs.mapIndexed { i, pair -> row(source, pair.second.copy(timeUtc = h + i)) })
        snapshot.save(file)
        db.clearAllTables()
        dao.putPoints(old)
        assertEquals(1, snapshot.restore(file, false).existing)
        dao.points(local, h).forEachIndexed { index, point -> assertArrayEquals(old[index].data, point.data) }
    }
}
