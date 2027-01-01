package com.vabugeode.app.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationManager.GPS_PROVIDER
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.vabugeode.app.data.phoneMarkFix
import com.vabugeode.app.ui.screens.PhoneMarkAction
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
@Suppress("DEPRECATION")
class PhoneMarkLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val system get() = shadowOf(app.getSystemService(LocationManager::class.java))
    private val visible = mutableStateOf(true)
    private var saves = 0
    private var starts = 0

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(80)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun open() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        system.setLocationEnabled(true)
        system.setProviderEnabled(GPS_PROVIDER, true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                if (visible.value) PhoneMarkAction(
                    "Точка", save = { _, _, _ -> saves++; true }, locate = { starts++; phoneMarkFix(app) },
                )
            }
        }
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    private fun start() {
        compose.onNodeWithText("Взять GPS телефона").performClick()
        step()
        assertEquals(1, system.getLocationUpdateListeners(GPS_PROVIDER).size)
    }

    private fun point() = Location(GPS_PROVIDER).apply {
        latitude = 51.5
        longitude = 0.1
        accuracy = 12f
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        time = System.currentTimeMillis()
    }

    @Test fun stoppingWithNoMoreComposeFramesImmediatelyRemovesGpsAndDropsALateFix() {
        open()
        start()
        val stale = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowLooper.idleMainLooper()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        stale.onLocationChanged(point())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        compose.onNodeWithText("Сохранить на телефоне").assertDoesNotExist()
        assertEquals(0, saves)
        start()
    }

    @Test fun stoppingClearsThePendingConfirmationEvenOnImmediateResume() {
        open()
        start()
        system.getLocationUpdateListeners(GPS_PROVIDER).single().onLocationChanged(point())
        step()
        compose.onNodeWithText("Сохранить на телефоне").assertExists()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        compose.onNodeWithText("Сохранить на телефоне").assertDoesNotExist()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        assertEquals(0, saves)
    }

    @Test fun temporaryPauseDetachesWithoutFramesAndRechecksPrecisionOnResume() {
        open()
        start()
        val stale = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        ShadowLooper.idleMainLooper()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        val fresh = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        assertNotSame(stale, fresh)
        stale.onLocationChanged(point())
        step()
        compose.onNodeWithText("Сохранить на телефоне").assertDoesNotExist()
        assertSame(fresh, system.getLocationUpdateListeners(GPS_PROVIDER).single())
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        ShadowLooper.idleMainLooper()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        compose.onNodeWithText("Взять GPS телефона").assertExists()
        assertEquals(0, saves)
    }

    @Test fun onePermissionResultBeforeResumeStartsExactlyOneLocationRequest() {
        open()
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        compose.onNodeWithText("Взять GPS телефона").performClick()
        step()
        val activity = compose.activity
        val permission = shadowOf(activity).lastRequestedPermission
        assertEquals(0, starts)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        activity.onRequestPermissionsResult(
            permission.requestCode, permission.requestedPermissions,
            IntArray(permission.requestedPermissions.size) { PackageManager.PERMISSION_GRANTED },
        )
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        step()
        assertEquals(1, starts)
        assertEquals(1, system.getLocationUpdateListeners(GPS_PROVIDER).size)
    }

    @Test fun cancellationAndLeavingThePaneAllowAnExplicitNewRequest() {
        open()
        start()
        compose.onNodeWithText("Поиск GPS · отменить").performClick()
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        start()
        visible.value = false
        step()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        visible.value = true
        step()
        start()
        system.getLocationUpdateListeners(GPS_PROVIDER).single().onLocationChanged(point())
        step()
        compose.onNodeWithText("Сохранить на телефоне").performClick()
        step()
        assertEquals(1, saves)
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }
}
