package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.store.GadgetRow
import com.vabugeode.app.ui.screens.BeaconPanel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h400dp-xhdpi")
class BeaconAgeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val base = 1_750_075_200_000L
    private var reads = 0
    private val row = mutableStateOf(sample(base - 59_000))
    private fun sample(beacon: Long) = GadgetRow(
        "unit", null, null, null, null, base, beaconMs = beacon, phoneLat = 59.9, phoneLon = 30.3, phoneAcc = 6,
    )

    private fun state(next: Lifecycle.State) {
        compose.runOnUiThread { lifecycleOwner.lifecycle.currentState = next }
        ShadowLooper.idleMainLooper()
    }

    private fun open() {
        compose.mainClock.autoAdvance = false
        state(Lifecycle.State.RESUMED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                VabuTheme {
                    Surface(color = Palette.Bg) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            BeaconPanel(row.value) {
                                reads++
                                base + compose.mainClock.currentTime
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(160)
        compose.onNodeWithText("Последний маячок").assertExists()
    }

    @Test fun ageAdvancesAtTheBeaconMinuteAndNewSamplesResetTheClock() {
        open()
        compose.onNodeWithText("1 мин назад").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("1 мин назад").assertExists()
        compose.runOnUiThread { row.value = sample(base + compose.mainClock.currentTime - 100) }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(320)
        compose.onNodeWithText("1 мин назад").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(59_000)
        compose.onNodeWithText("1 мин назад").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("1 мин назад").assertExists()
    }

    @Test fun hiddenScreenStopsReadingTheClockAndRefreshesWhenResumed() {
        open()
        state(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(160)
        reads = 0
        compose.mainClock.advanceTimeBy(600_000)
        assertEquals(0, reads)
        state(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(240)
        compose.onNodeWithText("10 мин назад").assertExists()
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("11 мин назад").assertExists()
    }

    @Test fun noBeaconOrFutureBeaconCannotLookCurrent() {
        row.value = sample(base + 88_000)
        open()
        compose.mainClock.advanceTimeBy(62_000)
        compose.onNodeWithText("назад", substring = true).assertDoesNotExist()
        compose.runOnUiThread { row.value = sample(0) }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(320)
        reads = 0
        compose.onNodeWithText("Последний маячок").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(120_000)
        assertEquals(0, reads)
    }
}
