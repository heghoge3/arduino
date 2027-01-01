package com.vabugeode.app.data

import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MapPublicationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kind = OfflineMap.Kind.SATELLITE
    private val map = File(app.filesDir, "maps/satellite")
    private val staged = File(app.filesDir, "maps/satellite.tmp")

    private fun prepare(file: File, x: Int): MbTiles.Info {
        file.parentFile!!.mkdirs()
        SatTilesTest.makeMbtiles(file, listOf(Triple(10, x, 297)))
        return MbTiles.fix(file)!!
    }

    @After fun cleanup() { OfflineMap.delete(app, kind) }

    @Test fun failedFinalRenameLeavesPreviousLayerAndDatabaseAvailable() {
        prepare(map, 598)
        val old = SatTiles.urlTemplate(map)
        val before = map.readBytes()
        val failure = runCatching { OfflineMap.publishCopy(kind, staged, map, null) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertArrayEquals(before, map.readBytes())
        assertNotNull(SatTiles.tileOrParent(10, 598, 297))
        assertEquals(old, SatTiles.urlTemplate(map))
    }

    @Test fun openingSameSizeSatelliteDuringRenameMustNotPinTheOldDatabase() {
        prepare(map, 598)
        val info = prepare(staged, 599)
        assertEquals(map.length(), staged.length())
        assertTrue(staged.setLastModified(map.lastModified()))
        assertEquals(staged.lastModified(), map.lastModified())
        SatTiles.urlTemplate(map)
        val enteringRename = CountDownLatch(1)
        val permitRename = CountDownLatch(1)
        val readerStarted = CountDownLatch(1)
        val paused = object : File(staged.path) {
            override fun renameTo(dest: File): Boolean {
                enteringRename.countDown()
                check(permitRename.await(6, TimeUnit.SECONDS))
                return super.renameTo(dest)
            }
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val writer = executor.submit { OfflineMap.publishCopy(kind, paused, map, info) }
            assertTrue(enteringRename.await(3, TimeUnit.SECONDS))
            val opening = executor.submit<String> {
                readerStarted.countDown()
                SatTiles.urlTemplate(map)
            }
            assertTrue(readerStarted.await(3, TimeUnit.SECONDS))
            try { opening.get(250, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { }
            permitRename.countDown()
            writer.get(3, TimeUnit.SECONDS)
            val requested = opening.get(3, TimeUnit.SECONDS)
            assertEquals(requested, SatTiles.urlTemplate(map))
            assertNotNull(SatTiles.tileOrParent(10, 599, 297))
            assertNull(SatTiles.tileOrParent(10, 598, 297))
        } finally {
            permitRename.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun twoIdenticalDescriptionsStillTriggerStyleRefreshAfterReplacement() = runBlocking {
        val input = File(app.cacheDir, "replacement.mbtiles")
        prepare(input, 598)
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isSuccess)
        val first = OfflineMap.state(kind).value as OfflineMap.State.Ready
        prepare(input, 599)
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isSuccess)
        val next = OfflineMap.state(kind).value as OfflineMap.State.Ready
        assertEquals(first.bytes, next.bytes)
        assertEquals(first.info, next.info)
        assertNotEquals(first, next)
    }

    @Test fun unableToCreateStagingFileDoesNotChangeTheVisibleLayer() = runBlocking {
        prepare(map, 598)
        val old = SatTiles.urlTemplate(map)
        val bytes = map.readBytes()
        val input = File(app.cacheDir, "new.mbtiles")
        prepare(input, 599)
        // Simulate an unavailable output path without filling the machine's disk.
        assertTrue(staged.mkdir())
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isFailure)
        assertArrayEquals(bytes, map.readBytes())
        assertEquals(old, SatTiles.urlTemplate(map))
        assertNotNull(SatTiles.tileOrParent(10, 598, 297))
    }

    @Test fun aDamagedSourceKeepsTheOldStyleAndCleansStaging() = runBlocking {
        prepare(map, 598)
        val old = SatTiles.urlTemplate(map)
        val before = map.readBytes()
        val input = File(app.cacheDir, "corrupt.mbtiles")
        input.writeBytes(before.copyOf(512))
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(input)).isFailure)
        assertFalse(staged.exists())
        assertArrayEquals(before, map.readBytes())
        assertEquals(old, SatTiles.urlTemplate(map))
        assertNotNull(SatTiles.tileOrParent(10, 598, 297))
    }
}
