package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.HikePace
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h720dp-xhdpi")
class DaylightUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }


    private val now = Instant.parse("2026-07-12T11:00:00Z").toEpochMilli()
    private val sun = SunSchedule(listOf(
        SunSchedule.Event(now - 6 * 3_600_000, SunSchedule.Kind.SUNRISE),
        SunSchedule.Event(now + 4 * 3_600_000, SunSchedule.Kind.SUNSET),
        SunSchedule.Event(now + 16 * 3_600_000, SunSchedule.Kind.SUNRISE),
    ))

    private fun show(at: Long = now, trust: Boolean = true, fix: () -> GoalFix? = { null }) {
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    DaylightSheet(at, sun, HikePace(1000.0, 900), trust, fix()) {}
                }
            }
        }
        compose.mainClock.advanceTimeBy(600)
    }

    private val position = GoalFix(now, 59.9, 37.6)

    @Test fun shadowRequiresLivePositionAndReturnsToSamePlan() {
        val live = androidx.compose.runtime.mutableStateOf<GoalFix?>(position)
        show { live.value }
        compose.onNodeWithTag("daylight-pause-30").performScrollTo().performClick()
        compose.onNodeWithText("Световой день").performScrollTo()
        capture("daylight-shadow-entry")
        compose.onNodeWithText("Север по тени").performScrollTo().performClick()
        compose.onNodeWithText("Азимут тени", ignoreCase = true).assertIsDisplayed()
        capture("daylight-shadow")
        compose.runOnIdle { live.value = null }
        compose.onNodeWithText("Азимут тени", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Направление недоступно", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("К световому дню").performClick()
        compose.onNodeWithText("На ходьбу · 2 ч 30 мин").assertIsDisplayed()
        compose.onNodeWithText("Север по тени").assertDoesNotExist()
    }

    @Test fun mismatchedFixOrMissingCoordinatesNeverShowArrow() {
        assertEquals(null, shadowAt(now, position.copy(timeMs = now - 1)))
        assertEquals(null, shadowAt(now, position.copy(lat = 0.0, lon = 0.0)))
        show(trust = false) { position }
        compose.onNodeWithText("Север по тени").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun shadowNarrowAndLarge() {
        RuntimeEnvironment.setFontScale(1.8f)
        show { position }
        compose.onNodeWithText("Север по тени").performScrollTo().performClick()
        compose.onNodeWithContentDescription("К световому дню").assertIsDisplayed()
        capture("daylight-shadow-large")
        compose.onNodeWithText("Приблизительный", substring = true).performScrollTo().assertIsDisplayed()
        capture("daylight-shadow-instructions")
    }

    @Test fun reserveAndRestChangeTheAvailableTime() {
        show()
        compose.onNodeWithText("На ходьбу · 2 ч 45 мин").assertIsDisplayed()
        compose.onNodeWithTag("daylight-pause-30").performScrollTo().performClick()
        compose.onNodeWithText("На ходьбу · 2 ч 30 мин").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("daylight-reserve-30").performScrollTo().performClick()
        compose.onNodeWithTag("daylight-speed-5").performScrollTo().performClick()
        compose.onNodeWithText("Световой день").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("На ходьбу · 3 ч 00 мин").assertIsDisplayed()
        compose.onNodeWithText("15,0").assertExists()
        compose.onNodeWithText("7,5").assertExists()
        capture("daylight")
    }

    @Test fun noNavigationEstimatesForStaleSignals() {
        show(trust = false)
        compose.onNodeWithText("Нужны свежая позиция", substring = true).assertIsDisplayed()
        compose.onNodeWithText("На ходьбу", substring = true).assertDoesNotExist()
    }

    @Test fun noDistanceAtNight() {
        show(at = now + 5 * 3_600_000)
        compose.onNodeWithText("Ближайший восход", substring = true).assertIsDisplayed()
        compose.onNodeWithText("На ходьбу", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowAndLarge() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.8f)
        show()
        compose.onNodeWithText("Световой день").assertIsDisplayed()
        capture("daylight-large")
        compose.onNodeWithTag("daylight-reserve-90").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("daylight-speed-3").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("На ходьбу · 2 ч 15 мин").performScrollTo().assertIsDisplayed()
    }
}
