package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertHasNoClickAction
import com.vabugeode.app.model.*
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.ui.screens.HomeScreen
import androidx.compose.foundation.layout.PaddingValues
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import com.vabugeode.app.ui.screens.HomeConnectionStatus
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h900dp-xhdpi")
class ReadingsNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun disconnectedStatusShowsAutomaticReconnect() {
        compose.setContent { VabuTheme {
            HomeConnectionStatus(LinkState.DISCONNECTED, 1_793_000_000_000, true, true, null)
        } }
        compose.onNodeWithText("Последние данные", substring = true).assertExists()
        compose.onNodeWithText("Переподключаемся…").assertExists()
        compose.onNodeWithText("Подключить").assertDoesNotExist()
    }

    @Test fun connectionWithoutStatusIsNotPresentedAsLive() {
        compose.setContent { VabuTheme { HomeConnectionStatus(LinkState.CONNECTED, 1_793_000_000_000, true, true, null) } }
        compose.onNodeWithText("Ожидаем свежие показания").assertExists()
        compose.onNodeWithText("Переподключаемся…").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1040dp-xhdpi")
    fun homeShowsSavedReadingsImmediatelyWhileConnecting() {
        val app = RuntimeEnvironment.getApplication()
        check(app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit())
        val vm = AppViewModel(app)
        vm.repo.use(NoTransport)
        ShadowLooper.idleMainLooper()
        vm.repo.link.value = LinkState.CONNECTING
        vm.repo.info.value = DeviceInfo("ПОЛИМЕР", "ESP32-S3", "0.1.20", 0, 0, 0, "GPS", emptyList())
        val status = DeviceStatus(
            Instant.parse("2026-11-27T08:32:00Z").toEpochMilli(), PowerMode.CAMP, true,
            GpsState(GpsFix.OFF, 0, 0, Double.NaN, 0.0, 0.0, 85.0, emptyList(), false, 0),
            EnvState(0.1, 0.1, 94.0, 993.0, 0.0, -3.9, relativeAltitudeM = 142.0),
            PowerState(3.97, 12.0, 67, false, 10.0, 72.0),
            64_896, 0.0, 49.3, PositionSource.NONE, 59.93, 30.31,
        )
        vm.repo.status.value = status
        compose.setContent { VabuTheme { HomeScreen(vm, PaddingValues()) } }
        compose.onNodeWithText("Последние данные", substring = true).assertExists()
        compose.onNodeWithText("Переподключаемся…").assertExists()
        compose.onNodeWithText("нажмите любую кнопку", substring = true).assertExists()
        compose.onNodeWithContentDescription("Температура").assertExists()
        compose.onNodeWithText("НА ПРИБОРЕ").assertExists()
        compose.onNodeWithText("49,3", substring = true).assertExists()
        compose.onNodeWithText("МЕТКА").assertDoesNotExist()
        compose.onNodeWithText("ПАУЗА").assertDoesNotExist()
        compose.onNodeWithText("Подключить").assertDoesNotExist()
        compose.onNodeWithText("0.1.21", substring = true).assertDoesNotExist()
        compose.waitUntil(5_000) { vm.sun.value != null }
        val sunset = compose.onNodeWithText("Закат ", substring = true)
        val sunsetPosition = sunset.getUnclippedBoundsInRoot()
        compose.runOnIdle { vm.repo.status.value = status.copy(env = status.env.copy(tempRaw = -0.1)) }
        val reading = compose.onNodeWithText("−0,1°").getUnclippedBoundsInRoot()
        assertEquals(sunsetPosition, sunset.getUnclippedBoundsInRoot())
        assertTrue(sunsetPosition.top >= reading.bottom)
        compose.onNodeWithTag("home-sensors").assertHasNoClickAction()
        for ((left, right) in listOf("ДАВЛЕНИЕ" to "ВЛАЖНОСТЬ", "ВЫСОТА" to "НАБОР", "ШАГИ" to "ВЛАЖНОСТЬ", "НАБОР" to "СКОРОСТЬ")) {
            val leftCard = compose.onNodeWithText(left).getUnclippedBoundsInRoot()
            val rightCard = compose.onNodeWithText(right).getUnclippedBoundsInRoot()
            assertEquals(leftCard.bottom, rightCard.bottom)
        }
        compose.runOnIdle {
            vm.repo.status.value = status.copy(
                env = status.env.copy(tempRaw = -0.04, pressureTrend3h = -0.04),
                distanceKm = 0.0,
            )
        }
        compose.onNodeWithText("0°").assertExists()
        compose.onNodeWithText("0\u00a0км").assertExists()
        compose.onNodeWithText("→ 0 за 3 ч").assertDoesNotExist()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screenshots").mkdirs()
        File("build/screenshots/home_saved.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
