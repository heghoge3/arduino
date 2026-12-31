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
import java.time.Instant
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
class PhotoMomentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private var request = -1
    private var chosen: Long? = null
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

    private fun open(pins: ReplayPins? = null) {
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                VabuTheme {
                    val start = Instant.parse("2026-10-24T11:00:00Z").toEpochMilli()
                    ReplayClockSheet(start, start + 24*3600_000L, start, ZoneId.of("Europe/Berlin"), {}, pins) { chosen = it }
                }
            }
        }
    }

    private fun pick(uri: Uri?, message: String? = null) {
        request = -1
        compose.onNodeWithText("По фото").performScrollTo().performClick()
        assertTrue(request >= 0)
        compose.runOnUiThread {
            assertTrue(registry.dispatchResult(request, if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                uri?.let { Intent().setData(it) }))
        }
        if (message != null) compose.waitUntil(10_000) {
            compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(chosen)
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

    @Test fun photoIdentifiesOneOfTwoRealFixesWithTheSameLocalTimeAndDoesNotSaveUntilConfirmed() {
        val sample = com.vabugeode.app.data.HikeImprintTest().walk(0).first()
        val first = sample.copy(tsUtcMs = Instant.parse("2026-10-25T00:15:00Z").toEpochMilli())
        val second = sample.copy(tsUtcMs = first.tsUtcMs + 3_600_000, lon = 14.0)
        val saved = mutableListOf<Long>()
        open(ReplayPins(listOf(first, second), emptyList()) { position, _ -> saved.add(position.tsUtcMs) })
        pick(testPhoto("unclear", "2026:10:25 02:15:00"), "В этот день часы перевели назад")
        compose.onNodeWithText("Поставить метку").assertDoesNotExist()
        pick(testPhoto("late", "2026:10:25 02:15:00", "+01:00"), "Учтён часовой пояс снимка")
        compose.onNodeWithText("Поставить метку").performScrollTo().performClick()
        compose.onNodeWithText("GPS · 02:15:00").assertExists()
        assertTrue(saved.isEmpty())
        compose.onNodeWithText("Сохранить").performScrollTo().performClick()
        assertEquals(listOf(second.tsUtcMs), saved)
        assertEquals(second.tsUtcMs, chosen)
        assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test fun onlyOriginalTimestampSelectsTheRightRepeatedHourAndAlwaysNeedsConfirmation() {
        open()
        capture("clock-empty-normal")
        val secondHour = testPhoto("second", "2026:10:25 02:15:00", "+01:00")
        pick(null)
        pick(testPhoto("edited", null), "Нет времени съёмки")
        compose.onNodeWithText("Показать").assertIsNotEnabled()
        pick(testPhoto("older", "2026:09:25 12:45:00"), "Снимок вне похода")
        pick(secondHour, "Учтён часовой пояс снимка")
        capture("clock-photo-normal")
        compose.onNodeWithText("Показать").performClick()
        assertEquals(Instant.parse("2026-10-25T01:15:00Z").toEpochMilli(), chosen)
        assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aMissingZoneIsVisibleAndManualEditOverridesThePhoto() {
        RuntimeEnvironment.setFontScale(2f)
        open()
        capture("clock-empty-large")
        val revoked = Uri.parse("content://gallery/revoked")
        shadowOf(app.contentResolver).registerInputStreamSupplier(revoked) { throw SecurityException() }
        pick(revoked, "Не удалось прочитать время")
        pick(testPhoto("local", "2026:10:25 09:11:35"), "Часовой пояс телефона")
        capture("clock-photo-large")
        compose.onNodeWithTag("replay-clock-input").performTextReplacement("0815")
        compose.onNodeWithText("Часовой пояс телефона").assertDoesNotExist()
        compose.onNodeWithText("Показать").performScrollTo().performClick()
        assertEquals(Instant.parse("2026-10-25T07:15:00Z").toEpochMilli(), chosen)
    }
}
