package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class ChartSamplingCostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val base = 1_750_075_200_000L
    private val cursor = mutableLongStateOf(base + 512_000L)
    private val width = mutableStateOf(288)
    private val stepped = mutableStateOf(false)
    private val breaks = mutableStateOf(emptyList<Long>())
    private val series = mutableStateOf(samples(0))

    private class Counted(private val values: List<Pair<Long, Double>>) :
        AbstractList<Pair<Long, Double>>(), RandomAccess {
        var reads = 0L
        override val size get() = values.size
        override fun get(index: Int) = values[index].also { reads++ }
    }

    private fun samples(offset: Int) = Counted(List(4096) { i ->
        base + i * 1000L to 3.0 + ((i + offset) % 400) / 30.0
    })

    private fun open() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                LineChart(
                    listOf(ChartSeries(series.value, Palette.Temp, "Температура")),
                    Modifier.width(width.value.dp).height(190.dp), unit = "°C",
                    readingTimeMs = cursor.longValue, cursorTime = { cursor.longValue },
                    sampleBreaks = breaks.value, holdLevel = stepped.value,
                )
            }
        }
        compose.mainClock.advanceTimeBy(960)
        pixels()
    }

    private fun pixels(): IntArray {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(80)
        ShadowLooper.idleMainLooper()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val count = minOf(view.height, 400)
        val data = IntArray(view.width * count)
        image.getPixels(data, 0, view.width, 0, 0, view.width, count)
        image.recycle()
        return data
    }

    @Test fun cursorUpdatesOnlyNeedTheNearestReadings() {
        open()
        val points = series.value
        points.reads = 0
        val first = pixels()
        repeat(12) {
            cursor.longValue += 150_000L
            pixels()
        }
        val last = pixels()
        assertFalse(first.contentEquals(last))
        assertTrue("Source reads for 12 cursor moves: ${points.reads}", points.reads < 2_000)
    }

    @Test fun aNewWidthBreakSteppedModeOrReplacedRecordingRedrawsTheCurve() {
        open()
        val first = pixels()
        width.value = 230
        val narrow = pixels()
        assertFalse(first.contentEquals(narrow))
        width.value = 288
        assertArrayEquals(first, pixels())
        val changes = (1L..60L).map { base + it * 60_000L }
        breaks.value = changes
        val withBreaks = pixels()
        assertFalse(first.contentEquals(withBreaks))
        stepped.value = true
        val battery = pixels()
        assertFalse(withBreaks.contentEquals(battery))
        series.value = samples(123)
        val changed = pixels()
        assertFalse(battery.contentEquals(changed))
        stepped.value = false
        breaks.value = emptyList()
        series.value = samples(0)
        assertArrayEquals(first, pixels())
    }
}
