package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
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
class KilometreGlanceTest {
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


    private val live = mutableStateOf(true)
    private val distance = mutableStateOf<Double?>(5.313)
    private val stopped = mutableStateOf<Long?>(null)
    private val start = mutableStateOf(1L)
    private val device = mutableStateOf("a")
    private fun setup() {
        compose.setContent { VabuTheme {
            Box(Modifier.size(100.dp).then(glanceAction(device.value, start.value, live.value, distance.value,
                12_345_678L, stopped.value, HikePace(1000.0, 521)))) {
                Text("Путь")
            }
        } }
        compose.onNodeWithText("Путь").performClick()
    }
    private fun closed() = compose.onNodeWithText("На ходу").assertDoesNotExist()

    @Test fun followsMetresAndDismissesOnPauseLossOrChangeOfHike() {
        setup()
        compose.onNodeWithText("До 6 км").assertIsDisplayed()
        capture("glance-progress")
        compose.runOnIdle { distance.value = 5.999 }
        compose.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { distance.value = 6.0 }
        compose.onNodeWithText("До 7 км").assertIsDisplayed()
        compose.onNodeWithText("1000", useUnmergedTree = true).assertIsDisplayed()
        capture("glance-km")
        compose.runOnIdle { live.value = false }
        closed()
        compose.onNodeWithText("Путь").assertHasNoClickAction()
        compose.runOnIdle { live.value = true }
        closed()
        compose.onNodeWithText("Путь").performClick()
        compose.onNodeWithText("На ходу").assertIsDisplayed()
        compose.runOnIdle { start.value++ }
        closed()
        compose.onNodeWithText("Путь").performClick()
        compose.onNodeWithText("На ходу").assertIsDisplayed()
        compose.runOnIdle { device.value = "b" }
        closed()
        compose.onNodeWithText("Путь").performClick()
        compose.runOnIdle { distance.value = Double.NaN }
        closed()
        compose.onNodeWithText("Путь").assertHasNoClickAction()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aLongHikeAndAStopAtDoubleScale() {
        RuntimeEnvironment.setFontScale(2f)
        distance.value = 153.5
        stopped.value = 17 * 60_000L
        setup()
        capture("glance-stop")
        compose.onNodeWithText("До 154 км").assertIsDisplayed()
        compose.onNodeWithText("Стоянка").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("00:17").performScrollTo().assertIsDisplayed()
        capture("glance-stop-end")
        compose.onNodeWithContentDescription("Закрыть крупные показания").performScrollTo().performClick()
        closed()
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun aShortLandscapeWindowCanDismissAndScroll() {
        distance.value = 120.0
        setup()
        compose.onNodeWithContentDescription("Закрыть крупные показания").assertIsDisplayed()
        capture("glance-landscape")
        compose.onNodeWithText("120,000").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("8:41").assertIsDisplayed()
        capture("glance-landscape-end")
        compose.onNodeWithContentDescription("Закрыть крупные показания").performScrollTo().performClick()
        closed()
    }
}
