package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.data.lastGpsPoint
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Proto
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

/**
 * A measurement pause clears the device position but leaves its clock running.
 * Keep a single position for solar calculations only, scoped to this device and hike.
 */
internal class HikeSun {
    private data class Position(
        val device: String, val start: Long, val at: Long, val lat: Double, val lon: Double,
    )

    private var last: Position? = null

    fun window(
        device: String, start: Long?, hike: HikeStateMsg?, status: DeviceStatus?, track: List<TrackPoint>,
    ): SolarWindow? {
        val current = solarWindow(start, status)
        if (status == null || start == null || start !in 1..status.timeUtcMs ||
            hike?.phase != HikeStateMsg.ACTIVE || hike.hike * 1000L != start
        ) {
            last = null
            return current
        }
        val now = status.timeUtcMs
        last = last?.takeIf { it.device == device && it.start == start && it.at <= now }
        if (status.timeSynced == false || status.gps.spoof || status.gps.recovering ||
            status.alerts and Proto.AL_SPOOF != 0
        ) return null
        if (current != null) {
            last = Position(device, start, now, current.lat, current.lon)
            return current
        }
        // Never reinterpret invalid coordinates, or a missing fix during recording.
        if (status.recording || status.lat != null || status.lon != null) return null

        // Reopening an already paused hike can precede the historical track arriving.
        val known = last ?: run {
            val point = track.lastGpsPoint()?.takeIf { it.tsUtcMs in start..now }
                ?: track.lastOrNull {
                    it.tsUtcMs in start..now && it.src == PositionSource.START && it.isRoutePoint() && !it.spoof
                } ?: return null
            Position(device, start, point.tsUtcMs, point.lat, point.lon).also { last = it }
        }
        return SolarWindow(start / HOUR, now / HOUR, known.lat, known.lon)
    }
}
