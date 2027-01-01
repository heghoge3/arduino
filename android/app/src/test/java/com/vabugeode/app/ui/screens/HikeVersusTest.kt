package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
class HikeVersusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val t = 1_798_000_000L
    private fun sample(start: Long, name: String, km: Double, minutes: Long, min: Double, max: Double) =
        HikeSummary("unit", start, name, start * 1000, start * 1000 + minutes * 60_000,
            km, min, max, 0, 0, 57, phase = HikeStateMsg.ENDED)
    private val now = sample(t, "Дорога по лесу", 14.2, 234, -3.1, 7.8)
    private val last = sample(t - 3 * 86400, "Озеро Лесное", 12.8, 205, -6.2, 9.0)
    private val first = sample(t - 10 * 86400, "Старая тропа у заброшенной водонапорной башни", 16.9, 278, -2.0, 6.7)

    private fun show(font: Float) {
        RuntimeEnvironment.setFontScale(font)
        val restore = StateRestorationTester(compose)
        val history = mutableStateOf(listOf(first, now, last))
        restore.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    HikeVersus(now, history.value, "", null)
                }
            }
        }
        compose.onNodeWithText(last.name!!).assertDoesNotExist()
        compose.onNodeWithText("Тогда и сейчас").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(last.name!!).assertIsDisplayed()
        compose.onNodeWithText("+1,4 км").assertIsDisplayed()
        compose.onNodeWithContentDescription("Выбрать другой поход").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(first.name!!).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("−2,7 км").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(first.name!!).assertIsDisplayed()
        compose.onNodeWithText("−44 мин").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { history.value = listOf(last, now) }
        compose.onNodeWithText(first.name!!).assertDoesNotExist()
        compose.onNodeWithText(last.name!!).assertExists()
        compose.onNodeWithContentDescription("Выбрать другой поход").assertDoesNotExist()
        compose.runOnIdle { history.value = listOf(now) }
        compose.onNodeWithTag("hike-versus").assertDoesNotExist()
    }

    @Test fun previousAndSelectedHikes() = show(1f)
    @Test @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun largeTextAndLongNames() = show(1.4f)

    @Test fun sameNameAndMinuteOnTwoDevicesStayDistinct() {
        val firstDevice = last.copy(number = 2)
        val secondDevice = last.copy(device = "unit-other", number = 3, km = 12.0)
        compose.setContent {
            VabuTheme { HikeVersus(now, listOf(firstDevice, secondDevice, now), "", null) }
        }
        compose.onNodeWithText("Тогда и сейчас").performClick()
        compose.onNodeWithText("№2 · Озеро Лесное").assertIsDisplayed()
        compose.onNodeWithContentDescription("Выбрать другой поход").performClick()
        compose.onNodeWithText("№3 · Озеро Лесное").performClick()
        compose.onNodeWithText("+2,2 км").assertExists()
    }
}
