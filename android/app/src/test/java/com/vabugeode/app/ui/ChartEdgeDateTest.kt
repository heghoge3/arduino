package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w440dp-h300dp-xhdpi")
class ChartEdgeDateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lastDayAppearsOnceOnTheAxis() = verify("2026-11-24T18:00")

    @Test fun changingTheYearKeepsTheFinalDateAndItsYear() = verify("2027-01-02T18:00")

    private fun verify(localEnd: String) {
        val end = LocalDateTime.parse(localEnd).atZone(ZoneId.systemDefault())
        val t1 = end.toInstant().toEpochMilli()
        val t0 = end.minusDays(4).toInstant().toEpochMilli()
        val bounds = mutableStateOf<LongRange?>(null)
        val curve = ChartSeries(listOf(t0 to 1.0, t1 to 5.0), Palette.Temp, "Тест")
        compose.setContent {
            VabuTheme {
                Box {
                    LineChart(listOf(curve), Modifier.size(440.dp, 180.dp), interactive = false,
                        timeBounds = bounds.value)
                }
            }
        }
        // At this width the last midnight is well clear of both neighbouring
        // labels. When the end date is not pinned, midnight must keep its text.
        fun labelAt(fromDp: Int, throughDp: Int): Boolean {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnIdle { view.draw(Canvas(bitmap)) }
            try {
                for (y in 328 until 360) for (x in fromDp * 2 until throughDp * 2) {
                    if (Color.blue(bitmap.getPixel(x, y)) > 130) return true
                }
                return false
            } finally { bitmap.recycle() }
        }
        assertTrue("The last midnight should be labelled", labelAt(348, 373))
        assertFalse("No edge label without bounds", labelAt(402, 436))
        bounds.value = t0..t1
        compose.waitForIdle()
        assertTrue("The actual end date must stay visible", labelAt(402, 436))
        assertFalse("The same date is also printed at midnight", labelAt(348, 373))
        assertTrue("The previous day is retained", labelAt(249, 274))
    }
}
