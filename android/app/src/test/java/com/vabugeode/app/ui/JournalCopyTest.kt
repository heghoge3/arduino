package com.vabugeode.app.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.PhotoRemovalWarning
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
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
class JournalCopyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val authority get() = app.packageName + ".files"
    private val prefs get() = app.getSharedPreferences("journal-photos", 0)
    private val destination = Uri.parse("content://documents/export.png")
    private val files = mutableListOf<File>()
    private val refresh = mutableIntStateOf(0)
    private val outgoing = ByteArrayOutputStream()
    private var blocked = false
    private var request = -1
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            if (blocked) throw SecurityException("No document provider")
            request = requestCode
        }
    }

    private fun picture(color: Int): Uri {
        val dir = File(app.filesDir, "restored-photos").apply { mkdirs() }
        val file = File.createTempFile("photo", ".png", dir)
        files += file
        val b = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        file.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }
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

    @Before fun open() {
        val info = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        FileProvider().attachInfo(app, requireNotNull(info))
        prefs.edit().putString("unit-a/77", picture(Color.RED).toString()).commit()
        shadowOf(app.contentResolver).registerOutputStreamSupplier(destination) { outgoing }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    var copying by remember { mutableStateOf(false) }
                    val store = remember(refresh.intValue) { JournalPhoto(app, "unit-a", 77) }
                    PhotoRemovalWarning(store, copying) { copying = it }
                }
            }
        }
        waitFor { compose.onAllNodes(hasText("Сохранить фото") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun choose() {
        compose.onNodeWithText("Сохранить фото").performClick()
        compose.mainClock.advanceTimeBy(300)
    }

    private fun finish(target: Uri?) {
        assertTrue(request >= 0)
        compose.runOnUiThread {
            assertTrue(registry.dispatchResult(
                request, if (target == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                target?.let { Intent().setData(it) },
            ))
        }
        compose.mainClock.advanceTimeBy(350)
        if (target != null) waitFor {
            compose.onAllNodes(hasText("Отдельная копия сохранена") or hasText("Не удалось сохранить фото"))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @After fun close() { files.forEach { it.delete() } }

    @Test fun differentPictureWhilePickerIsOpenNeverCopiesTheWrongOriginal() {
        choose()
        val second = picture(Color.BLUE)
        prefs.edit().putString("unit-a/77", second.toString()).commit()
        compose.runOnUiThread { refresh.intValue++ }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(350)
        finish(destination)
        assertEquals(0, outgoing.size())
        compose.onNodeWithText("Не удалось сохранить фото").assertIsDisplayed()
        assertTrue(files.all { it.exists() })
    }

    @Test fun aSecondUriForTheSourceCannotOverwriteTheOriginal() {
        val source = requireNotNull(JournalPhoto(app, "unit-a", 77).read())
        val alias = source.buildUpon().appendQueryParameter("displayName", "copy.png").build()
        shadowOf(app.contentResolver).registerOutputStreamSupplier(alias) { outgoing }
        val original = files.single().readBytes()
        choose()
        finish(alias)
        compose.onNodeWithText("Не удалось сохранить фото").assertIsDisplayed()
        assertEquals(0, outgoing.size())
        assertArrayEquals(original, files.single().readBytes())
    }

    @Test fun deniedPickerDoesNotCrashAndAllowsRetry() {
        blocked = true
        choose()
        compose.onNodeWithText("Не удалось сохранить фото").assertIsDisplayed()
        blocked = false
        choose()
        finish(destination)
        assertArrayEquals(files.single().readBytes(), outgoing.toByteArray())
    }

    @Test fun cancelledOrInterruptedExportLeavesTheSourceAndAnyPartialDestinationAlone() {
        val original = files.single().readBytes()
        choose()
        finish(null)
        assertEquals(0, outgoing.size())
        shadowOf(app.contentResolver).registerOutputStreamSupplier(destination) {
            object : java.io.OutputStream() {
                override fun write(value: Int) {
                    if (outgoing.size() == 7) throw IOException("Disk full")
                    outgoing.write(value)
                }
            }
        }
        choose()
        finish(destination)
        compose.onNodeWithText("Не удалось сохранить фото").assertIsDisplayed()
        assertArrayEquals(original.copyOf(7), outgoing.toByteArray())
        assertArrayEquals(original, files.single().readBytes())
    }
}
