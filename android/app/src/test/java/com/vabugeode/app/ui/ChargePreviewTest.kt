package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.*
import com.vabugeode.app.ui.screens.*
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ChargePreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val state = androidx.compose.runtime.mutableStateOf<Departure?>(null)
    private fun sample(percent: Int, hours: Double): Departure {
        val power = PowerState(3.9, 80.0, percent, false, 0.0, hours)
        return Departure("$percent %", "SD доступна", "3D · спутников 9", "Запись не идёт",
            emptyList(), percent, false, power.chargeOutlook(), power.toReserveMinutes())
    }
    private val healthy = sample(80, 50.0)

    private fun show(scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        state.value = healthy
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg)
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DeparturePanel(state.value, PhoneFiles("2 карты","Вчера"), Source.GADGET) {}
                }
            }
        }
    }

    @Test @Config(qualifiers="w393dp-h850dp-xhdpi")
    fun freshAndStaleForecast() {
        show(1f)
        compose.onNodeWithText("Через 8 ч").assertDoesNotExist()
        shot("charge-closed")
        compose.onNodeWithText("Прогноз заряда").performClick()
        compose.onNodeWithText("≈ 67 %").assertIsDisplayed()
        compose.onNodeWithText("≈ 42 %").assertIsDisplayed()
        compose.onNodeWithText("Меньше 5 %").assertIsDisplayed()
        compose.onNodeWithText("≈ 40 ч").assertIsDisplayed()
        shot("charge-open")
        compose.runOnIdle { state.value = null }
        compose.onNodeWithText("Нет свежих показаний").assertIsDisplayed()
        compose.onNodeWithText("≈ 67 %").assertDoesNotExist()
        compose.onNodeWithText("До 15 %").assertDoesNotExist()
        compose.runOnIdle { state.value = healthy.copy(charging=true, outlook=emptyList()) }
        compose.onNodeWithText("Прогноз заряда").assertDoesNotExist()
    }

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun doubleTextAndWarning() {
        show(2f)
        compose.runOnIdle { state.value = sample(80, 9.4) }
        compose.onNodeWithText("Прогноз заряда").performScrollTo().performClick()
        compose.onNodeWithText("Меньше 5 %").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("≈ 12 %").assertIsDisplayed()
        compose.onNodeWithText("Через 48 ч").assertDoesNotExist()
        compose.onNodeWithText("≈ 7 ч 30 мин").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("До 15 %").performScrollTo().assertIsDisplayed()
        shot("charge-large")
        compose.runOnIdle { state.value = sample(16, 2.4) }
        compose.onNodeWithText("< 15 мин").performScrollTo().assertIsDisplayed()
        shot("charge-soon")
        compose.onNodeWithText("Прогноз заряда").performScrollTo().performClick()
        compose.onNodeWithText("Карта памяти").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("≈ 12 %").assertDoesNotExist()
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
