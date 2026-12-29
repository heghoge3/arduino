package com.vabugeode.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationListener
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import androidx.core.content.ContextCompat
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.model.BlacklistPoint
import androidx.core.location.LocationCompat
import kotlin.math.ceil

/**
 * Последняя известная позиция телефона — без включения GPS, почти бесплатно.
 * Сначала позиция по вышкам и Wi-Fi: она меньше зависит от GNSS, но может быть грубой
 * или устаревшей. GPS телефона может ошибаться одновременно с GPS гаджета.
 * GPS/fused — только если сетевой позиции нет; география не ограничивает выбор.
 * Телефон — справочная сверка, а не доказательство подмены GPS гаджета.
 */
object PhoneLocation {
    data class Fix(
        val lat: Double,
        val lon: Double,
        val accuracyM: Int,
        val ageMs: Long = 0,
        val provider: Int = 0,
        private val preciseGrant: Boolean = false,
    ) {
        // A fix acquired with precise access must not leave the phone after a downgrade.
        internal fun stillPermitted(ctx: Context) =
            if (preciseGrant) ctx.hasPreciseLocation() else permitted(ctx)
    }

    /** Разовый запрос сетевой позиции для начала PDR, без постоянного GPS телефона. */
    suspend fun refresh(ctx: Context, blacklist: List<BlacklistPoint>): Fix? {
        last(ctx, blacklist, maxAgeMs = 30_000, maxAccuracyM = 1000f)?.let { return it }
        return networkFix(ctx, blacklist, 1000f)
    }

    internal fun permitted(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // Forecasts can use approximate location. Prefer a newer fix after travelling,
    // independently of the network-first rule for checking the gadget's GPS.
    internal fun weatherFix(ctx: Context, manual: Boolean): Fix? = last(
        ctx, maxAgeMs = if (manual) 30_000L else 5 * 60_000L, maxAccuracyM = 5000f, newest = true,
    )

    @Suppress("DEPRECATION")
    internal suspend fun networkFix(ctx: Context, blacklist: List<BlacklistPoint>, maxAccuracyM: Float): Fix? {
        val precise = ctx.hasPreciseLocation()
        if (!precise && !permitted(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val source = LocationManager.NETWORK_PROVIDER
        var active: LocationListener? = null
        return try {
            if (!lm.isProviderEnabled(source)) return null
            withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine { result ->
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            if (!result.isActive) return
                            val preciseNow = ctx.hasPreciseLocation()
                            // A queued result may have been collected before a downgrade.
                            val allowed = preciseNow || (!precise && permitted(ctx))
                            val accepted = allowed && selectCached(
                                listOf(source to location), blacklist, 30_000, maxAccuracyM,
                            ) != null
                            result.resume(if (accepted) location.asFix(source, preciseNow) else null)
                        }

                        override fun onProviderDisabled(provider: String) {
                            if (provider == source && result.isActive) result.resume(null)
                        }

                        override fun onProviderEnabled(provider: String) {}
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    }
                    active = listener
                    lm.requestSingleUpdate(source, listener, Looper.getMainLooper())
                }
            }
        } catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }
        finally { active?.let { runCatching { lm.removeUpdates(it) } } }
    }

    private fun Location.asFix(source: String, preciseGrant: Boolean = false): Fix {
        // The firmware only accepts network evidence up to 100 m. Rounding
        // 100.4 down to 100 would incorrectly allow a disputed GPS segment.
        val meters = ceil(accuracy).toInt().coerceIn(1, 65535)
        val age = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
        val code = when (source) {
            LocationManager.NETWORK_PROVIDER -> 1
            LocationManager.GPS_PROVIDER -> 2
            else -> 3
        }
        return Fix(latitude, longitude, meters, age, code, preciseGrant)
    }

    /** Монотонное время фикса не позволяет смене часов «омолодить» старый кэш. */
    internal fun selectCached(
        locations: List<Pair<String, Location>>,
        blacklist: List<BlacklistPoint>,
        maxAgeMs: Long,
        maxAccuracyM: Float = Float.MAX_VALUE,
        nowNanos: Long = SystemClock.elapsedRealtimeNanos(),
        newest: Boolean = false,
    ): Pair<String, Location>? {
        val fresh = locations.filter { (source, l) ->
            // The provider requested from Android alone is not evidence that
            // this is an independent network fix. Passive fixes stay passive.
            !LocationCompat.isMock(l) &&
                (source != LocationManager.NETWORK_PROVIDER || l.provider == source) &&
                l.elapsedRealtimeNanos > 0 && l.elapsedRealtimeNanos <= nowNanos &&
                (nowNanos - l.elapsedRealtimeNanos) / 1_000_000 < maxAgeMs &&
                l.hasAccuracy() && l.accuracy.isFinite() && l.accuracy > 0 && l.accuracy <= maxAccuracyM &&
                l.latitude.isFinite() && l.latitude in -90.0..90.0 &&
                l.longitude.isFinite() && l.longitude in -180.0..180.0
        }
        if (newest) return fresh.maxByOrNull { it.second.elapsedRealtimeNanos }
        return fresh.firstOrNull { it.first == LocationManager.NETWORK_PROVIDER }
            ?: fresh.minByOrNull { it.second.accuracy }
    }

    fun last(ctx: Context, blacklist: List<BlacklistPoint> = emptyList(), maxAgeMs: Long = 30 * 60_000,
             maxAccuracyM: Float = Float.MAX_VALUE, newest: Boolean = false): Fix? {
        val precise = ctx.hasPreciseLocation()
        if (!precise && !permitted(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = try { lm.getProviders(true) } catch (_: SecurityException) { return null }
        val locations = providers.mapNotNull { p ->
            // Some providers require fine permission even when network fixes are available.
            try { lm.getLastKnownLocation(p)?.let { p to it } }
            catch (_: SecurityException) { null }
            catch (_: IllegalArgumentException) { null } // Provider disappeared.
        }
        val (provider, loc) = selectCached(locations, blacklist, maxAgeMs, maxAccuracyM, newest = newest) ?: run {
            AppLog.d("LOC", "нет пригодной позиции: провайдеров ${locations.size}, возраст <${maxAgeMs / 1000} с")
            return null
        }
        val fix = loc.asFix(provider, precise)
        AppLog.d("LOC", "позиция $provider: возраст ${fix.ageMs / 1000} с, точность +/- ${fix.accuracyM} м")
        return fix
    }
}
