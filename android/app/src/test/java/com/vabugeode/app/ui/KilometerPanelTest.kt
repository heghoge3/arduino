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

    @Test fun comparesWithPreviousOrMedianAndCanReturnToOriginalIntervals() {
        show()
        compose.onNodeWithText("К прошлому").assertDoesNotExist()
        val toggle = compose.onNodeWithText("Разбор километров")
        toggle.performClick()
        compose.onNodeWithText("К прошлому").assertIsSelected()
        compose.onNodeWithText("Лучший №5").assertIsDisplayed()
        compose.onNodeWithText("12:10").assertIsDisplayed()
        compose.onNodeWithText("−0:40").assertIsDisplayed()
        compose.onNodeWithText("В расчёте · 6 из 7").assertIsDisplayed()
        compose.onNodeWithText("Вне сравнения · 420 м", substring = true).performScrollTo()
        shot("km-review")
        compose.onNodeWithText("К медиане").performClick().assertIsSelected()
        compose.onNodeWithText("−0:20").assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующие километры").performClick()
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("+0:20").assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующие километры").assertIsNotEnabled()
        compose.onNodeWithText("К прошлому").performClick()
        compose.onNodeWithText("—").assertIsDisplayed()
        compose.onNodeWithContentDescription("Предыдущие километры").performClick()
        toggle.performClick()
        compose.onNodeWithText("К прошлому").assertDoesNotExist()
        compose.onNodeWithText("Все интервалы (8)").performClick()
        compose.onNodeWithText("Километр 1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun narrowPanelStillSupportsPaging() {
        show()
        compose.onNodeWithText("Разбор километров").performClick()
        compose.onNodeWithText("К медиане").performClick().assertIsSelected()
        compose.onNodeWithText("Вне сравнения · 420 м", substring = true).performScrollTo()
        shot("km-review-320")
        compose.onNodeWithContentDescription("Следующие километры").performClick()
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        shot("km-review-gap")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun largeFontCanReachAllRowsAndTheLastPage() {
        show(fontScale = 1.8f)
        compose.onNodeWithText("Разбор километров").performScrollTo().performClick()
        shot("km-review-large-glass")
        compose.onNodeWithText("К медиане").performScrollTo().performClick()
        compose.onNodeWithText("Км 5").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующие километры").performScrollTo().performClick()
        compose.onNodeWithText("Км 7").performScrollTo().assertIsDisplayed()
        shot("km-review-large")
    }

    @Test fun interruptedKilometerHasNoBestOrReference() {
        show(interruptedOnly = true)
        compose.onNodeWithText("Разбор километров").performClick()
        compose.onNodeWithText("Разрыв записи").assertIsDisplayed()
        compose.onNodeWithText("К медиане").assertDoesNotExist()
        compose.onNodeWithContentDescription("Лучший темп").assertDoesNotExist()
    }

    @Test fun noNewAnalysisForLiveHikes() {
        show(completed = false)
        compose.onNodeWithText("Разбор километров").assertDoesNotExist()
        compose.onNodeWithText("Все интервалы (8)").assertIsDisplayed()
    }

    @Test fun recordedGpsPointOpensAtSelectedTimeWhileGapRemainsUnavailable() {
        var selected: Long? = null
        show(onMap = { selected = it })
        compose.onNodeWithText("Разбор километров").performClick()
        compose.onNodeWithContentDescription("Открыть на карте · км 2").performScrollTo().performClick()
        assertEquals(1_105_000L, selected)
        compose.onNodeWithContentDescription("Следующие километры").performScrollTo()
        shot("km-review-map")
        compose.onNodeWithContentDescription("Следующие километры").performClick()
        compose.onNodeWithContentDescription("Открыть на карте · км 6").assertDoesNotExist()
        compose.onNodeWithContentDescription("Открыть на карте · км 7").assertIsDisplayed()
    }
}
