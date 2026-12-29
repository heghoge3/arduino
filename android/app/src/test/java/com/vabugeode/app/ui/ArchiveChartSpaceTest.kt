package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.reviewHike
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.screens.HikeMeasurements
import com.vabugeode.app.ui.screens.Playback
import com.vabugeode.app.ui.screens.hikeMeasurementData
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveChartSpaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
    fun largeFontDoesNotCollapseThePlot() = exercise()

    @Test @Config(sdk = [34], qualifiers = "w640dp-h320dp-land-xhdpi")
    fun shortLandscapePageStillScrollsAndSelectsReadings() = exercise()

    private fun exercise() {
        val points = List(145) { i ->
            val t = 14.0 + 5.0 * kotlin.math.cos(i * .15)
            TrackPoint(
                1_798_783_200_000L + i * 300_000L, 59.94, 30.31, null, 10, 1.0, 0.0, false, 0, null, null,
                t, t, 45.0, 1000.0, 30.0, 3.9, 15.0, 78, i * 22, 0.0, PositionSource.GPS, null,
            )
        }
        val start = points.first().tsUtcMs
        val end = points.last().tsUtcMs
        val data = reviewHike(points, start, end, .75)
        val readings = hikeMeasurementData(points, data)
        val sun = SunSchedule.compute(start, end, 59.94, 30.31)
        val player = Playback(mutableStateOf(null), mutableStateOf(false))
        val scroll = ScrollState(0)
        compose.setContent {
            VabuTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp)) {
                            HikeMeasurements(readings, data, sun, player)
                        }
                    }
                }
            }
        }
        val plot = compose.onAllNodesWithContentDescription("График", useUnmergedTree = true).onFirst()
        plot.performScrollTo().assertHeightIsAtLeast(160.dp)
        compose.onNodeWithContentDescription("Приблизить график").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Показать весь период").assertIsEnabled()
        plot.performScrollTo().performTouchInput { click(center) }
        val picked = compose.runOnIdle { player.time }
        assertTrue(player.expanded && points.any { it.tsUtcMs == picked })
        val before = compose.runOnIdle { scroll.value }
        plot.performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue(scroll.value > before)
            assertEquals(picked, player.time)
        }
    }
}
