package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LabState
import com.vabugeode.app.ui.lab.LocalLab
import com.vabugeode.app.ui.lab.LocalLabRequest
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
class LabTerrainScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun demo() = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false).apply {
        restart(historyMin = 255, day = LocalDate.of(2026, 8, 29), live = false)
    }.recorded().first.map { it.toTrackPoint() }

    private fun node(tag: String) = compose.onNodeWithTag("lab-terrain-$tag")

    private fun show(content: @Composable () -> Unit): LabState {
        val lab = LabState(compose.activity.getSharedPreferences("terrain-test", 0))
        lab.enableOnly(setOf(LabFeature.CHART_RANGE, LabFeature.CHART_PEAKS, LabFeature.CHART_OVERLAY,
            LabFeature.MAP_COLOR, LabFeature.MAP_PROFILE, LabFeature.MAP_TRAIL, LabFeature.MAP_RULER))
        compose.setContent {
            CompositionLocalProvider(LocalLab provides lab, LocalLabRequest provides lab.request) {
                VabuTheme { Surface(Modifier.fillMaxSize(), color = Palette.Bg) { content() } }
            }
        }
        compose.waitForIdle()
        return lab
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "lab-terrain-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun chartChannelsPeaksAndWindows() {
        val track = demo()
        var metric by mutableStateOf(Metric.TEMP)
        val lab = show {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChartsBody(track, track.first().tsUtcMs, null, "Сводка похода", metric) { metric = it }
            }
        }
        node("dual").assertIsDisplayed()
        node("max").performClick()
        node("period-0").assertIsSelected()
        capture("charts")
        node("swap").performClick()
        compose.runOnIdle { assertEquals(Metric.ALTITUDE, metric) }
        compose.runOnIdle { lab.tryIt(LabFeature.CHART_RANGE) }
        node("period-1").assertIsSelected()
        node("prev-window").assertIsEnabled().performClick()
        node("next-window").assertIsEnabled()
        node("dual").performTouchInput { click(center) }
        node("min").performClick()
        capture("interval")
        compose.runOnIdle { lab.enableOnly(emptySet()) }
        node("dual").assertDoesNotExist()
        node("max").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun narrowOfflineTraceAndRuler() {
        val track = demo()
        val start = track.first().tsUtcMs
        val route = terrainRoute(track, start)
        val section = route.fixes.groupBy { it.section }.values.maxBy { it.size }
        assertTrue(section.size > 2)
        val lab = show {
            TerrainMapPane(PaddingValues(0.dp), start, { Text("Подложка") }) { route }
        }
        node("mode-0").assertIsSelected()
        node("tint-2").performClick()
        node("profile").performSemanticsAction(SemanticsActions.SetProgress) { it(.48f) }
        node("trace").assertIsDisplayed()
        capture("trail")
        node("zoom").performClick()
        capture("zoom")
        node("ruler").performClick()
        node("pin-0").performClick()
        node("profile").performSemanticsAction(SemanticsActions.SetProgress) { it(route.fraction(section.first().time)) }
        node("pin-1").performClick()
        node("profile").performSemanticsAction(SemanticsActions.SetProgress) { it(route.fraction(section.last().time)) }
        compose.onNodeWithText("По линии трека").assertIsDisplayed()
        compose.onNodeWithText("Разрыв").assertDoesNotExist()
        compose.onNodeWithText("Заряд", substring = true).assertDoesNotExist()
        capture("ruler")
        node("mode-1").performClick()
        compose.onNodeWithText("Подложка").assertIsDisplayed()
        compose.runOnIdle { lab.tryIt(LabFeature.MAP_PROFILE) }
        node("profile").assertExists()
        node("pin-0").assertDoesNotExist()
        compose.runOnIdle { lab.enableOnly(emptySet()) }
        compose.onNodeWithText("Подложка").assertIsDisplayed()
        node("trace").assertDoesNotExist()
    }
}
