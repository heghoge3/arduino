package com.vabugeode.app.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.media.ExifInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.ui.test.junit4.StateRestorationTester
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
class JournalExportStateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val authority get() = app.packageName + ".files"
    private val prefs get() = app.getSharedPreferences("journal-photos", 0)
    private val destination = Uri.parse("content://documents/export.jpg")
    private val restore by lazy { StateRestorationTester(compose) }
    private val files = mutableListOf<File>()
    private val refresh = mutableIntStateOf(0)
    private val outgoing = ByteArrayOutputStream()
    private var request = -1
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            request = requestCode
        }
    }

    private fun picture(color: Int, gps: Boolean = false): Uri {
        val dir = File(app.filesDir, "restored-photos").apply { mkdirs() }
        val file = File.createTempFile("photo", ".jpg", dir)
        files += file
        val b = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        file.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        b.recycle()
        if (gps) ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "60/1,9/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "30/1,18/1,0/1")
            saveAttributes()
        }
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
        restore.setContent {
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

    @After fun close() { files.forEach { it.delete() } }

    @Test fun aNewSourceNeedsItsOwnMetadataBeforeExport() {
        val next = picture(Color.BLUE, gps = true)
        val file = files.last()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        shadowOf(app.contentResolver).registerInputStreamSupplier(next) {
            entered.countDown()
            check(resume.await(30, TimeUnit.SECONDS))
            file.inputStream()
        }
        try {
            prefs.edit().putString("unit-a/77", next.toString()).commit()
            compose.runOnUiThread { refresh.intValue++ }
            compose.mainClock.advanceTimeBy(300)
            waitFor { entered.count == 0L }
            compose.onNodeWithText("Сохранить фото").assertIsNotEnabled()
        } finally {
            resume.countDown()
        }
        waitFor { compose.onAllNodesWithText("В фото есть координаты.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Сохранить фото").assertIsEnabled()
        assertEquals(0, outgoing.size())
    }

    @Test fun restoredCopyReceiptCannotBelongToADifferentPhoto() {
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Сохранить фото").performClick()
        compose.mainClock.advanceTimeBy(300)
        assertTrue(request >= 0)
        compose.runOnUiThread {
            assertTrue(registry.dispatchResult(request, Activity.RESULT_OK, Intent().setData(destination)))
        }
        val receipt = "Отдельная копия сохранена"
        waitFor { compose.onAllNodesWithText(receipt).fetchSemanticsNodes().isNotEmpty() }
        val original = files.single().readBytes()
        assertArrayEquals(original, outgoing.toByteArray())
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(receipt).assertIsDisplayed()
        prefs.edit().putString("unit-a/77", picture(Color.BLUE, gps = true).toString()).commit()
        restore.emulateSavedInstanceStateRestore()
        waitFor { compose.onAllNodesWithText("В фото есть координаты.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(receipt).assertDoesNotExist()
        waitFor { compose.onAllNodes(hasText("Сохранить фото") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        assertArrayEquals(original, outgoing.toByteArray())
    }
}
