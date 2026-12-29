package com.vabugeode.app.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.JournalPhotoButton
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h740dp-xhdpi")
class JournalLocationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val warning = "В фото есть координаты."
    private val file by lazy {
        File.createTempFile("photo", ".jpg", File(app.filesDir, "restored-photos").apply { mkdirs() })
    }

    private fun photo(gps: Boolean) {
        val picture = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        picture.eraseColor(Color.rgb(38, 89, 106))
        file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        picture.recycle()
        if (gps) ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "60/1,9/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "30/1,18/1,0/1")
            saveAttributes()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(120)
            condition()
        }
        compose.mainClock.advanceTimeBy(300)
    }

    private fun verify(gps: Boolean, scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val authority = app.packageName + ".files"
        val info = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        FileProvider().attachInfo(app, requireNotNull(info))
        photo(gps)
        val original = file.readBytes()
        val uri = FileProvider.getUriForFile(app, authority, file)
        app.getSharedPreferences("journal-photos", 0).edit().putString("unit-a/77", uri.toString()).commit()
        val store = JournalPhoto(app, "unit-a", 77)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    JournalPhotoButton(store, uri) { fail("Unexpected photo change") }
                }
            }
        }
        compose.onNodeWithContentDescription("Фото похода").performClick()
        waitFor { compose.onAllNodesWithContentDescription("Снимок").fetchSemanticsNodes().isNotEmpty() }
        fun checkNotice() {
            if (gps) compose.onNodeWithText(warning).assertIsDisplayed()
            else compose.onNodeWithText(warning).assertDoesNotExist()
            compose.onNodeWithText("60/1", substring = true).assertDoesNotExist()
        }
        checkNotice()
        compose.onNodeWithText("Открыть фото").performScrollTo().assertIsEnabled().performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("image/*", intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        compose.onNodeWithText("Убрать фото").performScrollTo().performClick()
        waitFor { compose.onAllNodes(hasText("Сохранить фото") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        checkNotice()
        compose.onNodeWithText("Сохранить фото").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Отмена").performClick()
        waitFor { compose.onAllNodesWithContentDescription("Снимок").fetchSemanticsNodes().isNotEmpty() }
        checkNotice()
        compose.onNodeWithText("Закрыть").performClick()
        waitFor { compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isEmpty() }
        assertArrayEquals(original, file.readBytes())
        assertEquals(uri, store.read())
    }

    @After fun close() { file.delete() }
    @Test fun locationIsNotDisclosedInTextAndOriginalIsReadOnly() = verify(true, 1.4f)

    @Test @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun plainPhotoGetsNoExtraWarning() = verify(false, 1f)
}
