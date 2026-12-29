package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.data.loadMarks
import com.vabugeode.app.data.loadTrack
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import java.io.File
import java.time.Instant
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class HikeTransferTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy { Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build() }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val file by lazy { File.createTempFile("transfer", ".polymer", context.cacheDir) }
    private val device = "unit"
    private val local = "restored:unit"

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun sample(time: Long) = PointMsg(
        time, 0.0, -179.9999999, 1, false, 0, null, null,
        -3.27, -2.04, 0.0, 965.08, 123.4, -26.7, 3864, 71, 8, 1.3, 10, 359.9, 4.7,
        gpsPolicy = 2, altitude = PointAltitude(-42.0, 11.6, 4317.0, 5, 3, 1.7),
    )

    @Test fun archivedPacketsKeepUtcAndUnitsAcrossDateLineAndClockChange() = runBlocking {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            val h = Instant.parse("2026-10-25T00:59:30Z").epochSecond
            val rows = List(1537) { i ->
                val t = h + i * 5L
                val p = when (i) {
                    0 -> sample(t).copy(startAnchor = true, src = 0, lat = 44.1234567, lon = 0.0)
                    511 -> sample(t).copy(altitude = null)
                    512 -> sample(t).copy(tempRaw = null, tempCorr = null, pressureHpa = 0.0, measurementGap = true)
                    1024 -> sample(t).copy(altBaro = null, altGps = null, uncertain = true)
                    else -> sample(t)
                }
                PointRow(device, h, t, Codec.encode(p))
            }
            val pins = listOf(
                MarkMsg(1, h, MarkType.ENTER.ordinal, 44.1234567, 0.0, "Мост"),
                MarkMsg(513, h + 30, MarkType.FOUND.ordinal, 0.0, -179.9999999, "Вода 💧"),
                MarkMsg(65535, h + 40, MarkType.TEXT.ordinal, null, null, "Туман"),
            )
            dao.putPoints(rows)
            dao.putMarks(pins.map { MarkRow(device, h, it.id, Codec.encode(it)) })
            val end = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, h, rows.last().ts, 0)
            dao.putHikeState(HikeStateRow(device, h, 1, Codec.encode(end)))
            assertEquals(1, snapshot.save(file).hikes)
            db.clearAllTables()
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
            assertEquals(1, snapshot.restore(file, false).added)
            assertEquals(1, snapshot.restore(file, false).existing)
            val actual = dao.points(local, h)
            assertEquals(rows.size, actual.size)
            actual.forEachIndexed { i, row -> assertArrayEquals(rows[i].data, row.data) }
            assertArrayEquals(Codec.encode(end), dao.latestHikeState(local)!!.data)
            val track = dao.loadTrack(local, h)
            assertEquals(PositionSource.START, track.first().src)
            assertEquals(0.0, track.first().lon, 0.0)
            with(track[6]) {
                assertEquals((h + 30) * 1000, tsUtcMs)
                assertEquals(0.0, lat, 0.0)
                assertEquals(-179.9999999, lon, 1e-8)
                assertEquals(-3.27, tempRaw, 1e-8)
                assertEquals(-2.04, tempCorr, 1e-8)
                assertEquals(0.0, humidity, 0.0)
                assertEquals(965.08, pressureHpa, 1e-8)
                assertEquals(123.4, altBaro, 1e-8)
                assertEquals(-26.7, altGps!!, 1e-8)
                assertEquals(-42.0, relativeAltitudeM!!, 0.0)
                assertEquals(3.864, battV, 1e-8)
                assertEquals(4.7, speedKmh, 1e-8)
                assertEquals(359.9, headingDeg, 1e-8)
            }
            assertNull(track[511].relativeAltitudeM)
            assertTrue(track[512].measurementGap && track[512].tempRaw.isNaN() && track[512].humidity.isNaN())
            assertTrue(track[1024].uncertain && track[1024].altBaro.isNaN())
            assertNull(track[1024].altGps)
            val marks = dao.loadMarks(local, h).sortedBy { it.id }
            assertEquals(pins.size, marks.size)
            marks.forEachIndexed { i, m ->
                assertEquals(pins[i].id, m.id)
                assertEquals(pins[i].timeUtc * 1000, m.tsUtcMs)
                assertEquals(pins[i].text, m.text)
                assertEquals(pins[i].type, m.type.ordinal)
                assertEquals(pins[i].lat, m.lat)
                assertEquals(pins[i].lon, m.lon)
            }
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test fun after2038TimestampStillRoundTripsAsUnsignedSeconds() = runBlocking {
        val h = 0xffff_ffffL - 5
        dao.putPoints((h..h+5).map { PointRow(device, h, it, Codec.encode(sample(it))) })
        snapshot.save(file)
        db.clearAllTables()
        assertEquals(1, snapshot.restore(file, false).added)
        assertEquals((h..h+5).map { it * 1000 }, dao.loadTrack(local, h).map { it.tsUtcMs })
    }
}
