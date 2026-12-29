package com.vabugeode.app.data

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex

/** Only the visible forecast requests automatic checks. A manual retry bypasses both timers. */
internal class WeatherUpdates(
    private val context: Context,
    private val lastFix: (Boolean) -> PhoneLocation.Fix? = { PhoneLocation.weatherFix(context, it) },
    private val locate: suspend () -> PhoneLocation.Fix? = { PhoneLocation.networkFix(context, emptyList(), 5000f) },
    private val download: suspend (PhoneLocation.Fix) -> Weather.Forecast? = { Weather.refresh(context, it) },
) {
    enum class State { IDLE, UPDATING, NO_LOCATION, FAILED }

    val forecast = MutableStateFlow(Weather.cached(context))
    val state = MutableStateFlow(State.IDLE)
    private val lock = Mutex()
    private var lastLocateMs: Long? = null
    private var failedAt: Long? = null
    private var failedFix: PhoneLocation.Fix? = null

    /** Owned by the visible pane. Passing through Home should not start a location request. */
    suspend fun refreshVisible() {
        delay(500)
        if (PhoneLocation.permitted(context)) refresh()
    }

    suspend fun refresh(manual: Boolean = false) {
        if (!lock.tryLock()) return
        val lastCompletedLocate = lastLocateMs
        try {
            val elapsed = SystemClock.elapsedRealtime()
            val previous = forecast.value
            val fix = lastFix(manual) ?: run {
                // A quick switch between tabs must not restart the location provider.
                if (!manual && lastLocateMs?.let { elapsed - it < RETRY_MS } == true) return
                lastLocateMs = elapsed
                state.value = State.UPDATING
                locate() ?: lastFix(false)
            }
            if (fix == null) {
                state.value = State.NO_LOCATION
                return
            }
            val now = System.currentTimeMillis()
            val same = previous?.sameArea(fix) == true
            if (!same && previous?.locationMs != null) {
                forecast.value = previous.copy(locationMs = null)
                Weather.markPreviousPlace(context)
            }
            if (!manual && same && now - previous.fetchedMs in 0L until 30 * 60_000L &&
                previous.complete(now)
            ) {
                val local = if (previous.hasRecentLocation(now)) previous
                    else Weather.confirmPlace(context, previous, fix, now)
                if (local != null) {
                    forecast.value = local
                    state.value = State.IDLE
                    return
                }
            }
            val retry = failedFix
            if (!manual && retry != null && failedAt?.let { elapsed - it < RETRY_MS } == true &&
                distanceM(retry.lat, retry.lon, fix.lat, fix.lon) < 3000
            ) {
                state.value = State.FAILED
                return
            }
            state.value = State.UPDATING
            val updated = download(fix)
            if (updated != null) {
                forecast.value = updated
                state.value = State.IDLE
                failedFix = null
                failedAt = null
            } else {
                failedFix = fix
                failedAt = elapsed
                state.value = State.FAILED
            }
        } catch (cancelled: CancellationException) {
            // A cancelled visit did not get a chance to refresh the forecast.
            // Keep any cooldown from an earlier, completed location request.
            lastLocateMs = lastCompletedLocate
            throw cancelled
        } finally {
            if (state.value == State.UPDATING) state.value = State.IDLE
            lock.unlock()
        }
    }

    private companion object {
        const val RETRY_MS = 5 * 60_000L
    }
}
