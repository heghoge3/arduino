package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherStorageTest {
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
    }

    @Test fun brokenPayloadCannotCrashWeatherUpdatesAtStartupOrEraseUnrelatedKeys() {
        prefs.edit().putLong("json", 42L).putString("other", "safe").commit()
        assertNull(WeatherUpdates(app).forecast.value)
        assertEquals(42L, prefs.getLong("json", 0))
        assertEquals("safe", prefs.getString("other", null))
    }

    @Test fun brokenMetadataKeepsTheOfflineDaysButDoesNotInventFreshness() {
        prefs.edit().putString("json", body()).putInt("at", 42).putLong("place", 96)
            .putString("location_at", "invalid").putBoolean("forecast_location", false).commit()
        val cached = requireNotNull(Weather.cached(app))
        assertEquals(4, cached.days.size)
        assertEquals(0L, cached.fetchedMs)
        assertNull(cached.place)
        assertNull(cached.locationMs)
        assertNull(cached.locationKey)
    }
}
