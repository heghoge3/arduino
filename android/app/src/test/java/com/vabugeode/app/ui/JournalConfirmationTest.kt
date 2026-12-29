package com.vabugeode.app.ui

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.JournalPhotoButton
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class JournalConfirmationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("journal-photos", 0)
    private val key = "unit/78"
    private val files = mutableListOf<File>()
    private val authority get() = app.packageName + ".files"

    private fun picture(color: Int): Uri {
        val dir = File(app.filesDir, "restored-photos").apply { mkdirs() }
        val file = File.createTempFile("photo", ".jpg", dir)
        files += file
        val b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        file.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        b.recycle()
        return FileProvider.getUriForFile(app, authority, file)
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(120)
            condition()
        }
    }

    private fun verify(removing: Boolean) {
        val info = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        FileProvider().attachInfo(app, requireNotNull(info))
        val first = picture(Color.GREEN)
        val second = picture(Color.BLUE)
        val original = files.last().readBytes()
        app.getSharedPreferences("backups", 0).edit().putBoolean("enabled", false).commit()
        prefs.edit().putString(key, first.toString()).commit()
        val restore = StateRestorationTester(compose)
        var changes = 0
        restore.setContent {
            VabuTheme {
                val store = remember { JournalPhoto(app, "unit", 78) }
                var current by remember { mutableStateOf(store.read()) }
                current?.let { JournalPhotoButton(store, it) { selected -> changes++; current = selected } }
            }
        }
        compose.onNodeWithContentDescription("Фото похода").performClick()
        waitFor { compose.onAllNodesWithContentDescription("Снимок").fetchSemanticsNodes().isNotEmpty() }
        val action = if (removing) "Убрать фото" else "Заменить"
        val confirmation = if (removing) "Убрать" else "Выбрать другое"
        compose.onNodeWithText(action).performClick()
        compose.onNodeWithText(confirmation).assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(confirmation).assertIsDisplayed()
        prefs.edit().putString(key, second.toString()).commit()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(confirmation).assertDoesNotExist()
        waitFor { compose.onAllNodesWithContentDescription("Снимок").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, changes)
        assertEquals(second.toString(), prefs.getString(key, null))
        assertArrayEquals(original, files.last().readBytes())
        compose.onNodeWithText("Закрыть").performClick()
        compose.onNodeWithText("Фото похода").assertDoesNotExist()
    }

    @After fun close() { files.forEach { it.delete() } }
    @Test fun restoredRemovalBelongsToThePhotoActuallySeen() = verify(true)
    @Test fun restoredReplacementBelongsToThePhotoActuallySeen() = verify(false)
}
