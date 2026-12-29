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
import org.junit.Assert.assertEquals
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
class KilometerPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(
        fontScale: Float = 1f, completed: Boolean = true, interruptedOnly: Boolean = false,
        onMap: ((Long) -> Unit)? = null,
    ) {
        var time = 0L
        val samples = buildList {
            fun leg(seconds: Int, meters: Int = 1000) {
                val end = time + seconds * 1000L
                add(ActivitySample(time, end, meters.toDouble()))
                time = end
            }
            if (!interruptedOnly) {
                leg(750)
                leg(355, 500)
                leg(150, 0)
                leg(355, 500)
                leg(645)
                leg(755)
                leg(635)
            }
            leg(350, 500)
            time += 400_000
            leg(350, 500)
            if (!interruptedOnly) {
                leg(750)
                leg(280, 420)
            }
        }
        val review = HikeReview(0L, time, samples, emptyList(), AltitudeReview(emptyList(), null, null),
            ZoneOffset.UTC, fromTrack = true)
        val route = if (onMap == null) null else HikeReplay(listOf(ReplayLine(
            (listOf(0L) + samples.map { it.endMs }).mapIndexed { i, t -> ReplayPoint(t, 48.0 + i * .005, 56.0) },
            PositionSource.GPS,
        )), emptyList())
        val report = if (completed) review.kilometerReview(route) else null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                VabuTheme {
                    Column(Modifier.fillMaxSize().background(Palette.Bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        PaceHistory(review, kilometers = report, onMap = onMap)
                    }
                }
            }
        }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun demoWalk() {
        var time = 0L
        val samples = buildList {
            for ((i, pace) in listOf(665, 513, 520, 525, 542, 517, 512, 523, 521, 525, 565, 520, 518, 515, 540).withIndex()) {
                val end = time + pace * (if (i == 14) 200L else 1000L)
                add(ActivitySample(time, end, if (i == 14) 200.0 else 1000.0))
                time = end
                if (i == 4 || i == 10) {
                    add(ActivitySample(time, time + 120_000L, 0.0))
                    time += 120_000L
                }
            }
        }
        val review = HikeReview(0L, time, samples, emptyList(), AltitudeReview(emptyList(), null, null),
            ZoneOffset.UTC, fromTrack = true)
        val route = HikeReplay(listOf(ReplayLine(
            (listOf(0L) + samples.map { it.endMs }).mapIndexed { i, t -> ReplayPoint(t, 48.0 + i * .005, 56.0) },
            PositionSource.GPS,
        )), emptyList())
        val report = review.kilometerReview(route)
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    PaceHistory(review, kilometers = report, onMap = {})
                }
            }
        }
    }

    @Test fun oneListKeepsBothComparisonsAndHighlightsTheSameBestAsTheChart() {
        show()
        compose.onNodeWithText("Разбор километров").assertDoesNotExist()
        compose.onNodeWithText("К прошлому").assertIsSelected()
        compose.onNodeWithText("Лучший №5").assertIsDisplayed()
        compose.onNodeWithText("12:10").assertIsDisplayed()
        compose.onNodeWithText("−0:40").assertIsDisplayed()
        compose.onNodeWithText("В расчёте · 6 из 7").assertIsDisplayed()
        compose.onNodeWithText("Км 1").assertIsDisplayed()
        compose.onNodeWithText("Километр 1").assertDoesNotExist()
        compose.onNodeWithText("12:30 мин/км").assertIsDisplayed()
        compose.onNodeWithContentDescription("Лучший темп").assertIsDisplayed()
        shot("km-review")
        compose.onNodeWithText("К медиане").performClick().assertIsSelected()
        compose.onNodeWithText("−0:20").assertIsDisplayed()
        val list = compose.onNodeWithTag("pace-intervals")
        list.performScrollToIndex(7)
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("+0:20").assertIsDisplayed()
        compose.onNodeWithText("7–7,42 км").assertIsDisplayed()
        compose.onNodeWithText("К прошлому").performClick()
        compose.onNodeWithText("—").assertIsDisplayed()
        val toggle = compose.onNodeWithText("Все интервалы (8)")
        toggle.performClick()
        list.assertDoesNotExist()
        compose.onNodeWithText("Лучший №5").assertIsDisplayed()
        toggle.performClick()
        list.assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun glassThenChartThenOneListIncludingTheLastTwoHundredMetres() {
        demoWalk()
        val best = compose.onNodeWithText("Лучший №7").assertIsDisplayed().getUnclippedBoundsInRoot()
        val chart = compose.onNodeWithContentDescription("График темпа по километрам")
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val list = compose.onNodeWithTag("pace-intervals")
        org.junit.Assert.assertTrue(best.bottom <= chart.top && chart.bottom <= list.getUnclippedBoundsInRoot().top)
        compose.onAllNodesWithTag("pace-intervals").assertCountEquals(1)
        compose.onNodeWithText("Все интервалы (15)").assertIsDisplayed()
        shot("km-merged")
        compose.onNodeWithText("К медиане").performClick()
        list.performScrollToIndex(5)
        compose.onNodeWithContentDescription("Открыть на карте · км 7").assertIsDisplayed()
        compose.onNodeWithText("8:32 мин/км").assertIsDisplayed()
        shot("km-merged-best")
        list.performScrollToIndex(14)
        compose.onNodeWithText("14–14,2 км").assertIsDisplayed()
        compose.onNodeWithText("9:00 мин/км").assertIsDisplayed()
        shot("km-merged-end")
    }

    @Test @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun narrowPanelStillSupportsScrolling() {
        show(onMap = {})
        compose.onNodeWithText("К медиане").performClick().assertIsSelected()
        val list = compose.onNodeWithTag("pace-intervals").performScrollTo()
        shot("km-review-320")
        list.performTouchInput { swipeUp() }
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        shot("km-review-gap")
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun largeFontCanReachAllRowsAndTheLastSegment() {
        show(fontScale = 1.8f, onMap = {})
        shot("km-review-large-glass")
        compose.onNodeWithText("К медиане").performScrollTo().performClick()
        val list = compose.onNodeWithTag("pace-intervals").performScrollTo()
        list.performScrollToIndex(4)
        compose.onNodeWithText("Км 5").assertIsDisplayed()
        shot("km-review-large")
        list.performScrollToIndex(7)
        compose.onNodeWithText("7–7,42 км").assertIsDisplayed()
        shot("km-review-large-end")
    }

    @Test fun interruptedKilometerHasNoBestOrReference() {
        show(interruptedOnly = true)
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("К медиане").assertDoesNotExist()
        compose.onNodeWithContentDescription("Лучший темп").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aMissingSectionDoesNotBecomeAValidKilometreWhileTheHikeIsLive() {
        show(fontScale = 1.6f, completed = false)
        val chart = compose.onNodeWithContentDescription("График темпа по километрам")
        chart.performScrollTo()
        shot("live-pace-graph")
        compose.onNodeWithText("Все интервалы (8)").performScrollTo().performClick()
        compose.onNodeWithTag("pace-intervals").performScrollTo().performScrollToIndex(5)
        compose.onNodeWithText("Км 6").assertIsDisplayed()
        shot("live-pace-interval")
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("К медиане").assertDoesNotExist()
    }

    @Test fun noNewAnalysisForLiveHikes() {
        show(completed = false)
        compose.onNodeWithText("Разбор километров").assertDoesNotExist()
        compose.onNodeWithText("Все интервалы (8)").assertIsDisplayed().performClick()
        compose.onNodeWithText("Км 1").assertIsDisplayed()
        compose.onNodeWithText("К медиане").assertDoesNotExist()
    }

    @Test fun recordedGpsPointOpensAtSelectedTimeWhileGapRemainsUnavailable() {
        var selected: Long? = null
        show(onMap = { selected = it })
        compose.onNodeWithContentDescription("Открыть на карте · км 2").performClick()
        assertEquals(1_105_000L, selected)
        shot("km-review-map")
        compose.onNodeWithTag("pace-intervals").performScrollToIndex(7)
        compose.onNodeWithContentDescription("Открыть на карте · км 6").assertDoesNotExist()
        compose.onNodeWithContentDescription("Открыть на карте · км 7").assertIsDisplayed()
        compose.onNodeWithContentDescription("Открыть на карте · 7–7,42 км").assertIsDisplayed().performClick()
        assertEquals(5_775_000L, selected)
    }
}
