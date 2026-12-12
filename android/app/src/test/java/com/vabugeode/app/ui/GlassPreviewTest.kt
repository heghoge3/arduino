package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vabugeode.app.ui.screens.GlassSettings
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class GlassPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun samplesAndSwitches() {
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        prefs.edit().putBoolean("STATIC", true).commit()
        compose.setContent { VabuTheme { GlassSettings() } }
        compose.onNodeWithText("Настроить").performClick()
        val view = compose.activity.window.decorView
        val dir = File("build/screenshots").apply { mkdirs() }
        listOf("Закат", "Дождь", "Иней", "Ночь").forEachIndexed { index, name ->
            compose.onNodeWithText(name).performClick()
            compose.onNodeWithText("Образец · $name").assertIsDisplayed()
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(image)) }
            File(dir, "glass-preview-$index.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        compose.onNodeWithText("Свет по солнцу").performClick()
        compose.waitForIdle()
        assertFalse(prefs.getBoolean("LIGHT", true))
    }
}
