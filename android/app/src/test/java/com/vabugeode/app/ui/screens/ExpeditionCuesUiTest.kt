package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.App
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class ExpeditionCuesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun tabHapticsOnlyOnChangeAndRespectSwitch() {
        val app = RuntimeEnvironment.getApplication()
        SharedLinkPrefs(app).source = Source.EMULATOR
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val prefs = app.getSharedPreferences("hike-cues", 0)
        prefs.edit().remove("tab-touch").putBoolean("touch", false).commit()
        val vm = AppViewModel(app)
        val pulses = mutableListOf<HapticFeedbackType>()
        val feedback = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                pulses.add(hapticFeedbackType)
            }
        }
        try {
            compose.setContent { CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                VabuTheme { App(vm) }
            } }
            compose.onNodeWithText("Графики").performClick()
            compose.onNodeWithText("Графики").performClick()
            compose.runOnIdle { assertEquals(listOf(HapticFeedbackType.LongPress), pulses) }
            compose.runOnUiThread { prefs.edit().putBoolean("tab-touch", false).apply() }
            compose.waitForIdle()
            compose.onNodeWithText("Устройство").performClick()
            compose.runOnIdle { assertEquals(1, pulses.size) }
            compose.onNodeWithText("Устройство").assertIsSelected()
            compose.onNodeWithText("Ночлег").assertDoesNotExist()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test fun recordingAndNavigationHaveIndependentPreferences() {
        val prefs = compose.activity.getSharedPreferences("hike-cues", 0)
        prefs.edit().putBoolean("touch", true).remove("tab-touch").commit()
        compose.setContent { VabuTheme { Column { CueSettings() } } }
        compose.onNodeWithText("Вибрация при смене вкладки").assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("Тактильный отклик").assertIsOn()
        assertFalse(prefs.getBoolean("tab-touch", true))
    }
}
