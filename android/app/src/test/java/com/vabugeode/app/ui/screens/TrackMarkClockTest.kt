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
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.ZoneId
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
class TrackMarkClockTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private var request = -1
    private val registry = object : ActivityResultRegistry() {
        override fun <I,O> onLaunch(requestCode: Int, contract: ActivityResultContract<I,O>, input: I,
            options: ActivityOptionsCompat?) {
            request = requestCode
        }
    }

    private fun testPhoto(label: String, date: String?, offset: String? = null): Uri {
        val file = File.createTempFile("moment", ".jpg", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            bitmap.recycle()
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_DATETIME, "2024:01:01 00:00:00")
                if (date != null) setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
                if (offset != null) setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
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

    private val drafts = mutableListOf<String>()
    private val startInstant = LocalDateTime.parse("2026-12-29T11:24:00")
        .atZone(ZoneId.systemDefault()).toInstant()
    private fun start() {
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val point = com.vabugeode.app.data.HikeImprintTest().walk(0).first()
        val time = startInstant.toEpochMilli()
        val track = listOf(0, 20, 40, 60, 80).map { seconds ->
            point.copy(tsUtcMs = time + seconds * 1000L, lat = 60.15000 + seconds * .00001, lon = 30.06123,
                steps = seconds, measurementGap = seconds == 40)
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                VabuTheme {
                    NewRouteMark(emptyList(), emptyList(), null, track, null, {}, {}, {}) { _, _, name ->
                        drafts += name
                    }
                }
            }
        }
        tap("Из трека")
    }
    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun exercise(prefix: String) {
        start()
        capture("track-clock-$prefix")
        tap("11:25:20")
        val input = compose.onNodeWithTag("replay-clock-input")
        input.performTextReplacement("112440")
        compose.onNodeWithText("Рядом нет надёжной точки GPS").assertExists()
        compose.onNodeWithText("Найти точку").assertIsNotEnabled()
        capture("track-missing-$prefix")
        input.performTextReplacement("112417")
        compose.onNodeWithText("Найти точку").assertIsEnabled()
        tap("Найти точку")
        compose.onNodeWithText("11:24:20").assertExists()
        assertTrue(drafts.isEmpty())
        tap("Проверить точку")
        assertEquals(listOf("Трек · 11:24:20"), drafts)
    }

    @Test fun lookupShowsRealFixAndNeedsConfirmation() = exercise("live")

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun doubledNarrow() {
        RuntimeEnvironment.setFontScale(2f)
        exercise("large")
    }

    @Test fun sliderSkipsTheGapAndKeepsTheOriginalSampleTime() {
        start()
        val progress = compose.onNodeWithContentDescription("Время на треке")
        progress.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.34f) }
        compose.onNodeWithText("11:24:20").assertExists()
        compose.onNodeWithContentDescription("Следующий замер").performClick()
        compose.onNodeWithText("11:25:00").assertExists()
        assertTrue(drafts.isEmpty())
    }

    @Test fun choosePhotoWithoutGpsByOriginalTime() {
        start()
        tap("11:25:20")
        tap("По фото")
        assertTrue(request >= 0)
        val atCamera = startInstant.plusSeconds(17).atOffset(ZoneOffset.ofHours(3))
            .format(DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT))
        val uri = testPhoto("on-hike", atCamera, "+03:00")
        compose.runOnUiThread { assertTrue(registry.dispatchResult(request, Activity.RESULT_OK, Intent().setData(uri))) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Учтён часовой пояс снимка").fetchSemanticsNodes().isNotEmpty()
        }
        capture("track-clock-photo")
        tap("Найти точку")
        compose.onNodeWithText("11:24:20").assertExists()
        assertTrue(drafts.isEmpty())
    }
}
