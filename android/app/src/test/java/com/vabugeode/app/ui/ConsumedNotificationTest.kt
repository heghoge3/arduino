package com.vabugeode.app.ui

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.vabugeode.app.MainActivity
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
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ConsumedNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private fun settle() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(1000)
        ShadowLooper.idleMainLooper()
    }

    @Test fun restoreTheOpenPageUntilAnotherNotificationIsTapped() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("backups", 0).edit().putBoolean("enabled", false).commit()
        app.getSharedPreferences("link", 0).edit().putString("source", "EMULATOR").commit()
        app.getSharedPreferences("app-permissions", 0).edit().putBoolean("initial-request", true).commit()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", false).commit()
        compose.mainClock.autoAdvance = false
        fun notification() = Intent(app, MainActivity::class.java).putExtra("achievements", true)
        ActivityScenario.launch<MainActivity>(notification()).use { scene ->
            settle()
            compose.onNodeWithText("Достижения").assertExists()
            scene.recreate()
            settle()
            compose.onNodeWithText("Достижения").assertExists()
            compose.onNodeWithText("Карта").performClick()
            settle()
            compose.onNodeWithText("Карта").assertIsSelected()
            scene.recreate()
            settle()
            compose.onNodeWithText("Карта").assertIsSelected()
            scene.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, notification()) }
            settle()
            compose.onNodeWithText("Достижения").assertExists()
        }
    }
}
