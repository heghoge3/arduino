package com.vabugeode.app.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.vabugeode.app.ui.screens.BaseMap
import com.vabugeode.app.ui.screens.hasInternet
import com.vabugeode.app.ui.screens.mapNeedsTrackOnly
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MapConnectivityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = shadowOf(app.getSystemService(ConnectivityManager::class.java))
    private val onlineLayer = mutableStateOf(true)
    private var online = false
    private val a = ShadowNetwork.newInstance(21)
    private val b = ShadowNetwork.newInstance(22)
    private val validated = ShadowNetworkCapabilities.newInstance().also {
        shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    private val unvalidated = ShadowNetworkCapabilities.newInstance()

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(80)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun open(): ConnectivityManager.NetworkCallback {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            if (onlineLayer.value) {
                val value = hasInternet(app)
                SideEffect { online = value }
            }
        }
        step()
        return manager.networkCallbacks.single()
    }

    @Test fun noRegistrationWhenStoppedAndLateEventsCannotWakeTheNextMap() {
        val old = open()
        old.onAvailable(a)
        old.onCapabilitiesChanged(a, validated)
        step()
        assertTrue(online)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowLooper.idleMainLooper()
        assertTrue(manager.networkCallbacks.isEmpty())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        val fresh = manager.networkCallbacks.single()
        assertNotSame(old, fresh)
        fresh.onAvailable(b)
        fresh.onCapabilitiesChanged(b, unvalidated)
        old.onCapabilitiesChanged(a, validated)
        step()
        assertFalse(online)
        onlineLayer.value = false
        step()
        assertTrue(manager.networkCallbacks.isEmpty())
    }

    @Test fun roamingCannotReplaceValidatedConnectionWithAnOldNetworksState() {
        val observer = open()
        observer.onAvailable(a)
        observer.onCapabilitiesChanged(a, unvalidated)
        observer.onAvailable(b)
        observer.onCapabilitiesChanged(b, validated)
        observer.onCapabilitiesChanged(a, unvalidated)
        step()
        assertTrue(online)
        observer.onLost(a)
        step()
        assertTrue(online)
        observer.onLost(b)
        step()
        assertFalse(online)
    }

    @Test fun onlySchemeWithoutAFileNeedsNetworkObservation() {
        val mode = mutableStateOf(BaseMap.SCHEME)
        val local = mutableStateOf(true)
        var trackOnly = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val value = mapNeedsTrackOnly(app, mode.value, local.value)
            SideEffect { trackOnly = value }
        }
        step()
        assertTrue(manager.networkCallbacks.isEmpty())
        assertFalse(trackOnly)
        local.value = false
        step()
        val observer = manager.networkCallbacks.single()
        observer.onAvailable(a)
        observer.onCapabilitiesChanged(a, unvalidated)
        step()
        assertTrue(trackOnly)
        observer.onCapabilitiesChanged(a, validated)
        step()
        assertFalse(trackOnly)
        observer.onLost(a)
        step()
        assertTrue(trackOnly)
        for (layer in listOf(BaseMap.SATELLITE, BaseMap.HYBRID)) {
            mode.value = layer
            step()
            assertTrue(manager.networkCallbacks.isEmpty())
            assertFalse(trackOnly)
        }
    }

    @Test fun walkingWithoutSignalThenReturningToCoverageAndToLocalLayers() {
        val observer = open()
        observer.onAvailable(a)
        observer.onCapabilitiesChanged(a, unvalidated)
        step()
        assertFalse(online)
        observer.onCapabilitiesChanged(a, validated)
        step()
        assertTrue(online)
        onlineLayer.value = false
        step()
        assertTrue(manager.networkCallbacks.isEmpty())
        onlineLayer.value = true
        step()
        assertNotSame(observer, manager.networkCallbacks.single())
    }
}
