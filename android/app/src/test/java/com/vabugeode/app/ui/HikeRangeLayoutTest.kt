package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.reviewHike
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.screens.HikeMeasurements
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
@Config(sdk = [34], qualifiers = "w360dp-h880dp-xhdpi")
class HikeRangeLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun valuesStayWithTheirLabelsWhenTheHeaderWraps() {
        val points = List(2) { i ->
            val t = if (i == 0) 6.9 else 18.1
            TrackPoint(
                1_798_761_600_000L + i * 60_000L, 59.94, 30.31, null, 10, 1.0, 0.0, false, 0, null, null,
                t, t, 45.0, 1000.0, 30.0, 3.9, 15.0, 78, i * 22, 0.0, PositionSource.GPS, null,
            )
        }
        val review = reviewHike(points, points.first().tsUtcMs, points.last().tsUtcMs, .75)
        val data = hikeMeasurementData(points, review)
        val size = mutableStateOf(360 to 1f)
        compose.setContent {
            VabuTheme {
                val (width, scale) = size.value
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Surface(Modifier.width(width.dp), color = Palette.Bg) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            HikeMeasurements(data, review, null)
                        }
                    }
                }
            }
        }
        for (case in listOf(360 to 1f, 320 to 1.45f)) {
            compose.runOnIdle { size.value = case }
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Мин", substring = true, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val text = layout.layoutInput.text.text
            if (case.first == 360) assertEquals(1, layout.lineCount)
            for ((label, value) in listOf("Мин" to "6,9", "Макс" to "18,1")) {
                assertTrue(text, label in text && value in text)
                assertEquals(text, layout.getLineForOffset(text.indexOf(label)),
                    layout.getLineForOffset(text.indexOf(value) + value.lastIndex))
            }
        }
    }
}
