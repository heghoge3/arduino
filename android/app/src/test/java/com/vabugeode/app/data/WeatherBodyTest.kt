package com.vabugeode.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherBodyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("weather", 0)
    private val fix = PhoneLocation.Fix(59.934, 30.335, 100)

    private class Body(val bytes: ByteArray, val announced: Long = -1) :
        HttpURLConnection(URL("https://example.invalid")) {
        var opens = 0
        var closes = 0
        var disconnects = 0
        val stream = object : ByteArrayInputStream(bytes) {
            override fun close() { closes++; super.close() }
        }
        override fun connect() = Unit
        override fun disconnect() { disconnects++ }
        override fun usingProxy() = false
        override fun getContentLengthLong() = announced
        override fun getInputStream() = stream.also { opens++ }
    }

    private fun json(): String {
        val dates = (0L..3L).joinToString(",") { "\"" + LocalDate.now().plusDays(it) + "\"" }
        return """{"daily":{"time":[$dates],"weather_code":[3,61,2,0],
            "temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],
            "precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}"""
    }

    @Before fun setup() {
        prefs.edit().clear().putString("json", "old").commit()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    @Test fun unknownLengthStopsAtLimitEvenWhenAValidForecastIsFollowedByPadding() = runBlocking {
        val c = Body(json().padEnd(1_048_576).toByteArray())
        val result = Weather.refresh(app, fix) { c }
        assertEquals(65_537, c.bytes.size - c.stream.available())
        assertNull(result)
        assertEquals(1, c.closes)
        assertEquals(1, c.disconnects)
        assertEquals("old", prefs.getString("json", null))
    }

    @Test fun excessiveAnnouncedLengthDoesNotOpenTheBody() = runBlocking {
        val c = Body(json().toByteArray(), 1L shl 34)
        val result = Weather.refresh(app, fix) { c }
        assertEquals(0, c.opens)
        assertEquals(1, c.disconnects)
        assertNull(result)
        assertEquals("old", prefs.getString("json", null))
    }

    @Test fun malformedTextDoesNotReplaceTheCachedForecast() = runBlocking {
        val c = Body(json().toByteArray() + byteArrayOf(0xc0.toByte()))
        assertNull(Weather.refresh(app, fix) { c })
        assertEquals(1, c.closes)
        assertEquals(1, c.disconnects)
        assertEquals("old", prefs.getString("json", null))
    }

    @Test fun exactlyTheLimitStillWorksForChunkedReplies() = runBlocking {
        val expected = json().padEnd(65_536)
        val c = Body(expected.toByteArray())
        assertNotNull(Weather.refresh(app, fix) { c })
        assertEquals(1, c.closes)
        assertEquals(1, c.disconnects)
        assertEquals(expected, prefs.getString("json", null))
    }
}
