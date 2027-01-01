package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.protocol.HikeStateMsg
import java.time.*
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
class NameDialogSizeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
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


    private val begin = LocalDateTime.of(2026, 12, 27, 23, 39).atZone(ZoneId.systemDefault()).toInstant()
    private val hike = HikeSummary("test", begin.epochSecond, null, begin.toEpochMilli(),
        begin.plusSeconds(8 * 3600 + 45 * 60L).toEpochMilli(), 0.0, 19.1, 23.9, 2, 0, 980, HikeStateMsg.ENDED)

    private fun show(h: HikeSummary) {
        compose.setContent { VabuTheme {
            RenameHikeDialog(h, onDismiss = { fail() }) { target, value ->
                assertEquals(h, target)
                fail(value)
                true
            }
        } }
    }

    @Test fun opensUnnamedHikeOnAnOddPixelWidth() {
        show(hike)
        capture("rename-blank")
        compose.onNodeWithText("Название похода").assertIsDisplayed()
        compose.onNodeWithText("Сохранить").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowName() {
        RuntimeEnvironment.setFontScale(2f)
        show(hike.copy(name = "Лесная тропа"))
        capture("rename-large")
        compose.onNodeWithText("Сохранить").assertIsDisplayed()
    }
}
