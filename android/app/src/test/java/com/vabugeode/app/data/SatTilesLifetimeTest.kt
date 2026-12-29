package com.vabugeode.app.data

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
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
class SatTilesLifetimeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val file = File(app.filesDir, "maps/satellite")
    private fun layer(): File {
        file.parentFile!!.mkdirs()
        SatTilesTest.makeMbtiles(file, listOf(Triple(10, 598, 297)))
        return file
    }

    private fun socket(template: String) = Socket().apply {
        val url = URL(template)
        check(url.host == "127.0.0.1")
        soTimeout = 1_500
        connect(InetSocketAddress(url.host, url.port), 1_000)
    }

    private fun accepts(template: String) = runCatching { socket(template).use { true } }.getOrDefault(false)

    private fun assertReleased(template: String) {
        // The kernel can finish a queued TCP handshake as accept() is being unblocked.
        // Confirm the port goes away promptly, without relying on sub-millisecond timing.
        repeat(10) {
            if (!accepts(template)) return
            Thread.sleep(10)
        }
        assertFalse(accepts(template))
    }

    @After fun cleanup() = SatTiles.close()

    @Test fun closingPreviewLeavesTheFullscreenMapAliveAndLastCloseReleasesThePort() {
        val preview = SatTiles.Client()
        val full = SatTiles.Client()
        val template = preview.urlTemplate(layer())!!
        assertEquals(template, full.urlTemplate(file))
        preview.close()
        assertTrue(accepts(template))
        preview.close()
        assertNull(preview.urlTemplate(file))
        full.close()
        assertReleased(template)
        assertNull(SatTiles.tileOrParent(10, 598, 297))
    }

    @Test fun cancelledStyleCannotStartADeferredServerAfterLeavingTheMap() {
        layer()
        val client = SatTiles.Client()
        client.close()
        assertNull(OfflineMap.satelliteStyleJson(app, tileUrl = client::urlTemplate))
        assertNull(SatTiles.tileOrParent(10, 598, 297))
    }

    @Test fun closingTheLayerReleasesItsLoopbackPort() {
        val old = SatTiles.urlTemplate(layer())
        assertTrue(accepts(old))
        SatTiles.close()
        assertReleased(old)
        assertTrue(accepts(SatTiles.urlTemplate(file)))
    }

    @Test fun closingTheLayerUnblocksIncompleteLocalTileRequests() {
        val old = SatTiles.urlTemplate(layer())
        socket(old).use { stalled ->
            stalled.getOutputStream().write("GET /".toByteArray())
            SatTiles.close()
            try {
                assertEquals(-1, stalled.getInputStream().read())
            } catch (_: SocketException) {
                // Both immediate close and reset are valid when a client request is incomplete.
            }
        }
        assertReleased(old)
    }
}
