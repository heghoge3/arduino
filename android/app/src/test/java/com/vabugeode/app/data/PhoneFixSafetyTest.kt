package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager
import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import android.os.SystemClock
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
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
class PhoneFixSafetyTest {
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

    @Test fun aCachedFixRespectsItsOriginalPermissionUntilTheLastMoment() {
        system.setLastKnownLocation(NETWORK_PROVIDER, fix(meters = 45f))
        val precise = requireNotNull(PhoneLocation.last(app))
        assertTrue(precise.stillPermitted(app))
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION)
        assertFalse(precise.stillPermitted(app))
        val approximate = requireNotNull(PhoneLocation.last(app))
        assertTrue(approximate.stillPermitted(app))
        shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION)
        assertFalse(approximate.stillPermitted(app))
    }

    @Test fun neverRoundDownAcrossTheFirmwareEvidenceLimit() {
        for ((reported, expected) in listOf(100f to 100, 100.01f to 101, 100.4f to 101, 100.99f to 101)) {
            system.setLastKnownLocation(NETWORK_PROVIDER, fix(meters = reported))
            val pos = requireNotNull(PhoneLocation.last(app, maxAgeMs = 30_000, maxAccuracyM = 1000f))
            assertEquals(1, pos.provider)
            val evidence = Cmd.PhoneEvidence(pos.lat, pos.lon, pos.accuracyM, pos.ageMs, pos.provider)
            assertEquals(expected, (Codec.decodeCmd(Codec.encode(evidence)) as Cmd.PhoneEvidence).accuracyM)
        }
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun simulatedOrRelabelledFixIsNotIndependentNetworkEvidence() {
        val satellite = GPS_PROVIDER to fix(GPS_PROVIDER)
        for (invalid in listOf(fix().apply { isMock = true }, fix(GPS_PROVIDER), fix("fused"))) {
            assertEquals(satellite, PhoneLocation.selectCached(
                listOf(NETWORK_PROVIDER to invalid, satellite), emptyList(), 30_000, 1000f))
        }
        assertNull(PhoneLocation.selectCached(
            listOf(GPS_PROVIDER to fix(GPS_PROVIDER).apply { isMock = true }), emptyList(), 30_000, 1000f))
    }

    @Test fun coarseNetworkDoesNotTriggerMeasurementWhenGoodGpsCacheExists() = runTest {
        system.setLastKnownLocation(NETWORK_PROVIDER, fix(meters = 1100f))
        system.setLastKnownLocation(GPS_PROVIDER, fix(GPS_PROVIDER, 10f))
        val request = async { PhoneLocation.refresh(app, emptyList()) }
        runCurrent()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        assertEquals(2, request.await()?.provider)
    }

    @Test fun refusedOrDisabledProviderNeverStartsMeasurement() = runTest {
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        assertNull(PhoneLocation.networkFix(app, emptyList(), 5000f))
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        system.setProviderEnabled(NETWORK_PROVIDER, false)
        assertNull(PhoneLocation.networkFix(app, emptyList(), 5000f))
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun disabledNetworkEndsTheOneShotAndReleasesItImmediately() = runTest {
        val request = async { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(NETWORK_PROVIDER).single()
        listener.onProviderDisabled(NETWORK_PROVIDER)
        runCurrent()
        assertTrue(request.isCompleted)
        assertNull(request.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        listener.onLocationChanged(fix())
        assertNull(request.await())
    }

    @Test fun newlyRevokedPermissionRejectsALateCallback() = runTest {
        val request = async { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(NETWORK_PROVIDER).single()
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        listener.onLocationChanged(fix())
        runCurrent()
        assertNull(request.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun cancelTimeoutAndSuccessAlwaysReleaseTheNetworkListener() = runTest {
        val cancelled = async { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        runCurrent()
        assertEquals(1, system.getLocationUpdateListeners(NETWORK_PROVIDER).size)
        cancelled.cancelAndJoin()
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        val expired = async { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        advanceTimeBy(10_001)
        assertNull(expired.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
        val success = async { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        runCurrent()
        val listener = system.getLocationUpdateListeners(NETWORK_PROVIDER).single()
        listener.onLocationChanged(fix(meters = 100.4f))
        listener.onLocationChanged(fix(meters = 4f))
        runCurrent()
        assertEquals(101, success.await()?.accuracyM)
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }
}
