package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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

    @Test fun cadenceGoalDoesNotReplaceTheMeasurement() {
        var opened = false
        compose.setContent {
            VabuTheme {
                HomeFocus(5.1, "1 ч 10 мин", 18.1, listOf(96),
                    Modifier.frameAction(Palette.Geo) { opened = true }) { Text("В движении") }
            }
        }
        compose.onNodeWithText("Цель 100").assertIsDisplayed()
        compose.onNodeWithTag("home-cadence").performClick()
        compose.onNodeWithText("Цель 120").assertIsDisplayed()
        compose.onNodeWithText("96 шаг/мин").assertIsDisplayed()
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithText("ПРОЙДЕНО").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun reflectionFollowsTheLightSwitchAndPassesTapsToTheGlass() {
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        var taps = 0
        var light = false
        compose.setContent {
            VabuTheme {
                val reflection = homeLight(null, motion = true)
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

    @Test fun unsavedPinsStayLocalAndConfirmedOrderSurvivesReopening() {
        val prefs = compose.activity.getSharedPreferences("home-panel", 0)
        val titles = listOf("Высота", "Набор", "Давление", "Влажность", "Шаги", "Скорость")
        var mounted by mutableStateOf(true)
        var editing by mutableStateOf(true)
        compose.setContent {
            VabuTheme {
                if (mounted) {
                    val chosen = homePins(titles, editing) { editing = false }
                    Text(chosen.joinToString(" / "))
                }
            }
        }
        compose.onNodeWithText("Высота").performClick()
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Высота / Набор / Скорость").assertExists()
        compose.runOnIdle {
            assertFalse(prefs.contains("tiles"))
            editing = true
        }
        compose.onNodeWithText("Высота").performClick()
        compose.onNodeWithText("Набор").performClick()
        compose.onNodeWithText("Скорость").performScrollTo().performClick()
        compose.onNodeWithText("Готово").assertIsNotEnabled()
        compose.onNodeWithText("Шаги").performScrollTo().performClick()
        compose.onNodeWithText("Высота").performScrollTo().performClick()
        compose.onNodeWithText("Готово").performClick()
        compose.runOnIdle {
            assertEquals("Шаги|Высота", prefs.getString("tiles", null))
            mounted = false
        }
        compose.onNodeWithText("Шаги / Высота").assertDoesNotExist()
        compose.runOnIdle { mounted = true }
        compose.onNodeWithText("Шаги / Высота").assertIsDisplayed()
    }
}
