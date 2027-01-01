package com.vabugeode.app.data

import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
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
class SatTilesCacheTest {
    private val source = File(RuntimeEnvironment.getApplication().cacheDir, "local.mbtiles")
    private val queries = AtomicInteger()

    @After fun cleanup() = SatTiles.close()

    private fun open(edit: SQLiteDatabase.() -> Unit = {}): String {
        SatTilesTest.makeMbtiles(source, listOf(Triple(10, 598, 297)))
        SQLiteDatabase.openOrCreateDatabase(source, null).use { it.edit() }
        val url = SatTiles.urlTemplate(source)
        // Count actual SQLite cursor creations in the production query path, without app counters.
        val owner = runCatching {
            SatTiles::class.java.getDeclaredField("current").apply { isAccessible = true }.get(SatTiles)!!
        }.getOrElse { SatTiles }
        val db = owner.javaClass.getDeclaredField("db").apply { isAccessible = true }.get(owner)
        val counting = SQLiteDatabase.CursorFactory { _, driver, table, query ->
            queries.incrementAndGet()
            SQLiteCursor(driver, table, query)
        }
        SQLiteDatabase::class.java.getDeclaredField("mCursorFactory").apply { isAccessible = true }.set(db, counting)
        return url
    }

    private fun raster(format: Bitmap.CompressFormat, width: Int = 256, height: Int = 256): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        return ByteArrayOutputStream().use {
            assertTrue(bitmap.compress(format, 80, it))
            it.toByteArray()
        }
    }

    @Test fun aTransientDatabaseErrorIsNotCachedAsAMissingImage() {
        val cache = SatelliteTileCache()
        var attempts = 0
        fun fetch(z: Int, x: Int, y: Int): ByteArray {
            attempts++
            if (attempts == 1) throw android.database.sqlite.SQLiteException("temporary")
            return byteArrayOf(z.toByte(), x.toByte(), y.toByte())
        }
        assertNull(cache.tile(3, 1, 2, ::fetch))
        assertArrayEquals(byteArrayOf(3, 1, 2), cache.tile(3, 1, 2, ::fetch))
        assertEquals(2, attempts)
    }

    @Test fun repeatedGapsPriorToAReplacementCannotHideAnImportedImage() {
        open()
        assertNull(SatTiles.tileOrParent(10, 599, 297))
        SatTiles.close()
        SatTilesTest.makeMbtiles(source, listOf(Triple(10, 599, 297)))
        SatTiles.urlTemplate(source)
        assertNotNull(SatTiles.tileOrParent(10, 599, 297))
        assertNull(SatTiles.tileOrParent(10, 598, 297))
    }

    @Test fun compressedTileCacheHasAByteLimitAndDoesNotMutateSharedPixels() {
        val cache = SatelliteTileCache()
        var calls = 0
        val large = ByteArray(800 * 1024)
        repeat(3) { x ->
            cache.tile(4, x, 0) { _, _, _ -> calls++; large.copyOf() }
        }
        cache.tile(4, 0, 0) { _, _, _ -> calls++; large.copyOf() }
        assertEquals(4, calls)
        open()
        val a = SatTiles.tileOrParent(10, 598, 297)!!
        val original = a.copyOf()
        a.fill(0)
        assertArrayEquals(original, SatTiles.tileOrParent(10, 598, 297))
    }

    @Test fun fortyEightRequestsForOneRealTileNeedOneQuery() {
        open()
        val first = SatTiles.tileOrParent(10, 598, 297)!!
        repeat(47) { assertArrayEquals(first, SatTiles.tileOrParent(10, 598, 297)) }
        assertEquals(1, queries.get())
    }

    @Test fun fortyEightRequestsForSameParentCropNeedOneSearch() {
        open()
        val first = SatTiles.tileOrParent(12, 598 * 4 + 1, 297 * 4 + 2)!!
        repeat(47) { assertArrayEquals(first, SatTiles.tileOrParent(12, 598 * 4 + 1, 297 * 4 + 2)) }
        assertEquals(3, queries.get())
    }

    @Test fun fortyRequestsOutsideCoverageDoNotRunSevenQueriesEveryTime() {
        open()
        repeat(40) { assertNull(SatTiles.tileOrParent(12, 0, 0)) }
        assertEquals(7, queries.get())
    }

    @Test fun emptyBlobUsesAParentImageIfOneExists() {
        open { execSQL("INSERT INTO tiles VALUES(11,1196,1453,X'')") }
        val bytes = SatTiles.tileOrParent(11, 1196, 594)!!
        assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    @Test fun lowerHalfOfRectangularParentCanBeCropped() {
        val data = raster(Bitmap.CompressFormat.JPEG, 512, 256)
        open { execSQL("UPDATE tiles SET tile_data = ?", arrayOf(data)) }
        val bytes = SatTiles.tileOrParent(11, 1196, 595)!!
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(512, decoded.width)
        assertEquals(256, decoded.height)
    }

    @Test fun webpFromDiskIsServedWithItsOwnMimeType() {
        val data = raster(Bitmap.CompressFormat.WEBP_LOSSY)
        val url = URL(open { execSQL("UPDATE tiles SET tile_data = ?", arrayOf(data)) }
            .replace("{z}", "10").replace("{x}", "598").replace("{y}", "297"))
        check(url.host == "127.0.0.1")
        val request = url.openConnection() as HttpURLConnection
        request.connectTimeout = 2_000
        request.readTimeout = 3_000
        try {
            assertEquals(200, request.responseCode)
            assertEquals("image/webp", request.contentType)
            request.inputStream.use { assertArrayEquals(data, it.readBytes()) }
        } finally { request.disconnect() }
    }
}
