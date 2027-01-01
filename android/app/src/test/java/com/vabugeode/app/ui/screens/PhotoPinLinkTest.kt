package com.vabugeode.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
class PhotoPinLinkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private var request = -1
    private val drafts = mutableListOf<Pair<Double, Double>>()
    private val registry = object : ActivityResultRegistry() {
        override fun <I,O> onLaunch(requestCode: Int, contract: ActivityResultContract<I,O>, input: I,
            options: ActivityOptionsCompat?) {
            assertTrue(contract is androidx.activity.result.contract.ActivityResultContracts.OpenDocument)
            assertEquals(listOf("image/*"), (input as Array<*>).toList())
            request = requestCode
        }
    }

    private fun testPhoto(label: String, location: Boolean): Uri {
        val file = File.createTempFile("moment", ".jpg", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            bitmap.recycle()
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_DATETIME, "2024:01:01 00:00:00")
                if (location) {
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "S")
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE, "59/1,55/1,480/10")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "W")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "120/1,7/1,24/1")
                    setAttribute(ExifInterface.TAG_GPS_MAP_DATUM, "WGS-84")
                }
                saveAttributes()
            }
            val uri = Uri.parse("content://gallery/$label")
            val bytes = file.readBytes()
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
            return uri
        } finally {
            file.delete()
        }
    }

    private val visible = androidx.compose.runtime.mutableStateOf(true)
    private fun open(scale: Float = 1f) {
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                VabuTheme {
                    if (visible.value) NewRouteMark(
                        emptyList(), emptyList(), null, emptyList(), {}, {}, {}, {},
                        preview = { lat, lon, _ -> drafts += lat to lon })
                }
            }
        }
        compose.mainClock.advanceTimeBy(600)
    }

    private fun start() {
        request = -1
        compose.onNodeWithText("Место съёмки").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(request >= 0)
    }

    private fun deliver(uri: Uri?) {
        compose.runOnUiThread {
            registry.dispatchResult(request, if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                uri?.let { Intent().setData(it) })
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    @Test fun explicitPhotoOnlyOpensADraftWithTheCorrectHemisphere() {
        open()
        capture("photo-pin-source")
        start()
        deliver(null)
        assertTrue(drafts.isEmpty())
        start()
        deliver(testPhoto("redacted", false))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("В снимке нет координат").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("В снимке нет координат").performScrollTo().assertIsDisplayed()
        capture("photo-pin-redacted")
        assertTrue(drafts.isEmpty())
        start()
        deliver(testPhoto("located", true))
        compose.waitUntil(10_000) { drafts.isNotEmpty() }
        assertEquals(-59.93, drafts.single().first, 1e-8)
        assertEquals(-120.1233333333, drafts.single().second, 1e-8)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun invalidSourceCanBeRetriedAtDoubleTextSize() {
        open(2f)
        start()
        deliver(Uri.parse("file:///ignored"))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Не удалось прочитать снимок").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Не удалось прочитать снимок").performScrollTo().assertIsDisplayed()
        capture("photo-pin-large")
        start()
        deliver(null)
        assertTrue(drafts.isEmpty())
    }

    @Test fun closingTheSourcePickerDiscardsALateReturn() {
        open()
        start()
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        deliver(testPhoto("late", true))
        compose.runOnIdle { visible.value = true }
        compose.waitForIdle()
        assertTrue(drafts.isEmpty())
        compose.onNodeWithText("Место съёмки").assertExists()
    }

    private class SlowPhoto : InputStream() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val closed = AtomicInteger()
        override fun read(): Int {
            started.countDown()
            // Even after close(), a slow provider may return a late error.
            finish.await(20, TimeUnit.SECONDS)
            return -1
        }
        override fun close() { closed.incrementAndGet() }
    }

    private fun openSlow(photo: SlowPhoto) {
        val uri = Uri.parse("content://test-photos/slow")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { photo }
        start()
        deliver(uri)
        assertTrue(photo.started.await(5, TimeUnit.SECONDS))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun interruptedPhotoCanBeReplacedEvenBeforeTheOldProviderReturns() {
        val slow = SlowPhoto()
        open(2f)
        try {
            openSlow(slow)
            val stop = compose.onNodeWithText("Прервать чтение").performScrollTo().assertIsDisplayed()
            capture("photo-pin-stop")
            stop.performClick()
            compose.waitUntil(4_000) { slow.closed.get() == 1 }
            start()
            deliver(testPhoto("replacement", true))
            compose.waitUntil(6_000) { drafts.size == 1 }
            assertEquals(-59.93, drafts.single().first, 1e-8)
        } finally { slow.finish.countDown() }
        compose.waitForIdle()
        compose.onNodeWithText("Место съёмки").assertExists()
        compose.onNodeWithText("Не удалось прочитать снимок").assertDoesNotExist()
        assertEquals(1, slow.closed.get())
        assertEquals(1, drafts.size)
    }

    @Test fun leavingSourceClosesTheOpenPhotoStream() {
        open()
        val slow = SlowPhoto()
        try {
            openSlow(slow)
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            compose.onNodeWithText("Прервать чтение").assertDoesNotExist()
            compose.waitUntil(4_000) { slow.closed.get() == 1 }
            compose.runOnIdle { visible.value = true }
        } finally { slow.finish.countDown() }
        compose.waitForIdle()
        compose.onNodeWithText("Место съёмки").assertExists()
        assertTrue(drafts.isEmpty())
        assertEquals(1, slow.closed.get())
    }
}
