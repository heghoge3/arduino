package com.vabugeode.app.ui

import android.Manifest
import android.location.LocationManager
import android.location.LocationManager.NETWORK_PROVIDER
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.vabugeode.app.data.WeatherUpdates
import com.vabugeode.app.ui.screens.WeatherPanel
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("DEPRECATION") // ShadowLocationManager exposes listener identities for cancellation checks.
class WeatherLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val system get() = shadowOf(app.getSystemService(LocationManager::class.java))
    private val visible = mutableStateOf(true)

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(80)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun open(): AppViewModel {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        system.setLocationEnabled(true)
        system.setProviderEnabled(NETWORK_PROVIDER, true)
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { if (visible.value) WeatherPanel(vm) } }
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        return vm
    }

    private fun refresh(vm: AppViewModel) {
        compose.onNodeWithContentDescription("Обновить прогноз").performClick()
        step()
        assertEquals(WeatherUpdates.State.UPDATING, vm.weatherUpdates.state.value)
        assertEquals(1, system.requestLocationUpdateListeners.size)
    }

    @Test fun changingTabsReleasesTheManualForecastListenerAndAllowsAnotherTry() {
        val vm = open()
        repeat(3) {
            refresh(vm)
            visible.value = false
            step()
            assertTrue(system.requestLocationUpdateListeners.isEmpty())
            assertEquals(WeatherUpdates.State.IDLE, vm.weatherUpdates.state.value)
            visible.value = true
            step()
        }
    }

    @Test fun pausedPhoneReleasesManualLocationEvenIfPermissionChangesBeforeResume() {
        val vm = open()
        refresh(vm)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowLooper.idleMainLooper()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        assertEquals(WeatherUpdates.State.IDLE, vm.weatherUpdates.state.value)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }
}
