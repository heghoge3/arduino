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
    private val healthy = Departure("80 %", "SD доступна", "3D · спутников 9", "Запись не идёт",
        emptyList(), 80, false, PowerState(3.9, 80.0, 80, false, 0.0, 50.0).chargeOutlook())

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
        shot("charge-open")
        compose.runOnIdle { state.value = null }
        compose.onNodeWithText("Нет свежих показаний").assertIsDisplayed()
        compose.onNodeWithText("≈ 67 %").assertDoesNotExist()
        compose.runOnIdle { state.value = healthy.copy(charging=true, outlook=emptyList()) }
        compose.onNodeWithText("Прогноз заряда").assertDoesNotExist()
    }

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun doubleTextAndWarning() {
        show(2f)
        compose.runOnIdle { state.value = healthy.copy(outlook = listOf(ChargeAt(8,12),ChargeAt(24,0))) }
        compose.onNodeWithText("Прогноз заряда").performScrollTo().performClick()
        compose.onNodeWithText("Меньше 5 %").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("≈ 12 %").assertIsDisplayed()
        compose.onNodeWithText("Через 48 ч").assertDoesNotExist()
        shot("charge-large")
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
