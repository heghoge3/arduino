package com.vabugeode.app.data

import android.content.Context
import com.vabugeode.app.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.util.Locale

/**
 * Прогноз на сегодня и завтра для места телефона — Open-Meteo (бесплатно, без ключа).
 * В походе интернета может не быть: последний прогноз хранится и показывается с временем загрузки.
 */
object Weather {
    data class Day(val date: String, val code: Int, val tMin: Double, val tMax: Double, val precipProb: Int, val windMaxMs: Double)
    data class Current(val timeMs: Long, val code: Int, val windMs: Double, val cloudPercent: Int)
    data class Forecast(
        val fetchedMs: Long,
        val days: List<Day>,
        val place: String?,
        val zone: ZoneId = ZoneId.systemDefault(),
        val current: Current? = null,
        // Time of the phone fix, distinct from the server observation and download.
        val locationMs: Long? = null,
    ) {
        fun hasRecentLocation(now: Long): Boolean =
            locationMs != null && now - locationMs in 0L..60 * 60_000L
    }

    private const val PREFS = "weather"
    private val coordinateLabel = Regex("""[+-]?\d+(?:[.,]\d+)?\s*[,;]\s*[+-]?\d+(?:[.,]\d+)?""")

    private fun readablePlace(place: String?): String? =
        place?.trim()?.takeIf { it.isNotEmpty() && !coordinateLabel.matches(it) }

    fun cached(ctx: Context): Forecast? {
        val p = ctx.getSharedPreferences(PREFS, 0)
        val json = p.getString("json", null) ?: return null
        return runCatching {
            parse(json, p.getLong("at", 0), readablePlace(p.getString("place", null)))
                .copy(locationMs = p.getLong("location_at", 0).takeIf { it > 0 })
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun placeName(ctx: Context, lat: Double, lon: Double): String? {
        val addresses = runCatching {
            android.location.Geocoder(ctx, Locale("ru")).getFromLocation(lat, lon, 3)
        }.getOrNull().orEmpty()
        return sequenceOf(
            addresses.asSequence().map { it.locality },
            addresses.asSequence().map { it.subLocality },
            addresses.asSequence().map { it.subAdminArea },
            addresses.asSequence().map { it.adminArea },
        ).flatten().mapNotNull(::readablePlace).firstOrNull()
    }

    suspend fun refresh(ctx: Context, fix: PhoneLocation.Fix): Forecast? {
        val locationMs = System.currentTimeMillis() - fix.ageMs
        return download(ctx, fix.lat, fix.lon, locationMs)
    }

    private suspend fun download(ctx: Context, lat: Double, lon: Double, locationMs: Long): Forecast? = withContext(Dispatchers.IO) {
        val location = String.format(Locale.US, "latitude=%.3f&longitude=%.3f", lat, lon)
        val url = "https://api.open-meteo.com/v1/forecast?$location" +
            "&current=weather_code,wind_speed_10m,cloud_cover" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max" +
            "&wind_speed_unit=ms&timezone=auto&forecast_days=2"
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val now = System.currentTimeMillis()
            val prefs = ctx.getSharedPreferences(PREFS, 0)
            val place = placeName(ctx, lat, lon) ?: readablePlace(prefs.getString("place", null))
                .takeIf { prefs.getString("forecast_location", null) == location }
            val f = parse(body, now, place).copy(locationMs = locationMs)
            prefs.edit().putString("json", body).putLong("at", now)
                .putLong("location_at", locationMs).putString("place", place).putString("forecast_location", location).apply()
            AppLog.d("WEATHER", "прогноз обновлён")
            f
        } catch (e: Exception) {
            // Нет интернета — остаётся прошлый прогноз
            AppLog.d("WEATHER", "прогноз не обновился: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun parse(json: String, at: Long, place: String?): Forecast {
        val jsonBody = JSONObject(json)
        val d = jsonBody.getJSONObject("daily")
        val zone = runCatching { ZoneId.of(jsonBody.getString("timezone")) }.getOrElse { ZoneId.systemDefault() }
        val current = jsonBody.optJSONObject("current")?.let { c ->
            runCatching {
                val time = java.time.LocalDateTime.parse(c.getString("time")).atZone(zone).toInstant().toEpochMilli()
                Current(time, c.optInt("weather_code", -1),
                    c.optDouble("wind_speed_10m").takeIf { it.isFinite() && it >= 0 } ?: 0.0,
                    c.optInt("cloud_cover").coerceIn(0, 100))
            }.getOrNull()
        }
        fun arr(k: String): JSONArray = d.getJSONArray(k)
        val n = arr("time").length()
        return Forecast(at, (0 until n).map { i ->
            Day(
                date = arr("time").getString(i),
                code = arr("weather_code").optInt(i),
                tMin = arr("temperature_2m_min").optDouble(i),
                tMax = arr("temperature_2m_max").optDouble(i),
                precipProb = arr("precipitation_probability_max").optInt(i),
                windMaxMs = arr("wind_speed_10m_max").optDouble(i),
            )
        }, place, zone, current)
    }

    /** Коды погоды WMO → коротко по-русски */
    fun describe(code: Int): String = when (code) {
        0 -> "ясно"
        1 -> "почти ясно"
        2 -> "переменная облачность"
        3 -> "пасмурно"
        45, 48 -> "туман"
        51, 53, 55, 56, 57 -> "морось"
        61, 63, 80, 81 -> "дождь"
        65, 82 -> "ливень"
        66, 67 -> "ледяной дождь"
        71, 73, 77, 85 -> "снег"
        75, 86 -> "сильный снег"
        95, 96, 99 -> "гроза"
        else -> "—"
    }
}
