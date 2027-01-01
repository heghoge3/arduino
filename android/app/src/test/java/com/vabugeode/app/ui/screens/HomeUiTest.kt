package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
class HomeUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun daylightCalculatorAndArcHaveSeparateActions() {
        var opened = false
        compose.setContent {
            VabuTheme {
                HomeSolarArc(HomeSkyInterval(3_600_000L, 28_800_000L, 12_600_000L, true)) { opened = true }
            }
        }
        compose.onNodeWithText("До заката").assertIsDisplayed()
        compose.onNodeWithTag("home-sun").performClick()
        compose.onNodeWithText("Световой день").assertIsDisplayed()
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithTag("daylight-open").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun reflectionFollowsTheLightSwitchAndPassesTapsToTheGlass() {
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        var taps = 0
        var light = false
        compose.setContent {
            VabuTheme {
                val reflection = homeLight(null)
                SideEffect { light = reflection != Modifier }
                Box(Modifier.size(160.dp, 80.dp).testTag("glass").then(reflection)) {
                    Box(Modifier.size(160.dp, 80.dp).frameAction(Palette.Geo) { taps++ })
                }
            }
        }
        compose.runOnIdle { assertTrue(light) }
        compose.onNodeWithTag("glass").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, taps)
            prefs.edit().putBoolean("LIGHT", false).apply()
        }
        compose.runOnIdle { assertFalse(light) }
    }
}
