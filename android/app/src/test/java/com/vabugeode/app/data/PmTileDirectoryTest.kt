package com.vabugeode.app.data

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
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
class PmTileDirectoryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val source = File(app.cacheDir, "index.pmtiles")
    private val kind = OfflineMap.Kind.SCHEME
    private val installed = File(app.filesDir, "maps/" + kind.fileName)

    @After fun cleanup() { OfflineMap.delete(app, kind) }

    private fun region(
        entries: List<Pair<Long, Long>> = listOf(0L to 1L),
        min: Int = 0,
        max: Int = 1,
        gzip: Boolean = false,
    ): ByteArray {
        val raw = ByteArrayOutputStream()
        fun number(n: Long) {
            var value = n
            while (value >= 128L) {
                raw.write((value.toInt() and 127) or 128)
                value = value ushr 7
            }
            raw.write(value.toInt())
        }
        number(entries.size.toLong())
        entries.forEach { number(it.first) }
        entries.forEach { number(it.second) }
        entries.forEach { number(1) }
        entries.indices.forEach { number(if (it == 0) 1 else 0) }
        val root = if (!gzip) raw.toByteArray() else ByteArrayOutputStream().also {
            GZIPOutputStream(it).use { output -> output.write(raw.toByteArray()) }
        }.toByteArray()
        val end = 127L + root.size
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        header.putLong(127).putLong(root.size.toLong())
        header.putLong(end).putLong(2)
        header.putLong(end + 2).putLong(0)
        header.putLong(end + 2).putLong(entries.size.toLong())
        header.put(97, if (gzip) 2 else 1).put(99, 1)
        header.put(100, min.toByte()).put(101, max.toByte())
        return header.array() + root + byteArrayOf(123, 125) + ByteArray(entries.size) { 1 }
    }

    private fun reject(bytes: ByteArray) = runBlocking {
        source.writeBytes(region())
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(source)).isSuccess)
        val old = installed.readBytes()
        source.writeBytes(bytes)
        assertTrue(OfflineMap.import(app, kind, Uri.fromFile(source)).isFailure)
        assertArrayEquals(old, installed.readBytes())
    }

    @Test fun reversedZoomRangeCannotReplaceTheMap() = reject(region(min = 5, max = 3))
    @Test fun unreachableTileIdCannotReplaceTheMap() = reject(region(listOf(5L to 1L)))
    @Test fun duplicateDirectoryIdsAreRejected() = reject(region(listOf(0L to 1L, 0L to 1L)))
    @Test fun overlappingCompressedRunsAreRejected() = reject(region(listOf(0L to 2L, 1L to 1L), gzip = true))
    @Test fun longRunCannotOverflowTheZoomRange() = reject(region(listOf(0L to Long.MAX_VALUE), max = 31))

    @Test fun sparseRootsAndTheLastRepresentableTileRemainValid() {
        for (gzip in listOf(false, true)) {
            source.writeBytes(region(listOf(0L to 1L, 4L to 1L), gzip = gzip))
            assertTrue(OfflineMap.validPmTiles(source))
            source.writeBytes(region(listOf(6_148_914_691_236_517_204L to 1L), max = 31, gzip = gzip))
            assertTrue(OfflineMap.validPmTiles(source))
        }
    }
}
