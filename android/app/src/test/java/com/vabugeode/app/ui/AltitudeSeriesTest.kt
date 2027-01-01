package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.reviewHike
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.ui.screens.HikeMeasurementKind
import com.vabugeode.app.ui.screens.HikeMeasurements
import com.vabugeode.app.ui.screens.hikeMeasurementData
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AltitudeSeriesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "altitude-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun show(label: String, scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val track = (0..24).map { minute ->
            val raw = minute in 9..16
            TrackPoint(
                minute * 60_000L, Double.NaN, Double.NaN, null, 0, 1.0, 0.0, false, 0, null, null,
                20.0, 20.0, 50.0, (if (raw) 996.0 else 1000.0) - minute * .02, 0.0, 4.0,
                0.0, 80, 100 + minute * 60, 0.0, PositionSource.NONE, null,
                relativeAltitudeM = if (raw) null else minute * .2,
            )
        }
        val review = reviewHike(track, 0, 24 * 60_000L, .8)
        val data = hikeMeasurementData(track, review)
        val row = data.measurements.single { it.kind == HikeMeasurementKind.ALTITUDE }
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        HikeMeasurements(data, review, null)
                    }
                }
            }
        }
        val height = compose.onNodeWithText("Высота")
        height.performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        capture("rows-$label")
        height.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Высота от старта", substring = true).assertIsDisplayed()
        capture("detail-$label")
        for (sensor in data.measurements) {
            val result = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(sensor.kind.title, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            assertEquals(sensor.kind.title, 1, result.single().lineCount)
        }
        val expected = listOf(9 * 60_000L, 17 * 60_000L)
        assertEquals(expected, review.altitude.breaks.sorted())
        assertEquals(expected, row.breaks)
        assertEquals(25, row.points.size)
        for (start in expected) {
            assertNull(chartPointAt(row.points, start - 30_000, row.breaks))
            assertNotNull(chartPointAt(row.points, start, row.breaks))
            assertNotNull(chartPointAt(row.points, start + 30_000, row.breaks))
        }
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun mixedSources() = show("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun mixedSourcesLarge() = show("large", 2f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun mixedSourcesSmall() = show("small", 1f)

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun mixedSourcesMedium() = show("medium", 1.3f)
}
