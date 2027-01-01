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
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun inlineRowsFollowTheWalkAndCollapseInPlace() {
        show()
        awaitText("Между привалами")
        val toggle = compose.onNodeWithText("Между привалами")
        toggle.performScrollTo().performClick()
        awaitText("2,8 км")
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText("Минимальный привал").assertDoesNotExist()
        compose.onNodeWithText("Самый длинный переход").assertDoesNotExist()
        val rows = compose.onNodeWithTag("walking-stages").performScrollTo()
        val values = listOf("2,8 км", "Привал · 7 мин", "2,1 км", "Привал · 24 мин", "3,5 км")
            .map { compose.onNodeWithText(it).assertIsDisplayed().getUnclippedBoundsInRoot() }
        values.zipWithNext().forEach { (a, b) -> org.junit.Assert.assertTrue(a.bottom <= b.top) }
        shot("stages-inline")
        rows.performScrollToIndex(3)
        compose.onNodeWithText("900 м").assertIsDisplayed()
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("Привал · 20 мин").assertDoesNotExist()
        shot("stages-inline-end")
        toggle.performScrollTo().performClick()
        rows.assertDoesNotExist()
        compose.onNodeWithTag("pace-intervals").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun manyStagesAndLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.8f)
        show(1.8f, many = true)
        awaitText("Между привалами")
        compose.onNodeWithText("Между привалами").performScrollTo().performClick()
        awaitText("2,8 км")
        val list = compose.onNodeWithTag("walking-stages").performScrollTo()
        shot("stages-inline-large")
        list.performScrollToIndex(7)
        compose.onNodeWithText("900 м").assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующие переходы").assertDoesNotExist()
        shot("stages-inline-last")
    }

    @Test fun openOnlyTheRecordedStopTime() {
        var selected: Long? = null
        show(onMap = { selected = it })
        awaitText("Между привалами")
        compose.onNodeWithText("Между привалами").performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("Привал на карте").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("walking-stages").performScrollTo()
        compose.onNodeWithText("Привал · 7 мин").assertHasNoClickAction()
        compose.onNodeWithContentDescription("Привал на карте").assertIsDisplayed()
        shot("stages-inline-map")
        compose.onNodeWithText("Привал · 24 мин").performClick()
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-07-12T07:50:00Z").toEpochMilli(), selected)
        compose.onNodeWithTag("walking-stages").assertExists()
    }

    @Test fun noReviewButtonWhenNotCompleted() {
        show(enabled = false)
        compose.onNodeWithText("Между привалами").assertDoesNotExist()
    }
}
