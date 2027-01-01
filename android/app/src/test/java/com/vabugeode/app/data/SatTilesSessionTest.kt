package com.vabugeode.app.data

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SatTilesSessionTest {
    private val cache = RuntimeEnvironment.getApplication().cacheDir

    @After fun cleanup() = SatTiles.close()

    private fun layer(name: String, x: Int) = File(cache, name).also {
        SatTilesTest.makeMbtiles(it, listOf(Triple(10, x, 297)))
    }

    private fun response(template: String, x: Int): Int {
        val url = URL(template.replace("{z}", "10").replace("{x}", x.toString()).replace("{y}", "297"))
        check(url.host == "127.0.0.1")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 2_000
        c.readTimeout = 3_000
        return try { c.inputStream.use { it.readBytes() }; c.responseCode } finally { c.disconnect() }
    }

    @Test fun rapidSameSizeReplacementDoesNotReusePreviousStyleToken() {
        val a = layer("a.mbtiles", 598)
        val b = layer("b.mbtiles", 599)
        assertEquals(a.length(), b.length())
        assertTrue(b.setLastModified(a.lastModified()))
        val first = SatTiles.urlTemplate(a)
        assertEquals(first, SatTiles.urlTemplate(a))
        val next = SatTiles.urlTemplate(b)
        assertNotEquals(first, next)
        assertEquals(204, response(first, 599))
        assertEquals(200, response(next, 599))
    }

    @Test fun delayedMapRequestCannotConsumeTheNewFile() {
        val a = layer("a.mbtiles", 598)
        val b = layer("b.mbtiles", 599)
        assertTrue(b.setLastModified(a.lastModified() - 10_000))
        val first = SatTiles.urlTemplate(a)
        assertEquals(200, response(first, 598))
        val next = SatTiles.urlTemplate(b)
        assertNotEquals(first, next)
        assertEquals(204, response(first, 599))
        assertEquals(200, response(next, 599))
    }

    @Test fun failedOpenCannotLeaveAClosedDatabasePublished() {
        val first = SatTiles.urlTemplate(layer("a.mbtiles", 598))
        val missing = File(cache, "no-such-map.mbtiles")
        repeat(2) { assertTrue(runCatching { SatTiles.urlTemplate(missing) }.isFailure) }
        assertEquals(200, response(first, 598))
    }
}
