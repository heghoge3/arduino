package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import com.vabugeode.app.ui.screens.recentObservation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherReturnTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("weather", 0)
    private val city = PhoneLocation.Fix(59.934, 30.335, 100, ageMs = 12_000)
    private val other = PhoneLocation.Fix(55.76, 37.61, 100)
    private val now = System.currentTimeMillis()
    private val fetched = now - 7 * 60_000
    private val key = "latitude=59.934&longitude=30.335"

    @Before fun seed() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        val time = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).withNano(0)
        val days = (0L..3L).joinToString(",") { "\"" + time.toLocalDate().plusDays(it) + "\"" }
        val body = """{"timezone":"UTC","current":{"time":"$time","weather_code":61,
            "wind_speed_10m":10,"cloud_cover":75},"daily":{"time":[$days],"weather_code":[3,61,2,0],
            "temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],
            "precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}"""
        prefs.edit().clear().putLong("at", fetched).putString("json", body)
            .putLong("location_at", fetched).putString("forecast_location", key).commit()
    }

    @Test fun goingOutAndReturningOfflineReusesTheFourDaysEvenAfterRestart() = runTest {
        var requests = 0
        var position = other
        fun pane() = WeatherUpdates(app, lastFix = { position }, download = { requests++; null })
        val original = requireNotNull(Weather.cached(app))
        val active = pane()
        assertNotNull(original.recentObservation(now))
        active.refresh()
        assertNull(active.forecast.value?.recentObservation(now))
        assertEquals(1, requests)
        val restarted = pane()
        assertNull(restarted.forecast.value?.recentObservation(now))
        position = city
        restarted.refresh()
        assertEquals(1, requests)
        assertEquals(WeatherUpdates.State.IDLE, restarted.state.value)
        val back = requireNotNull(restarted.forecast.value)
        assertNotNull(back.recentObservation(System.currentTimeMillis()))
        assertEquals(original, back.copy(locationMs = fetched))
        assertEquals(back, pane().forecast.value)
        assertTrue(requireNotNull(back.locationMs) in (now - 12_000)..(System.currentTimeMillis() - 12_000))
        restarted.refresh(manual = true)
        assertEquals(2, requests)
    }

    @Test fun anOldFixOrExpiredForecastCannotRefreshTheObservation() = runTest {
        for ((age, downloadAge) in listOf(301_000L to 1_000L, 10_000L to 1_800_000L, 10_000L to -300_000L)) {
            prefs.edit().remove("location_at").putLong("at", now - downloadAge).commit()
            val active = WeatherUpdates(app, lastFix = { city.copy(ageMs = age) }, download = { null })
            active.refresh()
            assertNull(active.forecast.value?.locationMs)
            assertFalse(prefs.contains("location_at"))
        }
    }

    @Test fun permissionLossOrAnotherCachedTownCannotBeOverridden() = runTest {
        Weather.markPreviousPlace(app)
        val active = WeatherUpdates(app, lastFix = { city }, download = { null })
        shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        active.refresh()
        assertNull(active.forecast.value?.locationMs)
        assertFalse(prefs.contains("location_at"))
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        prefs.edit().putString("forecast_location", "latitude=55.76&longitude=37.61").commit()
        val second = WeatherUpdates(app, lastFix = { city }, download = { null })
        second.forecast.value = active.forecast.value
        second.refresh()
        assertNull(second.forecast.value?.locationMs)
        assertFalse(prefs.contains("location_at"))
    }
}
