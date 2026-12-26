package com.vabugeode.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import android.net.Uri
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Офлайн-карта: стиль из APK собирается, путь к файлу подставляется, шрифты на месте. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineMapTest {

    private val ctx = RuntimeEnvironment.getApplication()

    private fun region(): ByteArray {
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        header.putLong(127).putLong(5)   // root
        header.putLong(132).putLong(2)   // metadata
        header.putLong(134).putLong(0)   // leaves
        header.putLong(134).putLong(1)   // tile data
        header.put(97, 1).put(99, 1)
        return header.array() + byteArrayOf(1,0,1,1,1,123,125,10)
    }

    @Test fun brokenReplacementPreservesExistingRegion() = runBlocking {
        val source = File(ctx.cacheDir,"map.pmtiles")
        val original = region()
        source.writeBytes(original)
        val kind = OfflineMap.Kind.SCHEME
        val path = File(ctx.filesDir,"maps/" + kind.fileName)
        assertTrue(OfflineMap.import(ctx,kind,Uri.fromFile(source)).isSuccess)
        for (bad in listOf(
            original.take(100).toByteArray(), original.copyOf(134),
            original.clone().also { it[127] = 0 },
            original.clone().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putLong(56,Long.MAX_VALUE) }
        )) {
            source.writeBytes(bad)
            assertTrue(OfflineMap.import(ctx,kind,Uri.fromFile(source)).isFailure)
            assertTrue(path.readBytes().contentEquals(original))
            assertEquals(original.size.toLong(), (OfflineMap.state(kind).value as OfflineMap.State.Ready).bytes)
        }
    }

    @Test fun emptyMbTilesDoesNotReplaceSatelliteLayer() = runBlocking {
        val source = File(ctx.cacheDir, "empty.mbtiles")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(source, null).use {
            it.execSQL("CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
        }
        val kind = OfflineMap.Kind.SATELLITE
        val path = File(ctx.filesDir,"maps/" + kind.fileName)
        path.parentFile!!.mkdirs()
        val original = region().also { it[99] = 2 }
        path.writeBytes(original)
        assertTrue(OfflineMap.import(ctx,kind,Uri.fromFile(source)).isFailure)
        assertTrue(path.readBytes().contentEquals(original))
    }

    @Test
    fun trackOnlyStyleNeedsNoNetworkOrDownloadedSources() {
        val style = JSONObject(com.vabugeode.app.ui.screens.TRACK_ONLY_STYLE)
        assertEquals(8, style.getInt("version"))
        assertEquals(0, style.getJSONObject("sources").length())
        assertEquals("background", style.getJSONArray("layers").getJSONObject(0).getString("type"))
    }

    @Test
    fun styleUsesLocalFileAndBundledFonts() {
        File(ctx.filesDir, "maps").deleteRecursively()
        assertNull("без файла — онлайн-карта", OfflineMap.styleJson(ctx))

        val f = File(File(ctx.filesDir, "maps").apply { mkdirs() }, "region.pmtiles")
        f.writeBytes("PMTiles".toByteArray() + byteArrayOf(3))
        val style = JSONObject(OfflineMap.styleJson(ctx)!!)
        val url = style.getJSONObject("sources").getJSONObject("protomaps").getString("url")
        assertEquals("pmtiles://file://" + f.absolutePath, url)

        // Каждый шрифт из слоёв есть в assets, вместе с кириллицей
        val fonts = mutableSetOf<String>()
        val layers = style.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val font = layers.getJSONObject(i).optJSONObject("layout")?.opt("text-font") ?: continue
            collectStrings(font, fonts)
        }
        val names = fonts.filter { it.startsWith("Noto Sans") }
        assertTrue(names.isNotEmpty())
        names.forEach { name ->
            ctx.assets.open("fonts/$name/1024-1279.pbf").close()
            ctx.assets.open("fonts/$name/0-255.pbf").close()
        }
        f.delete()
    }

    private fun collectStrings(v: Any, out: MutableSet<String>) {
        when (v) {
            is String -> out += v
            is JSONArray -> for (i in 0 until v.length()) collectStrings(v.get(i), out)
        }
    }

    @Test
    fun satelliteMbtilesWithSchemeLabels() {
        val dir = File(ctx.filesDir, "maps").apply { deleteRecursively(); mkdirs() }
        assertNull(OfflineMap.satelliteStyleJson(ctx))
        SatTilesTest.makeMbtiles(File(dir, "satellite"), listOf(Triple(10, 598, 297)))
        var style = JSONObject(OfflineMap.satelliteStyleJson(ctx)!!)
        val sat = style.getJSONObject("sources").getJSONObject("sat")
        assertEquals("raster", sat.getString("type"))
        assertTrue(sat.getJSONArray("tiles").getString(0).startsWith("http://127.0.0.1:"))
        assertEquals(10, sat.getInt("maxzoom"))
        assertEquals(2, style.getJSONArray("layers").length())

        // Есть схема: спутник — только снимок, гибрид — снимок + дороги и подписи
        File(dir, "region.pmtiles").writeBytes(ByteArray(8))
        assertEquals(2, JSONObject(OfflineMap.satelliteStyleJson(ctx)!!).getJSONArray("layers").length())
        style = JSONObject(OfflineMap.satelliteStyleJson(ctx, hybrid = true)!!)
        val layers = style.getJSONArray("layers")
        val types = (0 until layers.length()).map { layers.getJSONObject(it).getString("type") }
        assertTrue("line" in types && "symbol" in types)
        assertTrue("fill" !in types)
        assertTrue(style.getJSONObject("sources").has("protomaps"))
        dir.deleteRecursively()
    }

    @Test
    fun detectFormats() {
        fun pm(type: Int) = ("PMTiles".toByteArray() + byteArrayOf(3) + ByteArray(119)).also { it[99] = type.toByte() }
        assertEquals(OfflineMap.Format.PMTILES_VECTOR, OfflineMap.detect(pm(1)))
        assertEquals(OfflineMap.Format.PMTILES_RASTER, OfflineMap.detect(pm(3)))
        assertEquals(OfflineMap.Format.MBTILES, OfflineMap.detect("SQLite format 3\u0000".toByteArray() + ByteArray(50)))
        assertNull(OfflineMap.detect("hello".toByteArray()))
    }
}
