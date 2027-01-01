package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.App
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.demo.EmulatorStorage
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h850dp-xhdpi")
class HomePreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "home-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun show(size: String) {
        val app = RuntimeEnvironment.getApplication()
        SharedLinkPrefs(app).source = Source.EMULATOR
        val panel = app.getSharedPreferences("home-panel", 0)
        panel.edit().clear().putString("tiles", "Высота").putInt("cadence", 120).commit()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val prefs = app.getSharedPreferences("emulator-v2", 0)
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false, storage = object : EmulatorStorage {
            override fun load(): ByteArray? = null
            override fun save(bytes: ByteArray) =
                prefs.edit().putString("checkpoint", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        })
        demo.restart(historyMin = 101, day = LocalDate.of(2026, 8, 15), live = false)
        check(demo.checkpoint())
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        try {
            compose.setContent { VabuTheme { App(vm) } }
            compose.waitUntil(20_000) {
                ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
                compose.mainClock.advanceTimeBy(16)
                vm.repo.link.value == LinkState.CONNECTED && vm.repo.statusFresh.value &&
                    vm.repo.lifecycleFresh.value && vm.repo.track.value.isNotEmpty() &&
                    !vm.repo.stats.value.syncing && vm.sun.value != null
            }
            compose.runOnIdle { vm.demo.speed.value = 0 }
            capture("dashboard-$size")
            compose.onNodeWithTag("home-sun").assertExists()
            for (name in listOf("ВЫСОТА", "НАБОР", "СКОРОСТЬ", "ШАГИ", "ВЛАЖНОСТЬ", "ДАВЛЕНИЕ")) {
                compose.onNodeWithText(name).assertExists()
            }
            compose.onNodeWithTag("home-focus").assertDoesNotExist()
            compose.onNodeWithTag("home-pins").assertDoesNotExist()
            compose.onNodeWithText("Детали").assertDoesNotExist()
            compose.onNodeWithText("шаг/мин", substring = true).assertDoesNotExist()
            val dial = compose.onNodeWithTag("home-dial")
            dial.assertIsDisplayed().performClick()
            capture("pace-$size")
            dial.assertTextContains("ТЕМП", substring = true)
            check(panel.getString("dial", null) == Metric.PACE.name)
            compose.onNodeWithTag("home-chart").assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(1300)
            compose.onNodeWithText("Графики").assertIsSelected()
            compose.onNodeWithText("Темп").assertIsDisplayed()
            compose.onAllNodesWithText("мин/км").assertCountEquals(2)
            capture("pace-chart-$size")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test fun activeHikeAndPace() = show("393")

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowLayout() = show("320")
}
