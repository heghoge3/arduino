package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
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
class LabHomeUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun daylightCalculatorAndArcHaveSeparateActions() {
        var opened = false
        compose.setContent {
            VabuTheme {
                LabHomeSolarArc(HomeSkyInterval(3_600_000L, 28_800_000L, 12_600_000L, true)) { opened = true }
            }
        }
        compose.onNodeWithText("До заката").assertIsDisplayed()
        compose.onNodeWithTag("lab-home-sun").performClick()
        compose.onNodeWithText("Световой день").assertIsDisplayed()
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithTag("daylight-open").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun cadenceGoalDoesNotReplaceTheMeasurement() {
        var opened = false
        compose.setContent {
            VabuTheme {
                LabHomeFocus(5.1, "1 ч 10 мин", 18.1, listOf(96),
                    Modifier.frameAction(Palette.Geo) { opened = true }) { Text("В движении") }
            }
        }
        compose.onNodeWithText("Цель 100").assertIsDisplayed()
        compose.onNodeWithTag("lab-home-cadence").performClick()
        compose.onNodeWithText("Цель 120").assertIsDisplayed()
        compose.onNodeWithText("96 шаг/мин").assertIsDisplayed()
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithText("ПРОЙДЕНО").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun horizontalScrubReleasesWithoutOpeningChartAndTapStillWorks() {
        var clicks = 0
        val lens = HomeLens()
        compose.setContent {
            VabuTheme {
                Box(Modifier.size(220.dp, 80.dp).frameAction(Palette.Geo) { clicks++ }
                    .then(lens.input()).homeChartDescription(Metric.ALTITUDE, true))
            }
        }
        val touch = compose.onNodeWithTag("lab-home-lens")
        touch.performTouchInput {
            down(centerLeft)
            moveTo(center)
            moveTo(percentOffset(.75f, .5f))
        }
        compose.runOnIdle { assertTrue(requireNotNull(lens.time(0L, 100L)) in 73L..77L) }
        touch.performTouchInput { up() }
        compose.runOnIdle {
            assertNull(lens.time(0L, 100L))
            assertEquals(0, clicks)
        }
        touch.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
