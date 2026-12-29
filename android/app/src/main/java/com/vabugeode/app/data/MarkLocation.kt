package com.vabugeode.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal fun Context.hasPreciseLocation() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Suppress("DEPRECATION")
internal fun Location.usableMark(startNanos: Long, now: Long): Boolean =
    provider == LocationManager.GPS_PROVIDER && !isFromMockProvider &&
        elapsedRealtimeNanos > 0 && elapsedRealtimeNanos in startNanos..now &&
        now - elapsedRealtimeNanos <= 15_000_000_000L &&
        hasAccuracy() && accuracy > 0 && accuracy <= 25f &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0 && (latitude != 0.0 || longitude != 0.0)

// One deliberate foreground request. Never promote a network estimate or a pre-stop cache entry.
@Suppress("DEPRECATION")
internal suspend fun phoneMarkFix(context: Context): Location? {
    if (!context.hasPreciseLocation()) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    val provider = LocationManager.GPS_PROVIDER
    val start = SystemClock.elapsedRealtimeNanos()
    var active: LocationListener? = null
    return try {
        if (!lm.isProviderEnabled(provider)) return null
        withTimeoutOrNull(45_000) {
            suspendCancellableCoroutine { result ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (!result.isActive) return
                        // A queued fix may arrive after precise access was revoked.
                        if (!context.hasPreciseLocation()) result.resume(null)
                        else if (location.usableMark(start, SystemClock.elapsedRealtimeNanos()))
                            result.resume(Location(location))
                    }
                    override fun onProviderDisabled(name: String) {
                        if (result.isActive) result.resume(null)
                    }
                    override fun onProviderEnabled(name: String) {}
                    override fun onStatusChanged(name: String?, status: Int, extras: Bundle?) {}
                }
                active = listener
                lm.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
        }
    } catch (_: SecurityException) { null }
    catch (_: IllegalArgumentException) { null }
    finally { active?.let { runCatching { lm.removeUpdates(it) } } }
}
