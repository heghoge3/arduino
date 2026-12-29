package com.vabugeode.app.ui

import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.ui.screens.Climate
import com.vabugeode.app.ui.screens.GlassLight
import com.vabugeode.app.ui.screens.chamberGlass
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlassTiltLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val sensors get() = shadowOf(compose.activity.getSystemService(SensorManager::class.java))
    private val visible = mutableStateOf(true)
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun open(type: Int = Sensor.TYPE_GRAVITY) {
        sensors.addSensor(ShadowSensor.newInstance(type))
        compose.activity.getSharedPreferences("home-glass", 0).edit().clear().commit()
        val climate = Climate(14, GlassLight.DAY, humidity = 50, wind = 0, clouds = 0)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (visible.value) Box(Modifier.size(200.dp, 120.dp).then(chamberGlass(climate)))
            }
        }
        compose.mainClock.advanceTimeBy(128)
        compose.waitForIdle()
    }

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(80)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeByFrame()
    }

    @Test fun noSensorWhilePausedEvenWithoutACompositionFrame() {
        open()
        var pausedListeners = 0
        repeat(24) {
            assertEquals(1, sensors.listeners.size)
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                pausedListeners += sensors.listeners.size
                owner.lifecycle.currentState = Lifecycle.State.RESUMED
            }
        }
        assertEquals(0, pausedListeners)
        assertEquals(1, sensors.listeners.size)
        visible.value = false
        step()
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun accelerometerFallbackAndPowerSaverSurviveBackgroundAndReturn() {
        open(Sensor.TYPE_ACCELEROMETER)
        val power = shadowOf(compose.activity.getSystemService(PowerManager::class.java))
        assertEquals(1, sensors.listeners.size)
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            power.setIsPowerSaveMode(true)
        }
        assertTrue(sensors.listeners.isEmpty())
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        assertTrue(sensors.listeners.isEmpty())
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            power.setIsPowerSaveMode(false)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        step()
        assertEquals(1, sensors.listeners.size)
    }

    @Test fun togglingStaticModeReleasesTheSensorAndDoesNotStackListeners() {
        open()
        val prefs = compose.activity.getSharedPreferences("home-glass", 0)
        repeat(3) {
            assertEquals(1, sensors.listeners.size)
            compose.runOnUiThread { prefs.edit().putBoolean("STATIC", true).commit() }
            step()
            assertTrue(sensors.listeners.isEmpty())
            compose.runOnUiThread { prefs.edit().putBoolean("STATIC", false).commit() }
            step()
        }
        assertEquals(1, sensors.listeners.size)
    }
}
