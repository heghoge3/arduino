package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.ui.screens.PaceHistory
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp-xxhdpi")
class WalkingStagesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(scale: Float = 1f, enabled: Boolean = true, many: Boolean = false, onMap: ((Long) -> Unit)? = null) {
        var time = java.time.Instant.parse("2026-07-12T06:30:00Z").toEpochMilli()
        val start = time
        val samples = buildList {
            fun leg(minutes: Int, metres: Double = 0.0) {
                add(ActivitySample(time, time + minutes * 60000L, metres))
                time += minutes * 60000L
            }
            leg(42, 2800.0)
            leg(7)
            leg(31, 2100.0)
            leg(24)
            leg(53, 3500.0)
            if (many) repeat(4) { leg(17); leg(22, 1400.0) }
            time += 20 * 60000L
            leg(12, 900.0)
        }
        val review = HikeReview(start, time, samples, emptyList(),
            AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = true)
        val route = HikeReplay(listOf(ReplayLine(listOf(
            ReplayPoint(start, 55.0, 37.0), ReplayPoint(start + 80 * 60_000L, 55.01, 37.01),
        ), PositionSource.GPS)), emptyList())
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                VabuTheme {
                    Column(Modifier.fillMaxSize().background(Palette.Bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        PaceHistory(review, kilometers = review.kilometerReview(), showStages = enabled, stageRoute = route, onMap = onMap)
                    }
                }
            }
        }
    }

    private fun shot(name: String) {
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun thresholdsSplitMeasuredWalksButNotHoles() {
        show()
        compose.onNodeWithText("Между привалами").performScrollTo().performClick()
        awaitText("№1 · 4,90 км")
        compose.onNodeWithText("Остановки · 7 мин").assertIsDisplayed()
        compose.onNodeWithText("Разрывы записи · 1").assertIsDisplayed()
        shot("stages-15")
        compose.onNodeWithText("5 мин").performScrollTo().performClick()
        awaitText("№1 · 2,80 км")
        compose.onNodeWithText("Привал · 7 мин").assertIsDisplayed()
        shot("stages-5")
        compose.onNodeWithText("30 мин").performScrollTo().performClick()
        awaitText("№1 · 8,40 км")
        compose.onNodeWithText("Дальше разрыв записи").assertIsDisplayed()
        shot("stages-30")
        compose.onNodeWithContentDescription("Закрыть переходы").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Разбор километров").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun manyStagesAndLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.8f)
        show(1.8f, many = true)
        compose.onNodeWithText("Между привалами").performScrollTo().performClick()
        awaitText("№1 · 4,90 км")
        shot("stages-large")
        compose.onNodeWithContentDescription("Следующие переходы").performScrollTo().performClick()
        compose.onNodeWithText("№5 · 1,40 км").performScrollTo().assertIsDisplayed()
        shot("stages-page")
        compose.onNodeWithText("30 мин").performScrollTo().performClick()
        awaitText("№1 · 14,00 км")
        compose.onNodeWithContentDescription("Следующие переходы").assertDoesNotExist()
    }

    @Test fun openOnlyTheRecordedStopTime() {
        var selected: Long? = null
        show(onMap = { selected = it })
        compose.onNodeWithText("Между привалами").performScrollTo().performClick()
        awaitText("№1 · 4,90 км")
        compose.onNodeWithContentDescription("Привал на карте").assertIsDisplayed()
        shot("stages-map")
        compose.onNodeWithText("Привал · 24 мин").performClick()
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-07-12T07:50:00Z").toEpochMilli(), selected)
        compose.onNodeWithText("Минимальный привал").assertDoesNotExist()
    }

    @Test fun noReviewButtonWhenNotCompleted() {
        show(enabled = false)
        compose.onNodeWithText("Между привалами").assertDoesNotExist()
    }
}
