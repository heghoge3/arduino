package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager
import android.location.LocationManager.NETWORK_PROVIDER
import android.os.SystemClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("DEPRECATION")
class WeatherPermissionTest {
    private val app = RuntimeEnvironment.getApplication()
    private val system = shadowOf(app.getSystemService(LocationManager::class.java))
    private fun downgrade() = shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION)
    private fun fix() = Location(NETWORK_PROVIDER).apply {
        latitude = 59.934
        longitude = 30.335
        accuracy = 12f
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        time = System.currentTimeMillis()
    }

    @Before fun prepare() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        system.setLocationEnabled(true)
        system.setProviderEnabled(NETWORK_PROVIDER, true)
        SystemClock.sleep(1000)
        system.setLastKnownLocation(NETWORK_PROVIDER, fix())
    }

    @Test fun cachedPreciseFixIsNotSentAfterDowngradeAndNewApproximateFixStillWorks() = runBlocking {
        val precise = requireNotNull(PhoneLocation.weatherFix(app, false))
        downgrade()
        var opens = 0
        val open: (URL) -> HttpURLConnection = { url ->
            opens++
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getInputStream() = "".byteInputStream()
            }
        }
        assertNull(Weather.refresh(app, precise, open))
        assertEquals(0, opens)
        val approximate = requireNotNull(PhoneLocation.weatherFix(app, false))
        assertNull(Weather.refresh(app, approximate, open))
        assertEquals(1, opens)
    }

    @Test fun permissionIsCheckedAgainBeforeTheFirstByte() = runBlocking {
        val precise = requireNotNull(PhoneLocation.weatherFix(app, false))
        var reads = 0
        var closes = 0
        Weather.refresh(app, precise) { url ->
            downgrade()
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() { closes++ }
                override fun usingProxy() = false
                override fun getInputStream() = "".byteInputStream().also { reads++ }
            }
        }
        assertEquals(0, reads)
        assertEquals(1, closes)
    }

    @Test fun networkCallbackCarriesThePermissionOfTheOriginalRequest() = runTest {
        val request = async(start = CoroutineStart.UNDISPATCHED) { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        system.getLocationUpdateListeners(NETWORK_PROVIDER).single().onLocationChanged(fix())
        val precise = requireNotNull(request.await())
        assertTrue(precise.stillPermitted(app))
        downgrade()
        assertFalse(precise.stillPermitted(app))
        val retry = async(start = CoroutineStart.UNDISPATCHED) { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        system.getLocationUpdateListeners(NETWORK_PROVIDER).single().onLocationChanged(fix())
        assertTrue(requireNotNull(retry.await()).stillPermitted(app))
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }

    @Test fun downgradeBeforeTheCallbackDropsTheOldFixAndUnregisters() = runTest {
        val request = async(start = CoroutineStart.UNDISPATCHED) { PhoneLocation.networkFix(app, emptyList(), 5000f) }
        downgrade()
        system.getLocationUpdateListeners(NETWORK_PROVIDER).single().onLocationChanged(fix())
        assertNull(request.await())
        assertTrue(system.requestLocationUpdateListeners.isEmpty())
    }
}
