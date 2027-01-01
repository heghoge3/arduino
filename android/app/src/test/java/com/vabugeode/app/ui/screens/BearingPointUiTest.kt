package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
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
@Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
class BearingPointUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun narrowLargeTextRetainsExplicitConfirmation() {
        RuntimeEnvironment.setFontScale(1.8f)
        val origin = HikeGoal(8, -42.0, 145.1, GoalIcon.DIAMOND, name = "Родник у старого моста")
        var position: Pair<Double, Double>? = null
        compose.setContent { VabuTheme { BearingPointSheet(origin, {}) { x,y -> position = x to y } } }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Азимут, °").performScrollTo().performTextReplacement("315")
        val field = compose.onNodeWithText("Расстояние, м")
        field.performScrollTo().performTextReplacement("1,5")
        val confirm = compose.onNodeWithText("Проверить точку")
        confirm.performScrollTo().assertIsNotEnabled()
        field.performScrollTo().performTextReplacement("350")
        compose.onNodeWithContentDescription("К списку точек").performScrollTo()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val view = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/goal-bearing-large.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        assertNull(position)
        confirm.performScrollTo().assertIsDisplayed().performClick()
        assertEquals(origin.pointAt(315, 350), position)
    }
}
