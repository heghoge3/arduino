package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.App
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import com.vabugeode.app.model.*
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.Instant
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class CampClockTest {
    private val now = Instant.parse("2026-06-21T02:00:00Z").toEpochMilli()
    private val status = DeviceStatus(
        now - 60_000, PowerMode.CAMP, true,
        GpsState(GpsFix.OFF, 0, 0, Double.NaN, 0.0, 0.0, null, emptyList(), false, 0),
        EnvState(10.0, 10.0, 50.0, 1000.0, 80.0, 0.0),
        PowerState(3.9, 5.0, 70, false, 10.0, 5.0),
        0, 0.0, 0.0, PositionSource.NONE, 55.74, 33.07, timeSynced = true,
    )
    private val sun = SunSchedule(listOf(SunSchedule.Event(now+3600000, SunSchedule.Kind.SUNRISE)))
    @Test fun noStaleReadingsWhenAsleep() {
        assertEquals(CampReadings(now, false, null, null, null), campReadings(now, status, false, false, sun))
        assertEquals(CampReadings(now, false, 10.0, 70, now + 3600000), campReadings(now, status, true, false, sun))
        assertEquals(status.timeUtcMs, campReadings(now, status, true, true, sun).time)
    }
    @Test fun invalidReadingsAreNotShownAsZero() {
        val missing = status.copy(env = status.env.copy(tempRaw = Double.NaN),
            power = status.power.copy(voltage = 0.0, percent = 0), timeSynced = false)
        assertEquals(CampReadings(now, false, null, null, null), campReadings(now, missing, true, false, sun))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class CampClockUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun brightnessCyclesAndCloseWorks() {
        val time = Instant.parse("2026-06-21T02:00:00Z").toEpochMilli()
        var closed = false
        compose.setContent {
            VabuTheme { CampClockFace(CampReadings(time, false, -1.0, 54, time + 3600000)) { closed = true } }
        }
        compose.onNodeWithText("НОЧЛЕГ").assertIsDisplayed()
        val digits = compose.onNodeWithTag("camp-time").assertTextEquals(Fmt.time(time)).assertIsDisplayed()
        for (i in listOf(2, 3, 1, 2)) {
            digits.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Яркость $i из 3"))
            digits.performClick()
        }
        compose.onNodeWithText("Восход в " + Fmt.time(time + 3600000)).assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть часы").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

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
            compose.onNodeWithText("Ночлег").performScrollTo().performClick()
            compose.onNodeWithTag("camp-clock").assertIsDisplayed()
            compose.onNodeWithContentDescription("Закрыть часы").performClick()
            compose.onNodeWithTag("camp-clock").assertDoesNotExist()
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
