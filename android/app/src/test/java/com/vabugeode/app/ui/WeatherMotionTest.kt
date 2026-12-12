package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.screens.*
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class WeatherMotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun precipitationAndHeatMoveOnStaticGlass() {
        val calm = Climate(14, GlassLight.DAY, humidity = 50, wind = 0, clouds = 0)
        val cases = listOf(
            "Дождь" to calm.copy(precipitation = Precipitation.RAIN, intensity = 95),
            "Снег" to calm.copy(temperature = -2, precipitation = Precipitation.SNOW, intensity = 80),
            "Жара" to calm.copy(temperature = 41),
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
                    cases.forEach { (label, climate) ->
                        Box(Modifier.fillMaxWidth().height(166.dp).recessedDisplay().then(chamberGlass(climate)),
                            contentAlignment = Alignment.Center) {
                            Text(label, color = Palette.Text)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val export = System.getenv("POLIMER_WEATHER_FRAMES") == "1"
        val folder = File("build/weather-frames")
        if (export) folder.mkdirs()
        fun frame(index: Int) {
            compose.runOnUiThread { view.draw(Canvas(image)) }
            if (export) File(folder,"$index.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        frame(0)
        val start = image.copy(Bitmap.Config.ARGB_8888, false)
        val count = if (export) 120 else 12
        for (i in 1..count) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(50, ignoreFrameDuration = true)
            if (export || i == count) frame(i)
        }
        for (i in cases.indices) {
            val top = (view.height - 3*348)/2 + i*348
            fun panel(bitmap: Bitmap) = Bitmap.createBitmap(bitmap, 30, top, view.width-60, 332)
            val a = panel(start)
            val b = panel(image)
            assertFalse(cases[i].first, a.sameAs(b))
            a.recycle()
            b.recycle()
        }
        start.recycle()
        image.recycle()
    }
}
