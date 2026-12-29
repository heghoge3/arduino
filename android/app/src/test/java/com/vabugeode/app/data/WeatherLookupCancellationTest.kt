package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.location.Address
import android.location.Geocoder
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

// Keep the real synchronous Android method and its wait. Stand in only for
// the underlying service, whose first callback arrives after the pane closes.
@Implements(Geocoder::class)
class DeferredPlaceService {
    @Implementation
    fun getFromLocation(lat: Double, lon: Double, count: Int, callback: Geocoder.GeocodeListener) {
        if (calls.incrementAndGet() == 1) {
            first = callback
            requested.countDown()
        } else callback.onGeocode(listOf(address("Второй город")))
    }
    companion object {
        val calls = AtomicInteger()
        lateinit var requested: CountDownLatch
        @Volatile var first: Geocoder.GeocodeListener? = null
        fun address(name: String) = Address(Locale("ru")).apply { locality = name }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [DeferredPlaceService::class])
class WeatherLookupCancellationTest {
    @Test fun leavingWhileNamingThePlaceReleasesTheNextUpdateBeforeTheCallback() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        val cache = app.getSharedPreferences("weather", 0)
        cache.edit().clear().putString("json", "previous").commit()
        val days = (0L..3L).joinToString(",") { "\"" + LocalDate.now().plusDays(it) + "\"" }
        val body = """{"daily":{"time":[$days],"weather_code":[3,61,2,0],
            "temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],
            "precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}"""
        val updates = WeatherUpdates(app, lastFix = { PhoneLocation.Fix(59.934, 30.335, 100) }, download = { fix ->
            Weather.refresh(app, fix) { url: URL ->
                object : HttpURLConnection(url) {
                    override fun disconnect() = Unit
                    override fun connect() = Unit
                    override fun usingProxy() = false
                    override fun getInputStream() = body.byteInputStream()
                }
            }
        })
        DeferredPlaceService.calls.set(0)
        DeferredPlaceService.requested = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val first = async(Dispatchers.IO) { updates.refresh() }
        first.invokeOnCompletion { finished.countDown() }
        try {
            assertTrue("Service was not requested", DeferredPlaceService.requested.await(5, SECONDS))
            first.cancel()
            val released = finished.await(2, SECONDS)
            assertTrue("A cancelled visit still holds the update lock", released)
            assertEquals(WeatherUpdates.State.IDLE, updates.state.value)
            assertEquals("previous", cache.getString("json", null))
            updates.refresh(manual = true)
            assertEquals("Второй город", updates.forecast.value?.place)
        } finally {
            DeferredPlaceService.first?.onGeocode(listOf(DeferredPlaceService.address("Старое название")))
            DeferredPlaceService.first = null
            first.cancel()
            first.join()
        }
        assertTrue(first.isCancelled)
        assertEquals(2, DeferredPlaceService.calls.get())
        assertEquals("Второй город", Weather.cached(app)?.place)
    }
}
