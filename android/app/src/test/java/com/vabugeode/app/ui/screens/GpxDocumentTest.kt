package com.vabugeode.app.ui.screens

import android.net.Uri
import com.vabugeode.app.data.GpxOptions
import com.vabugeode.app.data.GpxSummary
import com.vabugeode.app.data.GpxTrack
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GpxDocumentTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val pin = Mark(1, 1_798_761_600_000L, MarkType.TEXT, "Привал", 1.0, 20.0)
    private val copy = GpxTrack(emptyList(), listOf(pin), GpxOptions(marks = true))
    private val uri = Uri.parse("content://test-document/path/file.gpx")

    @Test fun neverOpensLocalFilesTheOwnProviderOrAnEmptySelection() {
        val own = "${app.packageName}.files"
        for (location in listOf("file:///data/example", "content:///x", "content://$own/x",
            "content://0@$own/x", "content://10%40$own/x", "content://0@/x")) {
            val result = Uri.parse(location)
            Shadows.shadowOf(app.contentResolver).registerOutputStreamSupplier(result) {
                fail("Unexpected output stream for $location")
                ByteArrayOutputStream()
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { saveGpxDocument(app, result, copy, copy.summary()) }
            }
        }
        Shadows.shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) {
            fail("Unexpected output stream for empty export")
            ByteArrayOutputStream()
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { saveGpxDocument(app, uri, copy, GpxSummary(0, 0, 0)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { saveGpxDocument(app, uri, GpxTrack(emptyList(), listOf(pin), GpxOptions()), copy.summary()) }
        }
    }

    @Test fun closeAndFlushErrorsAreNeverReportedAsSuccess() {
        for (failClosing in listOf(true, false)) {
            var closes = 0
            Shadows.shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) {
                object : ByteArrayOutputStream() {
                    override fun flush() {
                        if (!failClosing) throw IOException("flush")
                    }
                    override fun close() {
                        closes++
                        if (failClosing) throw IOException("close")
                    }
                }
            }
            val failure = assertThrows(IOException::class.java) {
                runBlocking { saveGpxDocument(app, uri, copy, copy.summary()) }
            }
            assertEquals(if (failClosing) "close" else "flush", failure.message)
            assertEquals(1, closes)
        }
    }

    @Test fun permissionLostReportedAndRetryWritesTheExpectedData() {
        val shadow = Shadows.shadowOf(app.contentResolver)
        shadow.registerOutputStreamSupplier(uri) { throw SecurityException("lost") }
        assertThrows(SecurityException::class.java) {
            runBlocking { saveGpxDocument(app, uri, copy, copy.summary()) }
        }
        val data = ByteArrayOutputStream()
        shadow.registerOutputStreamSupplier(uri) { data }
        runBlocking { saveGpxDocument(app, uri, copy, copy.summary()) }
        val text = data.toString("UTF-8")
        assertTrue(text.contains("Привал"))
        assertTrue(text.endsWith("</gpx>\n"))
    }
}
