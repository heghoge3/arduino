package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.JournalPhotoButton
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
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
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class JournalReadBudgetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(120)
            condition()
        }
        compose.mainClock.advanceTimeBy(300)
    }
    private fun preview() = waitFor {
        compose.onAllNodesWithContentDescription("Снимок").fetchSemanticsNodes().isNotEmpty()
    }

    private fun count(imported: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val key = "read-test/177"
        val uri = if (imported) Uri.parse("content://${app.packageName}.files/restored-photos/preview.jpg")
            else Uri.parse("content://gallery/preview.jpg")
        val bytes = ByteArrayOutputStream().use { out ->
            val image = Bitmap.createBitmap(1400, 920, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.rgb(38, 89, 106))
            assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 98, out))
            image.recycle()
            out.toByteArray()
        }
        val opens = AtomicInteger()
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            opens.incrementAndGet()
            bytes.inputStream()
        }
        app.getSharedPreferences("journal-photos", 0).edit().putString(key, uri.toString()).commit()
        val store = JournalPhoto(app, "read-test", 177)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { JournalPhotoButton(store, uri) { fail("Unexpected mutation") } } }
        fun open() {
            compose.onNodeWithContentDescription("Фото похода").performClick()
            preview()
        }
        fun close() {
            compose.onNodeWithText("Закрыть").performClick()
            waitFor { compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isEmpty() }
        }
        open()
        val initial = opens.get()
        assertTrue(initial > 0)
        val actions = if (imported) listOf("Убрать фото", "Заменить") else listOf("Убрать фото")
        for (action in actions) {
            compose.onNodeWithText(action).performClick()
            val ready = if (imported) "Сохранить фото" else "Отмена"
            waitFor { compose.onAllNodes(hasText(ready) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            val atConfirmation = opens.get()
            compose.onNodeWithText("Отмена").performClick()
            preview()
            if (imported) assertEquals(atConfirmation, opens.get())
            else assertTrue(opens.get() > atConfirmation)
        }
        close()
        val beforeReopen = opens.get()
        open()
        assertTrue(opens.get() > beforeReopen)
        assertEquals(uri, store.read())
        close()
    }

    @Test fun cancelKeepsOnlyTheCurrentImportedPreviewUntilTheDialogCloses() = count(true)
    @Test fun cancellingRemovalOfAnExternalPhotoStillRefreshesTheProvider() = count(false)

    @Test fun revokedGalleryAccessNeverShowsTheLastPreviewOrRemovesTheLink() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://gallery/tour/463")
        val bytes = ByteArrayOutputStream().use { out ->
            val image = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.rgb(38, 89, 106))
            assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 98, out))
            image.recycle()
            out.toByteArray()
        }
        val resolver = shadowOf(app.contentResolver)
        resolver.registerInputStreamSupplier(uri) { bytes.inputStream() }
        app.getSharedPreferences("journal-photos", 0).edit().putString("public/463", uri.toString()).commit()
        val store = JournalPhoto(app, "public", 463)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { JournalPhotoButton(store, uri) { fail("Unexpected mutation") } } }
        fun open() = compose.onNodeWithContentDescription("Фото похода").performClick()
        fun close() {
            compose.onNodeWithText("Закрыть").performClick()
            waitFor { compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isEmpty() }
        }
        open()
        preview()
        close()
        resolver.registerInputStreamSupplier(uri) { throw SecurityException() }
        open()
        waitFor { compose.onAllNodesWithText("Не удалось показать фото").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Снимок").assertDoesNotExist()
        compose.onNodeWithText("Открыть оригинал").assertIsEnabled()
        assertEquals(uri, store.read())
        close()
        resolver.registerInputStreamSupplier(uri) { bytes.inputStream() }
        open()
        preview()
        compose.onNodeWithText("Не удалось показать фото").assertDoesNotExist()
        close()
        assertEquals(uri, store.read())
    }
}
