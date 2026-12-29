package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.ui.screens.LogScreen
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogScreenLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String, withDialog: Boolean = false) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread {
            val canvas = Canvas(bitmap)
            view.draw(canvas)
            if (withDialog) {
                val dialog = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog()).window!!.decorView
                val base = IntArray(2).also(view::getLocationOnScreen)
                val pos = IntArray(2).also(dialog::getLocationOnScreen)
                canvas.translate((pos[0] - base[0]).toFloat(), (pos[1] - base[1]).toFloat())
                dialog.draw(canvas)
            }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "log-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun show(label: String, scale: Float) {
        val app = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setFontScale(scale)
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val vm = AppViewModel(app)
        vm.demo.handle(Cmd.SetDebug(false))
        vm.link.setSource(Source.EMULATOR)
        compose.mainClock.autoAdvance = false
        var closed = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    LogScreen(vm, PaddingValues(0.dp)) { closed = true }
                }
            }
        }
        compose.runOnIdle { vm.repo.connect() }
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.debug == false
        }
        repeat(5) {
            ShadowLooper.idleMainLooper(150, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(150)
        }
        compose.onNodeWithContentDescription("Поделиться журналом").assertIsDisplayed()
        compose.onNodeWithText("Только на телефоне").assertIsDisplayed()
        capture("mismatch-$label")
        compose.onNodeWithText("Включить на приборе").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.debug == true
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("В пути · 1 мин", substring = true).assertIsDisplayed()
        capture("current-$label")
        compose.onNodeWithContentDescription("Только проблемы").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Только проблемы").assertIsDisplayed()
        compose.onNodeWithText("Телефон").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        capture("filtered-$label")
        compose.onNodeWithContentDescription("Поделиться журналом").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("В записях могут быть личные данные.").assertIsDisplayed()
        compose.onNodeWithText("Только лента").assertExists()
        capture("export-$label", withDialog = true)
        val full = compose.onNodeWithText("Полный журнал")
        if (scale > 1f) {
            compose.onNode(hasScrollAction() and hasAnyAncestor(isDialog())).performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(500)
        }
        full.assertIsDisplayed()
        compose.onNodeWithText("Получателя выберете", substring = true).assertIsDisplayed()
        capture("export-end-$label", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Поделиться").assertDoesNotExist()
        compose.onNodeWithContentDescription("Назад к диагностике").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun normal() = show("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrow() = show("large", 2f)
}
