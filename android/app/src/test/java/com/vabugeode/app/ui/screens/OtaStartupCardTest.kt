package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.unconfirmedBoot
import com.vabugeode.app.ota.OtaUi
import com.vabugeode.app.ota.startupCheck
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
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
@Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
class OtaStartupCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(name: String, recording: Boolean, scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val caps = unconfirmedBoot().copy(
            imageHash = ByteArray(32) { (it + 65).toByte() },
            pendingHash = ByteArray(32) { (it + 15).toByte() },
            operation = if (recording) 7L else 0L,
        )
        val report = caps.startupCheck()!!
        val state = OtaUi(text = report.message, caps = caps, target = "0.1.65")
        var queries = 0
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        OtaStatusCard(state, UpdateGate.READY, false, { fail() }, { queries++ }, { fail() })
                    }
                }
            }
        }
        compose.onNodeWithText(report.message).assertIsDisplayed()
        compose.onNodeWithText(report.code, substring = true).assertExists()
        compose.onNodeWithText("Обновить").assertDoesNotExist()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val file = File("build/screenshots/ota-$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        compose.onNodeWithText("Проверить").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, queries) }
    }

    @Test fun mismatch() = show("320", true, 1f)
    @Test fun largeType() = show("large", false, 1.6f)
    @Test @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun phone() = show("393", true, 1f)
}
