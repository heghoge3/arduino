package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ChartExplorerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun demo() = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false).apply {
        restart(historyMin = 255, day = LocalDate.of(2026, 8, 29), live = false)
    }.recorded().first.map { it.toTrackPoint() }

    private fun node(tag: String) = compose.onNodeWithTag("chart-$tag")

    private val metric = mutableStateOf(Metric.TEMP)

    private fun show(track: State<List<TrackPoint>>) {
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val points = track.value
                        ChartsBody(points, points.first().tsUtcMs, null, "Сводка похода", metric.value) { metric.value = it }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "charts-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun paceCanBeOverlayOrPrimaryWithClockFormatting() {
        show(mutableStateOf(demo()))
        node("primary").performClick()
        compose.onNodeWithText("Высота от старта").performClick()
        node("secondary").performClick()
        compose.onNodeWithText("Темп").performClick()
        node("cursor").assertIsDisplayed()
        compose.onAllNodesWithText("мин/км").assertCountEquals(2)
        node("swap").performClick()
        compose.runOnIdle { assertEquals(Metric.PACE, metric.value) }
        node("period-1").performClick()
        // The last quarter hour is a stop. Inspect a moving section of this hike.
        node("prev-window").assertIsEnabled().performClick()
        node("cursor").performTouchInput { click(center) }
        capture("pace-comparison")
        node("period-0").performClick().assertIsSelected()
        node("secondary").performClick()
        compose.onNodeWithText("Без сравнения").performClick()
        compose.onNodeWithContentDescription("Приблизить график").assertExists()
    }

    @Test fun compareSensorsAndInspectInterval() {
        val track = demo()
        show(mutableStateOf(track))
        compose.onNodeWithContentDescription("Приблизить график").assertIsEnabled()
        node("secondary").performClick()
        compose.onNodeWithText("Высота от старта").performClick()
        node("cursor").assertIsDisplayed()
        node("period-0").assertIsSelected()
        node("swap").performClick()
        compose.runOnIdle { assertEquals(Metric.ALTITUDE, metric.value) }
        node("period-1").performClick().assertIsSelected()
        node("prev-window").assertIsEnabled().performClick()
        node("next-window").assertIsEnabled()
        node("cursor").performTouchInput { click(center) }
        compose.onNodeWithText("К последнему").assertExists()
        capture("interval")
        node("secondary").performClick()
        compose.onNodeWithText("Без сравнения").performClick()
        node("cursor").assertDoesNotExist()
        compose.onNodeWithContentDescription("Приблизить график").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun narrowRouteSharesTheCursorAndNeverSnapsAcrossAMissingFix() {
        val base = demo().first { it.src == com.vabugeode.app.model.PositionSource.GPS }
        fun point(i: Int) = base.copy(tsUtcMs = base.tsUtcMs + i * 60_000L, lat = 60.0,
            lon = 30.0 + i * .0001, steps = 30 * i, uncertain = i == 30, spoof = false, breakBefore = false,
            measurementGap = false, tempRaw = 18.0 + kotlin.math.sin(i * .15), relativeAltitudeM = i.toDouble())
        val track = mutableStateOf((0..60).map(::point))
        show(track)
        compose.onNodeWithText("Где это было").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("chart-trace").fetchSemanticsNodes().isNotEmpty() }
        node("cursor").performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.onNodeWithText("Без позиции").assertExists()
        compose.onNodeWithText(Fmt.timeSec(point(30).tsUtcMs)).assertExists()
        node("trace-zoom").assertDoesNotExist()
        node("cursor").performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
        node("trace-zoom").assertExists()
        compose.onNodeWithText(Fmt.timeSec(point(15).tsUtcMs)).assertExists()
        node("trace").performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(30.dp.toPx(), center.y)) }
        compose.onNodeWithText(Fmt.timeSec(point(0).tsUtcMs)).assertExists()
        node("period-1").performScrollTo().performClick()
        node("prev-window").assertIsNotEnabled()
        compose.runOnIdle { track.value = track.value + point(61) }
        node("prev-window").assertIsNotEnabled()
        compose.onNodeWithText(Fmt.timeSec(point(0).tsUtcMs)).assertExists()
        compose.onNodeWithText("К последнему").performClick()
        compose.onNodeWithText(Fmt.timeSec(point(61).tsUtcMs)).assertExists()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("chart-trace").fetchSemanticsNodes().isNotEmpty() }
        capture("location")
    }
}
