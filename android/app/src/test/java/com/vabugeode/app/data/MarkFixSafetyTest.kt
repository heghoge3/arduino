package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager
import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import android.os.SystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("DEPRECATION") // ShadowLocationManager exposes listener identities for cancellation checks.
class MarkFixSafetyTest {
    private val app = RuntimeEnvironment.getApplication()
    private val lm = app.getSystemService(LocationManager::class.java)
    private val system = shadowOf(lm)

    @Before fun prepare() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        system.setLocationEnabled(true)
        system.setProviderEnabled(NETWORK_PROVIDER, true)
        system.setProviderEnabled(GPS_PROVIDER, true)
        SystemClock.sleep(1000)
    }

    private fun fix(source: String = NETWORK_PROVIDER, meters: Float = 12f) = Location(source).apply {
        latitude = 51.5
        longitude = 0.0
        accuracy = meters
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        time = System.currentTimeMillis()
    }

    @Test fun lossOfPrecisePermissionBeforeGpsCallbackDiscardsTheCoordinate() = runTest {
        val request = async { phoneMarkFix(app) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION)
        listener.onLocationChanged(fix(GPS_PROVIDER))
        runCurrent()
        assertTrue(request.isCompleted)
        assertNull(request.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun manualGpsDoesNotRunWithOnlyApproximatePermissionOrAfterCancellation() = runTest {
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION)
        assertNull(phoneMarkFix(app))
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION)
        val request = async { phoneMarkFix(app) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        assertTrue(system.getLocationUpdateListeners(NETWORK_PROVIDER).isEmpty())
        request.cancelAndJoin()
        listener.onLocationChanged(fix(GPS_PROVIDER))
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun markGpsStopsOnDisableAndAtTheTimeoutLimit() = runTest {
        val disabled = async { phoneMarkFix(app) }
        runCurrent()
        system.getLocationUpdateListeners(GPS_PROVIDER).single().onProviderDisabled(GPS_PROVIDER)
        runCurrent()
        assertTrue(disabled.isCompleted)
        assertNull(disabled.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        val expired = async { phoneMarkFix(app) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        listener.onLocationChanged(fix(GPS_PROVIDER, 25.1f))
        advanceTimeBy(44_999)
        assertFalse(expired.isCompleted)
        advanceTimeBy(2)
        assertNull(expired.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun requestRejectsLocationAcquiredBeforeButtonAndAcceptsOnlyARealNewGpsFix() = runTest {
        val cached = fix(GPS_PROVIDER)
        SystemClock.sleep(1)
        val request = async { phoneMarkFix(app) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(GPS_PROVIDER).single()
        for (invalid in listOf(cached, fix(), fix(GPS_PROVIDER).apply { isMock = true }, fix(GPS_PROVIDER, 25.1f))) {
            listener.onLocationChanged(invalid)
            runCurrent()
            assertFalse(request.isCompleted)
        }
        val real = fix(GPS_PROVIDER, 25f)
        listener.onLocationChanged(real)
        runCurrent()
        real.latitude = 0.0
        assertEquals(51.5, requireNotNull(request.await()).latitude, 0.0)
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }
}
