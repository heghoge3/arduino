package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import com.vabugeode.app.ui.screens.journalThumbnail
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34, 35])
class JournalImageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val resolver get() = app.contentResolver
    private val staged = mutableListOf<File>()
    private fun picture(orientation: Int, gps: Boolean): File {
        val dir = File(app.filesDir, "restored-photos").apply { mkdirs() }
        val file = File.createTempFile("photo", ".jpg", dir)
        staged += file
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val pixels = IntArray(240 * 120) { i -> colors[(i % 240) / 120 + 2 * (i / 240 / 60)] }
        val bitmap = Bitmap.createBitmap(pixels, 240, 120, Bitmap.Config.ARGB_8888)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 99, it)) }
        bitmap.recycle()
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            if (gps) {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "60/1,9/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "30/1,18/1,0/1")
            }
            saveAttributes()
        }
        return file
    }
    private fun corners(b: Bitmap): String {
        fun sample(x: Int, y: Int): Char {
            val color = b.getPixel(x, y)
            val (r, g, blue) = listOf(Color.red(color), Color.green(color), Color.blue(color))
            return when {
                r > 180 && g > 180 -> 'Y'
                r > 180 -> 'R'
                g > 180 -> 'G'
                blue > 180 -> 'B'
                else -> '-'
            }
        }
        val right = b.width - 6
        val bottom = b.height - 6
        return "" + sample(5, 5) + sample(right, 5) + sample(5, bottom) + sample(right, bottom)
    }
    private fun attach() {
        val authority = app.packageName + ".files"
        val info = app.packageManager.resolveContentProvider(authority, android.content.pm.PackageManager.GET_META_DATA)
        FileProvider().attachInfo(app, requireNotNull(info))
    }
    @After fun close() { staged.forEach { it.delete() } }

    @Test fun importedAndStreamOnlyPicturesSupportAllEightExifOrientations() {
        attach()
        val expected = listOf("RGBY", "GRYB", "YBGR", "BYRG", "RBGY", "BRYG", "YGBR", "GYRB")
        for (i in 1..8) {
            val file = picture(i, i % 2 == 0)
            val original = file.readBytes()
            val imported = FileProvider.getUriForFile(app, app.packageName + ".files", file)
            val streamOnly = Uri.parse("content://gallery/forest-$i")
            shadowOf(resolver).registerInputStreamSupplier(streamOnly) { file.inputStream() }
            for (uri in listOf(imported, streamOnly)) {
                val b = requireNotNull(resolver.journalThumbnail(uri, provider = uri != imported))
                assertEquals("orientation $i", expected[i - 1], corners(b))
                assertEquals(if (i < 5) 240 else 120, b.width)
                assertEquals(if (i < 5) 120 else 240, b.height)
                b.recycle()
            }
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test fun evenAPanoramaUsesASmallBitmapAndReadFailuresLeaveNoPreview() {
        val uri = Uri.parse("content://gallery/panorama")
        val data = ByteArrayOutputStream().use { out ->
            val wide = Bitmap.createBitmap(8192, 512, Bitmap.Config.ARGB_8888)
            assertTrue(wide.compress(Bitmap.CompressFormat.PNG, 100, out))
            wide.recycle()
            out.toByteArray()
        }
        shadowOf(resolver).registerInputStreamSupplier(uri) { data.inputStream() }
        val preview = requireNotNull(resolver.journalThumbnail(uri, provider = false))
        assertTrue(preview.width <= 768)
        assertEquals(16, preview.width / preview.height)
        assertTrue(preview.allocationByteCount <= 768 * 768 * 4)
        preview.recycle()
        shadowOf(resolver).registerInputStreamSupplier(uri) { throw SecurityException() }
        assertNull(resolver.journalThumbnail(uri, provider = false))
    }
}
