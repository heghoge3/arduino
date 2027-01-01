package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.sin
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
class MapRulerUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    private fun checkMap(name: String) {
        val start = 1_798_000_000_000L
        val sample = HikeImprintTest().walk(0).first()
        val track = (0..100).map { minute ->
            val t = 2 * Math.PI * minute / 100
            sample.copy(tsUtcMs = start + minute * 60_000L, steps = minute * 93,
                lat = 60.1 + .007 * sin(t) + .0007 * sin(7 * t),
                lon = 30.4 + .011 * kotlin.math.cos(t) + .002 * sin(4 * t),
                tempRaw = 18.5, tempCorr = 18.5, speedKmh = 4.2, relativeAltitudeM = 30.0)
        }
        val hike = summarize("sample", start / 1000, null, track, emptyList())
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithContentDescription("Развернуть карту").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Линейка").assertDoesNotExist()
        compose.onNodeWithContentDescription("Развернуть карту").performScrollTo().performClick()
        val fit = compose.onNode(hasContentDescription("Весь трек") or hasText("Весь трек"))
        fit.assertIsDisplayed()
        compose.onNode(hasText(if (name == "large") "Трек" else "Маршрут") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        capture("ruler-entry-$name")
        compose.onNodeWithContentDescription("Линейка").assertIsDisplayed().performClick()
        compose.onNodeWithText("Коснитесь карты").assertIsDisplayed()
        val ground = compose.onNode(hasTestTag("replay-ground") and hasAnyAncestor(isDialog()))
        fun tap(x: Float, y: Float) = ground.performTouchInput { click(Offset(width * x, height * y)) }
        compose.onNodeWithContentDescription("Убрать последнюю точку").assertIsNotEnabled()
        tap(.30f, .52f)
        compose.onNodeWithText("Ещё одна точка").assertIsDisplayed()
        tap(.44f, .42f)
        tap(.68f, .49f)
        tap(.74f, .59f)
        compose.onNodeWithContentDescription("Измерено").assertIsDisplayed()
        capture("ruler-path-$name")
        val undo = compose.onNodeWithContentDescription("Убрать последнюю точку")
        repeat(3) { undo.performClick() }
        compose.onNodeWithText("Ещё одна точка").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть линейку").performClick()
        fit.assertIsDisplayed()
        compose.onNodeWithContentDescription("Линейка").performClick()
        compose.onNodeWithText("Коснитесь карты").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть линейку").performClick()
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.onNodeWithContentDescription("Развернуть карту").assertExists()
    }

    @Test fun measureSeveralLegsAndReturnToPlayback() = checkMap("normal")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowAndLarge() {
        RuntimeEnvironment.setFontScale(2f)
        checkMap("large")
    }
}
