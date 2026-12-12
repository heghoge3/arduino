package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performScrollTo
import com.vabugeode.app.ui.screens.ClimateChamber
import com.vabugeode.app.data.Weather
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vabugeode.app.ui.screens.GlassSettings
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class GlassPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun samplesAndSwitches() {
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        prefs.edit().putBoolean("STATIC", true).commit()
        compose.setContent { VabuTheme { GlassSettings() } }
        compose.onNodeWithText("Настроить").performClick()
        val view = compose.activity.window.decorView
        val dir = File("build/screenshots").apply { mkdirs() }
        listOf("Закат", "Дождь", "Иней", "Ночь").forEachIndexed { index, name ->
            compose.onNodeWithText(name).performClick()
            compose.onNodeWithText("Образец · $name").assertIsDisplayed()
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(image)) }
            File(dir, "glass-preview-$index.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        compose.onNodeWithText("Свет по солнцу").performClick()
        compose.waitForIdle()
        assertFalse(prefs.getBoolean("LIGHT", true))
    }

    @Test fun currentWeatherUsesForecastTimeZoneAndAllowsOlderCaches() {
        val daily = """"daily":{"time":[]},"timezone":"Asia/Tokyo""""
        val current = """"current":{"time":"2026-12-12T09:00","weather_code":75,"wind_speed_10m":9.2,"cloud_cover":80}"""
        val now = java.time.Instant.parse("2026-12-12T00:00:00Z").toEpochMilli()
        assertEquals(Weather.Current(now,75,9.2,80), Weather.parse("{$daily,$current}", now, null).current)
        assertEquals(null, Weather.parse("{$daily}", now, null).current)
    }

    @Test fun chamberPresetsAreEditableWithoutTouchingTheDevice() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        compose.setContent {
            VabuTheme { Column(Modifier.verticalScroll(rememberScrollState())) { ClimateChamber(vm) } }
        }
        compose.onNodeWithText("Климатическая камера").performClick()
        compose.onNodeWithText("Метель").performClick()
        compose.onNodeWithText("Интенсивность").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Климатическая камера").performScrollTo()
        compose.waitForIdle()
        assertEquals(null, vm.climate.value)
        assertEquals(-20, vm.lastClimate.temperature)
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir,"climate-controls.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        image.recycle()
    }
}
