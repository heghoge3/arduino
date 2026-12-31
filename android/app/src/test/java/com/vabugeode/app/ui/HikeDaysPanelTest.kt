package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.ui.screens.*
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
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
@Config(sdk = [34])
class HikeDaysPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val zone = ZoneId.systemDefault()
    private val hour = 3600000L
    private val t = LocalDate.of(2026, 12, 28).atStartOfDay(zone).toInstant().toEpochMilli()
    private var selected = -1L
    private fun show(scale: Float, single: Boolean = false) {
        RuntimeEnvironment.setFontScale(scale)
        val samples = listOf(
            ActivitySample(t + 17 * hour, t + 20 * hour, 9240.0),
            ActivitySample(t + 20 * hour, t + 32 * hour, 0.0),
            ActivitySample(t + 32 * hour, t + 37 * hour + 600000, 15300.0),
            ActivitySample(t + 37 * hour + 600000, t + 48 * hour, 0.0),
        )
        val review = HikeReview(t + 17 * hour, t + (if (single) 24 else 52) * hour, samples, emptyList(),
            AltitudeReview(emptyList(),null,null),zone,fromTrack = true)
        val route = HikeReplay(listOf(ReplayLine(listOf(17L,18L,32L).map {
            ReplayPoint(t + it * hour, 50.0 + it / 200, 21.0)
        },PositionSource.GPS)), emptyList())
        val moments = hikeMoments(review,hikeMeasurementData(emptyList(),review),null,route = route)
        val temps = listOf(t+17*hour to 8.5, t+20*hour to 2.0, t+24*hour to -1.5,
            t+32*hour to 11.6, t+49*hour to 1.8)
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg)
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HikeDaysPanel(review,route,temps) { selected = it }
                    MomentsPanel(moments,true) { selected = it }
                }
            }
        }
    }

    private fun open() {
        compose.onNodeWithTag("hike-days").assertDoesNotExist()
        compose.onNodeWithText("По дням").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("hike-days").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test @Config(qualifiers="w393dp-h850dp-xhdpi")
    fun chooseSecondDayAndCollapse() {
        show(1f)
        shot("days-closed")
        open()
        compose.onNodeWithText("15,3 км").assertIsDisplayed()
        compose.onNodeWithText("−1,5…+11,6 °C").assertIsDisplayed()
        compose.onNodeWithTag("day-2026-12-30").assertHasNoClickAction()
        shot("days-open")
        compose.onNodeWithText("29 декабря").performClick()
        assertEquals(t + 32 * hour, selected)
        compose.onNodeWithText("По дням").performClick()
        compose.onNodeWithTag("hike-days").assertDoesNotExist()
    }

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun doubleTextAndWeatherOnlyDay() {
        show(2f)
        open()
        compose.onNodeWithText("28 декабря").assertIsDisplayed()
        shot("days-large")
        compose.onNodeWithTag("day-2026-12-30").performScrollTo()
        compose.onNodeWithTag("day-2026-12-30").assertHasNoClickAction()
        compose.onNodeWithText("+1,8 °C").assertIsDisplayed()
        compose.onNodeWithText("Нет данных о движении").assertIsDisplayed()
        shot("days-weather")
    }

    @Test fun noNewPanelOnAOneDayWalk() {
        show(1f, single = true)
        compose.onNodeWithText("По дням").assertDoesNotExist()
    }
    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun yearBoundaryAndLongTripAllowReachingTheLastDay() {
        RuntimeEnvironment.setFontScale(2f)
        val begin = t + 3 * 24 * hour
        val end = begin + 12 * 24 * hour
        val review = HikeReview(begin,end,listOf(ActivitySample(begin,begin + 2 * hour, 11832.0)),emptyList(),
            AltitudeReview(emptyList(),null,null),zone,fromTrack = true)
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg)
                    .verticalScroll(rememberScrollState()).padding(16.dp)) {
                    HikeDaysPanel(review,HikeReplay(emptyList(),emptyList()),emptyList()) { error("no GPS") }
                }
            }
        }
        open()
        compose.onNodeWithText("2026", substring = true).assertIsDisplayed()
        shot("days-year")
        compose.onNodeWithText("1–7 из 12").assertIsDisplayed()
        compose.onNodeWithContentDescription("Предыдущие дни").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Следующие дни").performClick()
        compose.onNodeWithText("8–12 из 12").assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующие дни").assertIsNotEnabled()
        compose.onNodeWithTag("day-2027-01-11").performScrollTo().assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithContentDescription("Предыдущие дни").performScrollTo().performClick()
        compose.onNodeWithTag("day-2026-12-31").assertExists()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
