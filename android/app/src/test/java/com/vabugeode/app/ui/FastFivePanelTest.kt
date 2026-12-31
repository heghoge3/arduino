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
import com.vabugeode.app.ui.screens.*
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
@Config(sdk = [34])
class FastFivePanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun walk(scale: Float, name: String, gps: Boolean) {
        val local = if (name == "day") "2026-12-28T15:00:00" else "2026-12-28T23:20:00"
        val t = java.time.LocalDateTime.parse(local).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        var now = t
        val samples = listOf(800, 545, 530, 517, 521, 505, 635).map { seconds ->
            val start = now
            now += seconds * 1000
            ActivitySample(start,now,1000.0)
        }
        val review = HikeReview(t,now,samples,emptyList(),AltitudeReview(emptyList(),null,null),
            ZoneOffset.UTC,fromTrack = true)
        val route = HikeReplay(listOf(ReplayLine(
            (listOf(t) + samples.map { it.endMs }).mapIndexed { i, time -> ReplayPoint(time,48.0+i*.005,56.0) },
            if (gps) PositionSource.GPS else PositionSource.NONE)), emptyList())
        val moments = hikeMoments(review,hikeMeasurementData(emptyList(),review),null, route = route)
        val goal = moments.single { it.kind == MomentKind.FIVE }
        assertEquals(gps,goal.hasPosition)
        assertEquals(gps,moments.single { it.kind == MomentKind.PACE }.hasPosition)
        assertEquals(gps,moments.single { it.kind == MomentKind.WALK }.hasPosition)
        assertEquals(samples[5].endMs,goal.time)
        assertEquals(samples[0].endMs,goal.since)
        assertEquals("43 мин 38 с",goal.value)
        var sought = -1L
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,scale)) {
                VabuTheme {
                    Column(Modifier.fillMaxSize().background(Palette.Bg)
                        .verticalScroll(rememberScrollState()).padding(16.dp)) {
                        MomentsPanel(moments,true) { sought=it }
                    }
                }
            }
        }
        compose.onNodeWithText("43 мин 38 с").performScrollTo().assertIsDisplayed()
        val row = compose.onNodeWithText("Лучшие 5 км").assertIsDisplayed()
        if (gps) {
            row.assertHasClickAction().performClick()
            assertEquals(goal.time,sought)
        } else {
            row.assertHasNoClickAction()
            compose.onNodeWithText("Лучший км · №6").assertHasNoClickAction()
            compose.onNodeWithText("Без остановок").assertHasNoClickAction()
        }
        val caption = if (name == "day") "15:13–15:56" else "28.12 23:33\n29.12 00:16"
        compose.onNodeWithText(caption).performScrollTo().assertIsDisplayed()
        shot("five-$name")
    }
    @Test @Config(qualifiers="w393dp-h850dp-xhdpi")
    fun finishOnMap() = walk(1f, "normal", true)

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun largeOnSmallPhone() = walk(2f, "large", true)

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun lineWithoutGPS() = walk(1f, "no-fix", false)
    @Test @Config(qualifiers="w360dp-h800dp-xhdpi")
    fun singleDay() = walk(1f, "day", true)

    @Test fun repeatedLocalHourAndUnavailableLocations() {
        val early = java.time.Instant.parse("2026-10-25T00:55:00Z").toEpochMilli()
        val late = java.time.Instant.parse("2026-10-25T01:35:00Z").toEpochMilli()
        assertEquals("02:55 +02:00\n02:35 +01:00",
            stretchCaption(early,late,false,java.time.ZoneId.of("Europe/Berlin")))
        val line = ReplayLine(listOf(ReplayPoint(early,50.0,12.0),ReplayPoint(late,50.01,12.0)),PositionSource.GPS)
        val route = HikeReplay(listOf(line),emptyList())
        assertEquals(false, FastFive(0,early).moment(route).hasPosition)
        assertEquals(false, FastFive(early,late+1).moment(route).hasPosition)
        assertEquals(false, FastFive(early,late).moment(null).hasPosition)
        assertEquals(true, FastFive(early,late).moment(route).hasPosition)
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
