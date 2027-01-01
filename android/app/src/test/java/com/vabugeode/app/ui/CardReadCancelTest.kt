package com.vabugeode.app.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.screens.CardReportScreen
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardReadCancelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val open = mutableStateOf(true)
    private val first = Uri.parse("content://test/first-card")
    private val next = Uri.parse("content://test/other-card")
    private val log = "2026-12-30 02:39:07 +100 I SYS включение #42: питание (код 1), прошивка 0.1.64\n" +
        "2026-12-30 02:39:07 +100 I SYS перезагрузки: питание 11, сбой 0, сторож 0, про"
    private class Blocked : InputStream() {
        val reading = CountDownLatch(1)
        val closed = CountDownLatch(1)
        override fun read(): Int {
            reading.countDown()
            check(closed.await(25, TimeUnit.SECONDS))
            return -1
        }
        override fun close() { closed.countDown() }
    }

    private fun show() {
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    if (open.value) CardReportScreen(first, PaddingValues(0.dp), {}) { open.value = false }
                }
            }
        }
    }

    @Test fun leavingAStalledPrimaryReadClosesTheProvider() {
        val stream = Blocked()
        shadowOf(compose.activity.contentResolver).registerInputStreamSupplier(first) { stream }
        try {
            show()
            compose.onNodeWithContentDescription("Назад в журнал").assertExists()
            assertTrue(stream.reading.await(5, TimeUnit.SECONDS))
            compose.onNodeWithContentDescription("Назад в журнал").performClick()
            compose.onNodeWithContentDescription("Назад в журнал").assertDoesNotExist()
            assertTrue("file still open", stream.closed.await(2, TimeUnit.SECONDS))
        } finally { stream.close() }
    }

    private fun select() {
        compose.onNodeWithText("Сравнить запуски").performScrollTo().performClick()
        val activity = shadowOf(compose.activity)
        val request = activity.nextStartedActivityForResult
        compose.runOnUiThread {
            activity.receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(next))
        }
    }

    private fun interrupted(scale: Float, label: String) {
        RuntimeEnvironment.setFontScale(scale)
        val stream = Blocked()
        val provider = shadowOf(compose.activity.contentResolver)
        provider.registerInputStreamSupplier(first) { log.byteInputStream() }
        provider.registerInputStreamSupplier(next) { stream }
        try {
            show()
            compose.waitUntil(10000) { compose.onAllNodesWithText("Сравнить запуски").fetchSemanticsNodes().isNotEmpty() }
            select()
            compose.onNodeWithText("Прервать").performScrollTo().assertIsDisplayed()
            assertTrue(stream.reading.await(5, TimeUnit.SECONDS))
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(bitmap)) }
            val dir = File("build/screenshots").apply { mkdirs() }
            File(dir, "log-interrupt-$label.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            compose.onNodeWithText("Прервать").performClick()
            compose.onNodeWithText("Сравнить запуски").assertExists()
            assertTrue(stream.closed.await(2, TimeUnit.SECONDS))
            compose.onNodeWithText("Нужен журнал", substring = true).assertDoesNotExist()
            compose.onNodeWithText("№42").assertExists()
            provider.registerInputStreamSupplier(next) {
                log.replace("#42", "#45").replace("питание 11", "питание 14").byteInputStream()
            }
            select()
            compose.waitUntil(10000) { compose.onAllNodesWithText("+3").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("№42 → №45").assertExists()
        } finally { stream.close() }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun cancelAndRetryNarrow() = interrupted(2f, "large")
    @Test @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun cancelAndRetry() = interrupted(1f, "normal")
}
