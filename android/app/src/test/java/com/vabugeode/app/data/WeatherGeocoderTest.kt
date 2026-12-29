package com.vabugeode.app.data

import android.location.Address
import android.location.Geocoder
import kotlinx.coroutines.runBlocking
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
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
import java.time.LocalDate

@Implements(Geocoder::class)
class CountingGeocoder {
    @Implementation
    fun getFromLocation(lat: Double, lon: Double, count: Int): List<Address> {
        calls.incrementAndGet()
        return listOf(Address(Locale("ru")).apply { locality = name })
    }

    companion object {
        val calls = AtomicInteger()
        var name: String? = null
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [CountingGeocoder::class])
class WeatherGeocoderTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("weather", 0)

    private fun body(): String {
        val dates = (0L..3L).joinToString(",") { "\"" + LocalDate.now().plusDays(it) + "\"" }
        return """{"daily":{"time":[$dates],"weather_code":[3,61,2,0],
            "temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],
            "precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}"""
    }

    @Before fun setup() {
        prefs.edit().clear().commit()
        CountingGeocoder.calls.set(0)
        CountingGeocoder.name = null
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    @Test fun malformedPlaceDoesNotBlockAValidReplacement() = runBlocking {
        prefs.edit().putBoolean("place", true).putInt("forecast_location", 42).commit()
        val json = body()
        val response = object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getInputStream() = json.byteInputStream()
        }
        val fresh = Weather.refresh(app, PhoneLocation.Fix(59.934, 30.335, 100)) { response }
        assertNotNull(fresh)
        assertEquals(fresh, Weather.cached(app))
    }
    private val city = PhoneLocation.Fix(59.934, 30.335, 100)

    private suspend fun refresh(fix: PhoneLocation.Fix = city): Weather.Forecast {
        val json = body()
        return requireNotNull(Weather.refresh(app, fix) { url ->
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getInputStream() = json.byteInputStream()
            }
        })
    }

    @Test fun sameRoundedLocationNeedsOnlyOneLookupAndChangingAreaGetsANewName() = runBlocking {
        CountingGeocoder.name = "Петербург"
        repeat(24) {
            assertEquals("Петербург", refresh(city.copy(lat = city.lat - it * .0001)).place)
        }
        assertEquals(1, CountingGeocoder.calls.get())
        CountingGeocoder.name = "Москва"
        assertEquals("Москва", refresh(PhoneLocation.Fix(55.76, 37.61, 100)).place)
        assertEquals(2, CountingGeocoder.calls.get())
        CountingGeocoder.name = null
        assertNull(refresh().place)
        assertEquals(3, CountingGeocoder.calls.get())
    }

    @Test fun ageClockChangesAndCoordinateStringsDoNotCreatePermanentLabels() = runBlocking {
        CountingGeocoder.name = "Город"
        assertEquals("Город", refresh().place)
        val now = System.currentTimeMillis()
        prefs.edit().putLong("place_at", now - 86_400_000L).commit()
        CountingGeocoder.name = null
        assertEquals("Город", refresh().place)
        CountingGeocoder.name = "Посёлок"
        assertEquals("Посёлок", refresh().place)
        prefs.edit().putLong("place_at", now + 86_400_000L).commit()
        CountingGeocoder.name = "Деревня"
        assertEquals("Деревня", refresh().place)
        prefs.edit().putString("place", "59.93, 30.34").commit()
        CountingGeocoder.name = "Район"
        assertEquals("Район", refresh().place)
        assertEquals(5, CountingGeocoder.calls.get())
    }
}
