package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.DeviceStatus
import kotlin.math.abs

private const val HOUR = 3_600_000L

/** Расчёт по реальным координатам. Для повторного использования сравниваем с местом
 * последнего расчёта, чтобы шум GPS на границе округления не вызывал пересчёт каждую секунду. */
internal data class SolarWindow(val fromHour: Long, val nowHour: Long, val lat: Double, val lon: Double) {
    fun covers(next: SolarWindow): Boolean {
        if (fromHour != next.fromHour || nowHour != next.nowHour) return false
        // У полярного круга небольшое изменение широты может убрать восход или закат.
        val latitudeLimit = if (maxOf(abs(lat), abs(next.lat)) >= 60.0) 0.01 else 0.05
        val delta = abs(lon - next.lon)
        return abs(lat - next.lat) < latitudeLimit && minOf(delta, 360.0 - delta) < 0.05
    }

    fun calculate() = SunSchedule.compute(fromHour * HOUR, (nowHour + 36) * HOUR, lat, lon)
}

internal fun solarWindow(startMs: Long?, status: DeviceStatus?): SolarWindow? {
    val lat = status?.lat ?: return null
    val lon = status.lon ?: return null
    val now = status.timeUtcMs
    if (now <= 0 || status.timeSynced == false || status.gps.spoof || status.gps.recovering ||
        lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    // Стоянка или отключённый GPS не отменяют уже известное местоположение.
    val start = startMs?.takeIf { it in 1..now } ?: now
    return SolarWindow(start / HOUR, now / HOUR, lat, lon)
}
