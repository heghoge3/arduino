package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.screens.GlassSettings
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun oneInvalidSwitchDoesNotBlockReadingOrChangingOtherEffects() {
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        prefs.edit().putString("TILT", "old").putBoolean("LIGHT", false).commit()
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) { GlassSettings() }
                }
            }
        }
        compose.onNodeWithText("Живое стекло").performClick()
        val light = compose.onNodeWithText("Свет по солнцу")
        light.performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()
        assertTrue(prefs.getBoolean("LIGHT", false))
        assertEquals("old", prefs.getString("TILT", null))
        val tilt = compose.onNodeWithText("Блик при наклоне")
        tilt.performScrollTo().assertIsOn().performClick()
        compose.waitForIdle()
        assertFalse(prefs.getBoolean("TILT", true))
        compose.runOnIdle { prefs.edit().putInt("LIGHT", 1).commit() }
        compose.waitForIdle()
        light.assertIsOn()
        tilt.assertIsOff()
    }
}
