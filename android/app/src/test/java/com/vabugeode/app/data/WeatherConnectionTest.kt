package com.vabugeode.app.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherConnectionTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cache get() = app.getSharedPreferences("weather", 0)
    private val fix = PhoneLocation.Fix(59.934, 30.335, 100)

    private class Connection(val read: () -> String) : HttpURLConnection(URL("https://example.invalid")) {
        val disconnects = AtomicInteger()
        val closed = CountDownLatch(1)
        override fun disconnect() {
            disconnects.incrementAndGet()
            closed.countDown()
        }
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun getInputStream(): InputStream = read().byteInputStream()
    }

    private fun body(): String {
        val days = (0L..3L).joinToString(",") { "\"" + LocalDate.now().plusDays(it) + "\"" }
        return """{"daily":{"time":[$days],"weather_code":[3,61,2,0],
            "temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],
            "precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}"""
    }

    @Before fun setup() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        cache.edit().clear().putString("json", "previous").commit()
    }

    @Test fun cancellingWhileWaitingForHeadersDisconnectsBeforeReadTimeout() = runBlocking {
        val waiting = CountDownLatch(1)
        lateinit var connection: Connection
        connection = Connection {
            waiting.countDown()
            connection.closed.await(5, SECONDS)
            throw IOException("closed")
        }
        val refresh = async(Dispatchers.IO) { Weather.refresh(app, fix) { connection } }
        try {
            assertTrue(waiting.await(5, SECONDS))
            refresh.cancel()
            assertTrue(connection.closed.await(1, SECONDS))
        } finally {
            connection.closed.countDown()
            refresh.join()
        }
        assertTrue(refresh.isCancelled)
        assertEquals(1, connection.disconnects.get())
        assertEquals("previous", cache.getString("json", null))
    }

    @Test fun deniedLocationCannotStartARequestEvenWithAPreviouslyValidFix() = runBlocking {
        shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        val opens = AtomicInteger()
        assertNull(Weather.refresh(app, fix) {
            opens.incrementAndGet()
            Connection { body() }
        })
        assertEquals(0, opens.get())
        assertEquals("previous", cache.getString("json", null))
    }

    @Test fun revokingPermissionDuringDownloadDoesNotReplaceSavedWeather() = runBlocking {
        val connection = Connection {
            shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
            body()
        }
        assertNull(Weather.refresh(app, fix) { connection })
        assertEquals(1, connection.disconnects.get())
        assertEquals("previous", cache.getString("json", null))
    }

    @Test fun failedAndSuccessfulDownloadsBothDisconnectOnceAndOnlySuccessReplacesCache() = runBlocking {
        val broken = Connection { throw IOException("offline") }
        assertNull(Weather.refresh(app, fix) { broken })
        assertEquals(1, broken.disconnects.get())
        assertEquals("previous", cache.getString("json", null))
        val response = body()
        val valid = Connection { response }
        val updated = Weather.refresh(app, fix) { valid }
        assertNotNull(updated)
        assertEquals(1, valid.disconnects.get())
        assertEquals(8_000, valid.connectTimeout)
        assertEquals(8_000, valid.readTimeout)
        assertEquals(response, cache.getString("json", null))
    }
}
