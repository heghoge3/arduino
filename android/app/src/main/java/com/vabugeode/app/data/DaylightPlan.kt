package com.vabugeode.app.data

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Kind

/** Always round down the walking budget. Civil twilight is deliberately excluded. */
internal data class DaylightPlan(
    val sunsetMs: Long,
    val remainingMinutes: Int,
    val walkingMinutes: Int,
    val oneWayTenthsKm: Int,
    val outAndBackTenthsKm: Int,
    val turnAtMs: Long?,
)

internal fun HikePace?.usableDaylightPace(): Int? =
    this?.takeIf { it.distanceMeters.isFinite() && it.distanceMeters >= 300.0 }
        ?.secondsPerKm?.takeIf { it in 300..3600 }

internal fun daylightPlan(
    nowMs: Long, schedule: SunSchedule?, secondsPerKm: Int,
    pauseMinutes: Int, reserveMinutes: Int,
): DaylightPlan? {
    if (nowMs <= 0 || schedule == null || secondsPerKm !in 300..3600 ||
        pauseMinutes !in 0..180 || reserveMinutes !in 0..180) return null
    val sunrise = schedule.last(Kind.SUNRISE, nowMs)?.timeMs ?: return null
    if (sunrise <= 0L || nowMs - sunrise >= 86_400_000L) return null
    if ((schedule.last(Kind.SUNSET, nowMs)?.timeMs ?: 0) >= sunrise) return null
    val sunset = schedule.next(Kind.SUNSET, nowMs)?.timeMs ?: return null
    if (sunset - sunrise > 86_400_000L ||
        (schedule.next(Kind.SUNRISE, nowMs)?.timeMs ?: Long.MAX_VALUE) <= sunset) return null
    val remaining = ((sunset - nowMs) / 60_000L).toInt()
    val walking = (remaining - pauseMinutes - reserveMinutes).coerceAtLeast(0)
    val tenths = walking * 600 / secondsPerKm
    // Equal outward and return legs. The whole stop is budgeted after reaching the turn.
    return DaylightPlan(sunset, remaining, walking, tenths, (walking / 2) * 600 / secondsPerKm,
        if (walking >= 2) nowMs + (walking / 2) * 60_000L else null)
}
