package com.vabugeode.app.data

import android.content.Context
import android.Manifest
import org.robolectric.Shadows.shadowOf
import com.vabugeode.app.ui.screens.recentObservation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherUpdatesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val city = PhoneLocation.Fix(59.934, 30.335, 100)
    private val other = PhoneLocation.Fix(55.75, 37.62, 800)
    private val forecast = Weather.Forecast(
        now, (0L..3L).map { Weather.Day(LocalDate.now().plusDays(it).toString(), 61, 2.0, 5.0, 40, 6.0) },
        "Санкт-Петербург", current = Weather.Current(now, 61, 4.0, 96), locationMs = now,
        locationKey = "latitude=59.934&longitude=30.335",
    )

    @Test fun fourLocalCalendarDaysSurviveMidnightAndOldCachesRemainReadable() {
        val time = Instant.parse("2026-12-31T22:00:00Z").toEpochMilli()
        val local = forecast.copy(zone = ZoneId.of("Europe/Moscow"))
        val start = local.today(time)
        assertEquals(LocalDate.of(2027, 1, 1), start)
        val days = listOf(3, -1, 0, 2, 1, 1, 4).map {
            forecast.days.first().copy(date = start.plusDays(it.toLong()).toString())
        }
        val full = local.copy(days = days)
        assertEquals((0L..3L).map(start::plusDays), full.upcoming(start).map { it.first })
        assertTrue(full.complete(time))
        val tomorrow = time + 86_400_000
        assertTrue(full.complete(tomorrow)) // The fixture also includes a fifth day.
        val four = full.copy(days = full.upcoming(start).map { it.second })
        assertFalse(four.complete(tomorrow))
        assertEquals(3, four.upcoming(four.today(tomorrow)).size)
        val short = local.copy(days = days.filter { it.date <= "2027-01-02" })
        assertEquals(2, short.upcoming(start).size)
        assertFalse(short.complete(time))
        assertTrue(Weather.requestUrl(forecast.locationKey!!).contains("forecast_days=4"))
    }

    @Test fun incompleteResponseCannotMasqueradeAsClearSkiesOrReplaceAValidCache() {
        val json = """{"daily":{"time":["2027-01-01"],"weather_code":[null],"temperature_2m_min":[-1],
            "temperature_2m_max":[1],"precipitation_probability_max":[null],"wind_speed_10m_max":[null]}}"""
        val parsed = Weather.parse(json, now, null)
        assertEquals(-1, parsed.days.single().code)
        assertEquals(-1, parsed.days.single().precipProb)
        assertFalse(parsed.complete(now))
        assertFalse(forecast.copy(days = forecast.days.map { it.copy(tMin = Double.NaN) }).complete(now))
    }

    @Test fun manualUpdateBypassesAgeAndMovingBySeveralKilometersRefreshesImmediately() = runTest {
        var position = city
        val calls = mutableListOf<PhoneLocation.Fix>()
        val updates = WeatherUpdates(context, lastFix = { position }, download = {
            calls += it
            if (it == other) forecast.copy(place = "Москва", locationKey = "latitude=55.75&longitude=37.62") else forecast
        })
        updates.forecast.value = forecast
        updates.refresh()
        position = city.copy(lat = city.lat + .003)
        updates.refresh()
        assertTrue(calls.isEmpty())
        updates.refresh(manual = true)
        position = other
        updates.refresh()
        updates.refresh()
        assertEquals(listOf(city.copy(lat = city.lat + .003), other), calls)
        assertEquals("Москва", updates.forecast.value?.place)
        assertEquals(WeatherUpdates.State.IDLE, updates.state.value)
    }

    @Test fun offlineMoveKeepsTheCityAndDaysButDisablesGlassEvenAfterRestart() = runTest {
        val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val json = """{"daily":{"time":["${LocalDate.now()}"],"weather_code":[61],"temperature_2m_min":[2],
            "temperature_2m_max":[5],"precipitation_probability_max":[40],"wind_speed_10m_max":[6]}}"""
        prefs.edit().putString("json", json).putString("place", forecast.place).putLong("at", now)
            .putLong("location_at", now).putString("forecast_location", forecast.locationKey).commit()
        var calls = 0
        val updates = WeatherUpdates(context, lastFix = { other }, download = { calls++; null })
        updates.forecast.value = forecast
        assertNotNull(forecast.recentObservation(now))
        updates.refresh()
        updates.refresh()
        assertEquals(1, calls)
        assertEquals(WeatherUpdates.State.FAILED, updates.state.value)
        assertEquals(forecast.days, updates.forecast.value!!.days)
        assertNull(updates.forecast.value!!.recentObservation(now))
        val cached = Weather.cached(context)!!
        assertEquals(forecast.place, cached.place)
        assertFalse(cached.hasRecentLocation(now))
        updates.refresh(manual = true)
        assertEquals(2, calls)
    }

    @Test fun noFixNeverDownloadsAgainstStaleCoordinatesAndExplicitRetryWorks() = runTest {
        var attempts = 0
        val updates = WeatherUpdates(context, lastFix = { null }, locate = {
            if (++attempts > 1) city else null
        }, download = { assertEquals(city, it); forecast })
        updates.forecast.value = forecast.copy(fetchedMs = now - 3_600_000L)
        updates.refresh()
        updates.refresh()
        assertEquals(1, attempts)
        assertEquals(WeatherUpdates.State.NO_LOCATION, updates.state.value)
        updates.refresh(manual = true)
        assertEquals(WeatherUpdates.State.IDLE, updates.state.value)
        assertEquals(2, attempts)
        assertEquals(forecast, updates.forecast.value)
    }

    @Test fun automaticAndManualRequestsCannotRaceAndTheOldAreaIsInvalidatedImmediately() = runTest {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val updates = WeatherUpdates(context, lastFix = { other }, download = {
            requests++
            gate.await()
            forecast.copy(place = "Москва")
        })
        updates.forecast.value = forecast
        val task = launch(start = CoroutineStart.UNDISPATCHED) { updates.refresh() }
        assertEquals(WeatherUpdates.State.UPDATING, updates.state.value)
        assertNull(updates.forecast.value!!.recentObservation(now))
        updates.refresh(manual = true)
        assertEquals(1, requests)
        gate.complete(Unit)
        task.join()
        assertEquals("Москва", updates.forecast.value?.place)
    }

    @Test fun leavingWhileLocatingDoesNotBlockTheNextVisitForFiveMinutes() = runTest {
        var requests = 0
        var waiting = 0
        var downloads = 0
        val gate = CompletableDeferred<Unit>()
        val updates = WeatherUpdates(context, lastFix = { null }, locate = {
            waiting++
            try {
                if (++requests == 1) gate.await()
                city
            } finally { waiting-- }
        }, download = { downloads++; forecast })
        val first = launch(start = CoroutineStart.UNDISPATCHED) { updates.refresh() }
        assertEquals(1, waiting)
        first.cancel()
        first.join()
        assertEquals(0, waiting)
        assertEquals(WeatherUpdates.State.IDLE, updates.state.value)
        assertEquals(0, downloads)
        updates.refresh()
        assertEquals(2, requests)
        assertEquals(1, downloads)
        assertEquals(forecast, updates.forecast.value)
        updates.refresh()
        assertEquals(2, requests)
    }

    @Test fun cancellationDuringDownloadAllowsAnAutomaticRetryAndKeepsCachedDays() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val updates = WeatherUpdates(context, lastFix = { null }, locate = { city }, download = {
            if (++calls == 1) gate.await()
            forecast
        })
        val old = forecast.copy(fetchedMs = now - 3_600_000L)
        updates.forecast.value = old
        val first = launch(start = CoroutineStart.UNDISPATCHED) { updates.refresh() }
        first.cancel()
        first.join()
        assertEquals(WeatherUpdates.State.IDLE, updates.state.value)
        assertEquals(old, updates.forecast.value)
        updates.refresh()
        assertEquals(2, calls)
        assertEquals(forecast, updates.forecast.value)
    }

    @Test fun briefVisitsDoNotStartTheProviderAndPermissionIsCheckedAgain() = runTest {
        val app = shadowOf(context)
        val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
        val precise = Manifest.permission.ACCESS_FINE_LOCATION
        app.grantPermissions(coarse)
        var requests = 0
        val updates = WeatherUpdates(context, lastFix = { null }, locate = {
            requests++
            city
        }, download = { forecast })
        repeat(30) {
            val visit = launch(start = CoroutineStart.UNDISPATCHED) { updates.refreshVisible() }
            kotlinx.coroutines.delay(200)
            visit.cancel()
            visit.join()
        }
        assertEquals(0, requests)
        val revoked = launch(start = CoroutineStart.UNDISPATCHED) { updates.refreshVisible() }
        app.denyPermissions(coarse, precise)
        revoked.join()
        assertEquals(0, requests)
        app.grantPermissions(coarse)
        updates.refreshVisible()
        assertEquals(1, requests)
        updates.refresh(manual = true)
        assertEquals(2, requests)
    }
}
