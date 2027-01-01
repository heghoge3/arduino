package com.vabugeode.app.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MapInputTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kind = OfflineMap.Kind.SCHEME
    private val path = File(app.filesDir, "maps/" + kind.fileName)
    private val input = File(app.cacheDir, "source.pmtiles")
    private val authority = "com.vabugeode.test.localmap"
    private val uri = Uri.parse("content://$authority/region")
    private val calls = AtomicInteger()

    private fun region(): ByteArray {
        val head = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        head.put("PMTiles".toByteArray()).put(3)
        head.putLong(127).putLong(5)
        head.putLong(132).putLong(2)
        head.putLong(134).putLong(0)
        head.putLong(134).putLong(1)
        head.put(97, 1).put(99, 1)
        return head.array() + byteArrayOf(1, 0, 1, 1, 1, 123, 125, 10)
    }

    private fun register(open: (CancellationSignal?) -> AssetFileDescriptor?) {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "application/octet-stream"
            override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, order: String?): Cursor? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun openTypedAssetFile(uri: Uri, type: String, opts: Bundle?, signal: CancellationSignal?): AssetFileDescriptor? {
                calls.incrementAndGet()
                return open(signal)
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { authority = this@MapInputTest.authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun asset(offset: Long = 0, length: Long = input.length()): AssetFileDescriptor =
        AssetFileDescriptor(ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY), offset, length)

    @After fun cleanup() { OfflineMap.delete(app, kind) }

    @Test fun oneShotDocumentIsCopiedUsingTheHandleThatReportedItsLength() = runBlocking {
        input.writeBytes(region())
        register {
            if (calls.get() > 1) throw FileNotFoundException("single-use handle already consumed")
            asset()
        }
        val copied = OfflineMap.import(app, kind, uri)
        assertEquals(1, calls.get())
        assertTrue(copied.exceptionOrNull()?.toString(), copied.isSuccess)
        assertArrayEquals(input.readBytes(), path.readBytes())
    }

    @Test fun descriptorOffsetAndLengthExcludeUnrelatedProviderBytes() = runBlocking {
        val bytes = region()
        input.writeBytes(ByteArray(5) + bytes + ByteArray(9))
        register { asset(5, bytes.size.toLong()) }
        val copied = OfflineMap.import(app, kind, uri)
        assertTrue(copied.exceptionOrNull()?.toString(), copied.isSuccess)
        assertArrayEquals(bytes, path.readBytes())
        assertEquals(1, calls.get())
    }

    @Test fun providerReportingTooManyBytesCannotReplaceTheOldMap() = runBlocking {
        path.parentFile!!.mkdirs()
        val old = region()
        path.writeBytes(old)
        input.writeBytes(region().also { it[it.lastIndex] = 28 })
        register { asset(length = input.length() + 8) }
        assertTrue(OfflineMap.import(app, kind, uri).isFailure)
        assertArrayEquals(old, path.readBytes())
        assertFalse(File(path.parentFile, path.name + ".tmp").exists())
    }

    @Test fun cancellationReleasesAStreamBlockedWhileReadingTheHeader() = runBlocking {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        path.parentFile!!.mkdirs()
        path.writeBytes(region())
        input.writeBytes(region())
        register { null }
        shadowOf(app.contentResolver).registerInputStream(uri, object : java.io.FileInputStream(input) {
            override fun read(dst: ByteArray, off: Int, len: Int): Int {
                entered.countDown()
                closed.await(4, TimeUnit.SECONDS)
                throw java.io.IOException("reader closed")
            }
            override fun close() { closed.countDown(); super.close() }
        })
        val copy = launch(Dispatchers.IO) { OfflineMap.import(app, kind, uri) }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            copy.cancel()
            assertTrue(closed.await(1, TimeUnit.SECONDS))
        } finally {
            closed.countDown()
            copy.cancelAndJoin()
        }
        assertArrayEquals(region(), path.readBytes())
        assertFalse(File(path.parentFile, path.name + ".tmp").exists())
    }

    @Test fun aBrokenZeroLengthReadCannotBusyLoop() = runBlocking {
        val attempts = AtomicInteger()
        input.writeBytes(region())
        register { null }
        shadowOf(app.contentResolver).registerInputStream(uri, object : java.io.FileInputStream(input) {
            override fun read(dst: ByteArray, off: Int, len: Int): Int {
                check(attempts.incrementAndGet() <= 2)
                return 0
            }
        })
        assertTrue(OfflineMap.import(app, kind, uri).isFailure)
        assertEquals(1, attempts.get())
    }

    @Test fun leavingWhileOpeningNotifiesTheProviderAndKeepsTheOldRegion() = runBlocking {
        val entered = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val cleanup = CountDownLatch(1)
        path.parentFile!!.mkdirs()
        path.writeBytes(region())
        input.writeBytes(region())
        register { signal ->
            signal?.setOnCancelListener { stopped.countDown(); cleanup.countDown() }
            entered.countDown()
            cleanup.await(4, TimeUnit.SECONDS)
            signal?.throwIfCanceled()
            asset()
        }
        val copy = launch(Dispatchers.IO) { OfflineMap.import(app, kind, uri) }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            copy.cancel()
            assertTrue(stopped.await(1, TimeUnit.SECONDS))
        } finally {
            cleanup.countDown()
            copy.cancelAndJoin()
        }
        assertArrayEquals(region(), path.readBytes())
        assertFalse(File(path.parentFile, path.name + ".tmp").exists())
        assertTrue(OfflineMap.state(kind).value is OfflineMap.State.Ready)
    }
}
