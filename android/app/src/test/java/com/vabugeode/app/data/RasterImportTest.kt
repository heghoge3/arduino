package com.vabugeode.app.data

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34, 35])
class RasterImportTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kind = OfflineMap.Kind.SATELLITE
    private val installed = File(app.filesDir, "maps/satellite")
    private val input = File(app.cacheDir, "replacement.mbtiles")

    @After fun cleanup() { OfflineMap.delete(app, kind) }

    private fun reject(edit: SQLiteDatabase.() -> Unit) = runBlocking {
        SatTilesTest.makeMbtiles(input, listOf(Triple(10, 598, 297)))
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isSuccess)
        val old = installed.readBytes()
        val template = SatTiles.urlTemplate(installed)
        SatTilesTest.makeMbtiles(input, listOf(Triple(10, 599, 297)))
        SQLiteDatabase.openOrCreateDatabase(input, null).use { it.edit() }
        val original = input.readBytes()
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isFailure)
        assertArrayEquals(original, input.readBytes())
        assertArrayEquals(old, installed.readBytes())
        assertEquals(template, SatTiles.urlTemplate(installed))
        assertNotNull(SatTiles.tileOrParent(10, 598, 297))
        assertFalse(File(app.filesDir, "maps/satellite.tmp").exists())
    }

    @Test fun sqliteWithOnlyUnreadableImagesCannotReplaceWorkingLayer() = reject {
        execSQL("UPDATE tiles SET tile_data = x'FFD80000000000'")
        execSQL("INSERT INTO metadata VALUES('format', 'jpg')")
    }

    @Test fun emptyBlobIsNotASatelliteMap() = reject {
        execSQL("UPDATE tiles SET tile_data = x''")
    }

    @Test fun vectorBlobDoesNotQualifyAsRaster() = reject {
        execSQL("UPDATE tiles SET tile_data = x'1F8B080000000000000003000000000000000000'")
        execSQL("INSERT INTO metadata VALUES('format', 'pbf')")
    }

    @Test fun entirelyOutOfRangeCoordinatesCannotReplaceAWorkingLayer() = reject {
        execSQL("UPDATE tiles SET tile_column = 1024 WHERE zoom_level = 10")
    }

    @Test fun aLongGapBeforeTheFirstReadableImageDoesNotRejectTheMap() = runBlocking {
        SatTilesTest.makeMbtiles(input, listOf(Triple(10, 600, 297)))
        SQLiteDatabase.openOrCreateDatabase(input, null).use { db ->
            db.execSQL("CREATE TEMP TABLE good AS SELECT * FROM tiles")
            db.execSQL("DELETE FROM tiles")
            db.beginTransaction()
            try {
                repeat(128) { x -> db.execSQL("INSERT INTO tiles VALUES (10, ?, 726, X'1F8B0800')", arrayOf(x)) }
                db.execSQL("INSERT INTO tiles SELECT * FROM good")
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isSuccess)
        SatTiles.urlTemplate(installed)
        assertNotNull(SatTiles.tileOrParent(10, 600, 297))
    }

    @Test fun oneDamagedTileDoesNotRejectAnOtherwiseReadablePartialMap() = runBlocking {
        SatTilesTest.makeMbtiles(input, listOf(Triple(10, 599, 297), Triple(10, 600, 297)))
        SQLiteDatabase.openOrCreateDatabase(input, null).use {
            it.execSQL("UPDATE tiles SET tile_data = x'00' WHERE tile_column = 599")
        }
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isSuccess)
        SatTiles.urlTemplate(installed)
        assertNotNull(SatTiles.tileOrParent(10, 600, 297))
    }
}
