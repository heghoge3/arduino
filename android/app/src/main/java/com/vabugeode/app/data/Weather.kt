package com.vabugeode.app.data

import android.content.Context
import com.vabugeode.app.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.round

/** Open-Meteo. Последний удачный прогноз доступен и без сети. */
object Weather {
    internal const val DAYS = 4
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
        internal val locationKey: String? = null,
    ) {
        fun hasRecentLocation(now: Long): Boolean =
            locationMs != null && now - locationMs in 0L..60 * 60_000L

        fun today(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        fun upcoming(today: LocalDate): List<Pair<LocalDate, Day>> = (0 until DAYS).mapNotNull { offset ->
            val date = today.plusDays(offset.toLong())
            days.firstOrNull { it.date == date.toString() }?.let { date to it }
        }

        // An older two-day cache is still readable. Only replace it with a full response.
        internal fun complete(now: Long): Boolean = upcoming(today(now)).let { rows ->
            rows.size == DAYS && rows.all { (_, day) ->
                day.tMin.isFinite() && day.tMax.isFinite() && day.tMin <= day.tMax && day.code >= 0
            }
        }

        internal fun sameArea(fix: PhoneLocation.Fix): Boolean {
            // Accept both the old 3-decimal and the new 2-decimal cache key.
            val key = locationKey ?: return false
            val lat = key.substringAfter("latitude=").substringBefore('&').toDoubleOrNull() ?: return false
            val lon = key.substringAfter("&longitude=").toDoubleOrNull() ?: return false
            return distanceM(lat, lon, fix.lat, fix.lon) <= maxOf(3000, fix.accuracyM)
        }
    }

    private const val PREFS = "weather"
    private val coordinateLabel = Regex("""[+-]?\d+(?:[.,]\d+)?\s*[,;]\s*[+-]?\d+(?:[.,]\d+)?""")

    private fun readablePlace(place: String?): String? =
        place?.trim()?.takeIf { it.isNotEmpty() && !coordinateLabel.matches(it) }

    fun cached(ctx: Context): Forecast? {
        // A bad optional preference must not hide otherwise usable offline days.
        val stored = ctx.getSharedPreferences(PREFS, 0).all
        val json = stored["json"] as? String ?: return null
        return runCatching {
            parse(json, stored["at"] as? Long ?: 0L, readablePlace(stored["place"] as? String))
                .copy(locationMs = (stored["location_at"] as? Long)?.takeIf { it > 0 },
                    locationKey = stored["forecast_location"] as? String)
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private suspend fun placeName(ctx: Context, lat: Double, lon: Double): String? {
        // Android can wait up to a minute for the service callback. Interrupt
        // that wait when the pane closes, so a new visit can refresh immediately.
        val addresses = try {
            runInterruptible {
                android.location.Geocoder(ctx, Locale("ru")).getFromLocation(lat, lon, 3)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }.orEmpty()
        return sequenceOf(
            addresses.asSequence().map { it.locality },
            addresses.asSequence().map { it.subLocality },
            addresses.asSequence().map { it.subAdminArea },
            addresses.asSequence().map { it.adminArea },
        ).flatten().mapNotNull(::readablePlace).firstOrNull()
    }

    /** A local fix can confirm the area. It cannot change when the forecast was downloaded. */
    internal fun confirmPlace(ctx: Context, previous: Forecast, fix: PhoneLocation.Fix, now: Long): Forecast? {
        if (fix.ageMs !in 0L until 5 * 60_000L || !fix.stillPermitted(ctx)) return null
        val prefs = ctx.getSharedPreferences(PREFS, 0)
        val stored = prefs.all
        if (stored["forecast_location"] != previous.locationKey || stored["at"] != previous.fetchedMs) return null
        val at = now - fix.ageMs
        prefs.edit().putLong("location_at", at).apply()
        return previous.copy(locationMs = at)
    }

    internal fun markPreviousPlace(ctx: Context) {
        // Do not let rain from the previous city reappear after an offline restart.
        ctx.getSharedPreferences(PREFS, 0).edit().remove("location_at").apply()
    }

    // Four days normally fit in a few KiB. Bound decompressed bytes too, as
    // chunked and gzip responses need not supply a usable Content-Length.
    private const val BODY_LIMIT = 64 * 1024

    private suspend fun readBody(connection: HttpURLConnection): String? {
        if (connection.contentLengthLong > BODY_LIMIT) return null
        return connection.inputStream.use { input ->
            val bytes = ByteArray(BODY_LIMIT + 1)
            var size = 0
            while (size <= BODY_LIMIT) {
                currentCoroutineContext().ensureActive()
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) return@use bytes.decodeToString(0, size, throwOnInvalidSequence = true)
                if (count == 0) break
                size += count
            }
            null
        }
    }

    internal fun requestUrl(location: String) = "https://api.open-meteo.com/v1/forecast?$location" +
            "&current=weather_code,wind_speed_10m,cloud_cover" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max" +
            "&wind_speed_unit=ms&timezone=auto&forecast_days=$DAYS"

    internal suspend fun refresh(
        ctx: Context,
        fix: PhoneLocation.Fix,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): Forecast? = withContext(Dispatchers.IO) {
        val locationMs = System.currentTimeMillis() - fix.ageMs
        val lat = round(fix.lat * 100) / 100
        val lon = round(fix.lon * 100) / 100
        val location = String.format(Locale.US, "latitude=%.2f&longitude=%.2f", lat, lon)
        try {
            if (!fix.stillPermitted(ctx)) return@withContext null
            // Per-read timeouts alone reset after every trickle of bytes.
            val body = withTimeoutOrNull(20_000L) {
                val c = open(URL(requestUrl(location)))
                try {
                    c.connectTimeout = 8000
                    c.readTimeout = 8000
                    // Cancelling await() reaches disconnect() on IO even if the child
                    // is still blocked waiting for HTTP headers or body bytes.
                    async {
                        if (!fix.stillPermitted(ctx)) return@async null
                        readBody(c)
                    }.await()
                } finally {
                    c.disconnect()
                }
            } ?: return@withContext null
            currentCoroutineContext().ensureActive()
            val now = System.currentTimeMillis()
            val parsed = parse(body, now, null)
            if (!parsed.complete(now) || !fix.stillPermitted(ctx)) return@withContext null
            val prefs = ctx.getSharedPreferences(PREFS, 0)
            // The reverse geocoder may use the network. The same rounded
            // request point needs only one successful lookup per day.
            val stored = prefs.all
            val previous = readablePlace(stored["place"] as? String).takeIf { stored["forecast_location"] == location }
            val namedAt = (stored["place_at"] as? Long)?.takeIf { previous != null && it > 0 }
            val fresh = namedAt != null && now - namedAt in 0L until 86_400_000L
            val resolved = if (fresh) null else placeName(ctx, lat, lon)
            val place = resolved ?: previous
            val f = parsed.copy(locationMs = locationMs, locationKey = location, place = place)
            currentCoroutineContext().ensureActive()
            if (!fix.stillPermitted(ctx)) return@withContext null
            prefs.edit().putString("json", body).putLong("at", now)
                .putLong("place_at", if (resolved != null) now else namedAt ?: 0L)
                .putLong("location_at", locationMs).putString("place", place).putString("forecast_location", location).apply()
            AppLog.d("WEATHER", "прогноз обновлён")
            f
        } catch (e: CancellationException) {
            throw e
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
            }.getOrNull()?.takeIf { it.code >= 0 }
        }
        fun arr(k: String): JSONArray = d.getJSONArray(k)
        val n = arr("time").length()
        return Forecast(at, (0 until n).map { i ->
            Day(
                date = arr("time").getString(i),
                code = arr("weather_code").optInt(i, -1),
                tMin = arr("temperature_2m_min").optDouble(i),
                tMax = arr("temperature_2m_max").optDouble(i),
                precipProb = arr("precipitation_probability_max").optInt(i, -1),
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
