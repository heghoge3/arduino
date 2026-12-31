package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class MeasurementSummaryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_798_410_000_000L
    private val glass = hasAnyAncestor(hasTestTag("review-glass"))

    private fun sample(minute: Int, temperature: Double, steps: Int = 0) = TrackPoint(
        tsUtcMs = start + minute * 60_000L, lat = Double.NaN, lon = Double.NaN,
        altGps = null, sats = 0, hdop = 1.0, speedKmh = 0.0, spoof = false,
        spoofMask = 0, spoofLat = null, spoofLon = null, tempRaw = temperature,
        tempCorr = temperature, humidity = 42.0, pressureHpa = 998.8, altBaro = 0.0,
        battV = 4.0, battMa = 0.0, battPercent = 80, steps = steps,
        headingDeg = 0.0, src = PositionSource.NONE, markId = null,
    )

    private fun show(track: List<TrackPoint>, minutes: Int, name: String) {
        val marks = listOf(1, 2).map { Mark(it, start + it * 1000L, MarkType.MARK, "", null, null) }
        val row = HikeSummary("test", start / 1000, null, start, start + minutes * 60_000L,
            0.0, 0.0, 0.0, marks.size, 0, track.size)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HikeDetailsReview(row, track to marks, .75, true, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("hike-measurements").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val folder = File("build/screenshots").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        compose.onNodeWithText("Без замеров", substring = true).assertDoesNotExist()
    }

    @Test fun twoNightsWithoutGpsStillShowAllThreeDatesAndWeather() {
        show((0..2880).map { sample(it, 19.1) }, 2880, "review-days")
        compose.onNodeWithText("По дням").performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("hike-days").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("hike-days").performScrollTo()
        val weather = hasAnyAncestor(hasTestTag("hike-days")) and hasText("+19,1 °C")
        val n = compose.onAllNodes(weather).fetchSemanticsNodes().size
        org.junit.Assert.assertTrue(n in 2..3)
        compose.onAllNodes(hasAnyAncestor(hasTestTag("hike-days")) and hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText("По дням").performScrollTo().performClick()
        compose.onNodeWithTag("hike-days").assertDoesNotExist()
    }

    @Test fun sensorsWithoutPositionOrStepsAreStillMeasurements() {
        show((0..525).map { sample(it, if (it == 0) 23.9 else 19.1) }, 525, "review-sensors")
        compose.onNode(glass and hasText("+19,1…+23,9 °C")).assertIsDisplayed()
        compose.onNode(glass and hasText("Нет данных о движении")).assertIsDisplayed()
        compose.onNode(glass and hasText("100%", substring = true)).assertDoesNotExist()
        compose.onNodeWithText("Маршрут не записан").assertExists()
        compose.onNodeWithText("Метки похода · 3").assertExists()
        compose.onNodeWithTag("hike-measurements").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun singlePressureReadingWithoutTemperatureAtLargeText() {
        RuntimeEnvironment.setFontScale(1.8f)
        show(listOf(sample(1, Double.NaN)), 5, "review-sensors-large")
        compose.onNode(glass and hasText("Давление")).assertIsDisplayed()
        compose.onNode(glass and hasText("998,8 гПа")).assertIsDisplayed()
        compose.onNode(glass and hasText("Нет данных о движении")).assertIsDisplayed()
    }

    @Test fun emptyTrackDoesNotInventTemperatureFromSummaryDefaults() {
        show(emptyList(), 525, "review-empty")
        compose.onNode(glass and hasText("Температура")).assertDoesNotExist()
        compose.onNode(glass and hasText("Нет данных о движении")).assertIsDisplayed()
    }

    @Test fun partialCoverageCannotRoundToAllOrNothing() {
        org.junit.Assert.assertTrue(motionGapLabel(1000L, 0).endsWith("< 1%"))
        org.junit.Assert.assertTrue(motionGapLabel(600000L, 100).endsWith("> 99%"))
    }

    @Test fun partialCoverageOnlyRefersToMovement() {
        show(listOf(sample(0, 21.0), sample(1, 20.0, 75), sample(2, 20.0, 75)), 4, "review-partial")
        compose.onNode(glass and hasText("В движении", substring = true)).assertIsDisplayed()
        compose.onNode(glass and hasText("Стоянки", substring = true)).assertIsDisplayed()
        compose.onNode(glass and hasText("Нет данных о движении", substring = true)
            and hasText("50%", substring = true)).assertIsDisplayed()
    }
}
