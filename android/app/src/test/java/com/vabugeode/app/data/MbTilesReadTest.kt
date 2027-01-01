package com.vabugeode.app.data

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MbTilesReadTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kind = OfflineMap.Kind.SATELLITE
    private val file = File(app.filesDir, "maps/" + kind.fileName).apply { parentFile!!.mkdirs() }

    @After fun cleanup() { OfflineMap.delete(app, kind) }

    private fun prepared(target: File = file, zoom: Int = 10) {
        SatTilesTest.makeMbtiles(target, listOf(Triple(zoom, 598, 297)))
        assertNotNull(MbTiles.fix(target))
    }

    private fun satellite() = JSONObject(OfflineMap.satelliteStyleJson(app)!!)
        .getJSONObject("sources").getJSONObject("sat")

    @Test fun eightMapVisitsNeedNoMetadataWrites() {
        prepared()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE counter(n INTEGER)")
            db.execSQL("INSERT INTO counter VALUES(0)")
            for (event in listOf("INSERT", "DELETE", "UPDATE")) {
                db.execSQL("CREATE TRIGGER count_$event AFTER $event ON metadata " +
                    "BEGIN UPDATE counter SET n = n + 1; END")
            }
        }
        repeat(8) {
            OfflineMap.refresh(app)
            assertEquals(10, satellite().getInt("maxzoom"))
        }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT n FROM counter", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test fun mapOpensEvenWhenFurtherMetadataWritesAreRejected() {
        prepared()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TRIGGER immutable_metadata BEFORE DELETE ON metadata " +
                "BEGIN SELECT RAISE(FAIL, 'read only'); END")
        }
        OfflineMap.refresh(app)
        val ready = OfflineMap.state(kind).value as OfflineMap.State.Ready
        assertTrue(ready.info.orEmpty().contains("10–10"))
        assertEquals(10, satellite().getInt("minzoom"))
    }

    @Test fun metadataLessLegacyFileCanBeInspectedWithoutCreatingTables() {
        SatTilesTest.makeMbtiles(file, listOf(Triple(10, 598, 297)))
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.execSQL("DROP TABLE metadata") }
        val original = file.readBytes()
        OfflineMap.refresh(app)
        assertEquals(10, satellite().getInt("maxzoom"))
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun repeatedInspectionsReuseOneResultAndDeleteInvalidatesMatchingTimestamps() {
        prepared()
        val timestamp = file.lastModified()
        val bytes = file.length()
        val initial = MbTiles.inspect(file)!!
        repeat(40) {
            OfflineMap.refresh(app)
            assertSame(initial, MbTiles.inspect(file))
        }
        OfflineMap.delete(app, kind)
        prepared(file, 11)
        assertTrue(file.setLastModified(timestamp))
        assertEquals(bytes, file.length())
        assertEquals(timestamp, file.lastModified())
        assertEquals(11, MbTiles.inspect(file)!!.maxZoom)
    }

    @Test fun successfulReplacementRefreshesDescriptionAndInvalidOneKeepsCurrentMap() = runBlocking {
        val source = File(app.cacheDir, "prepared.mbtiles")
        prepared(source)
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(source)).isSuccess)
        assertEquals(10, satellite().getInt("maxzoom"))
        prepared(source, 11)
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(source)).isSuccess)
        assertEquals(11, satellite().getInt("maxzoom"))
        source.writeBytes(ByteArray(32))
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(source)).isFailure)
        assertEquals(11, satellite().getInt("maxzoom"))
    }
}
