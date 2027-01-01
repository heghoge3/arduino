package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.screens.CueSettings
import com.vabugeode.app.ui.screens.JournalSettings
import com.vabugeode.app.ui.screens.PatchSwitch
import com.vabugeode.app.ui.screens.companionVisible
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SwitchRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun brokenSoundToggleDefaultsToSilenceAndPreservesTouch() {
        val prefs = compose.activity.getSharedPreferences("hike-cues", 0)
        prefs.edit().putString("sound", "disabled").putBoolean("touch", true).commit()
        compose.setContent { VabuTheme { Column(Modifier.verticalScroll(rememberScrollState())) { CueSettings() } } }
        compose.onNodeWithText("Звуки записи").assertIsOff()
        compose.onNodeWithText("Тактильный отклик").assertIsOn()
        assertEquals("disabled", prefs.getString("sound", null))
    }

    @Test fun damagedCoverAndPatchChoicesRemainEditable() {
        val prefs = compose.activity.getSharedPreferences("journal", 0)
        prefs.edit().putString("patches", "old").putInt("pixel-covers", 7).commit()
        compose.setContent { VabuTheme { Column { JournalSettings(); PatchSwitch() } } }
        compose.onNodeWithText("Пиксельные обложки походов").assertIsOn().performClick()
        compose.onNodeWithText("Нашивки достижений").assertIsOn()
        compose.waitForIdle()
        assertFalse(prefs.getBoolean("pixel-covers", true))
        assertEquals("old", prefs.getString("patches", null))
    }

    @Test fun invalidCompanionValueDoesNotBreakHomeOrLaterPreferenceUpdates() {
        val prefs = compose.activity.getSharedPreferences("pocket-eyes", 0)
        prefs.edit().putString("visible", "old").commit()
        compose.setContent { Text(if (companionVisible()) "Виден" else "Скрыт") }
        compose.onNodeWithText("Виден").assertExists()
        compose.runOnIdle { prefs.edit().putBoolean("visible", false).commit() }
        compose.onNodeWithText("Скрыт").assertExists()
        compose.runOnIdle { prefs.edit().putInt("visible", 0).commit() }
        compose.onNodeWithText("Виден").assertExists()
    }
}
