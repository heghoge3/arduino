package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.pow

private val barometerRangeHpa = 300.0..1100.0
private const val START_SAMPLE_WINDOW_MS = 60_000L

// A restart marker carries the last estimate from the previous leg on
// older firmware. A measurementGap, in contrast, is a real first sample.
internal val TrackPoint.restartSeparator: Boolean
    get() = src == PositionSource.PAUSE && breakBefore && !measurementGap

// При догрузке после смены MTU рядом могут быть POINT с поправкой
// прибора и старые POINT только с давлением. Сравниваем высоты внутри серии.
internal fun TrackPoint.sameAltitudeSource(other: TrackPoint): Boolean =
    (relativeAltitudeM == null) == (other.relativeAltitudeM == null)

internal fun TrackPoint.hikeAltitude(startPressureHpa: Double?): Double =
    if (restartSeparator) Double.NaN else relativeAltitudeM ?: altitudeFromStart(pressureHpa, startPressureHpa)

/** The gadget logs a point at the start. A later download may contain only the end of the hike. */
internal fun hikeStartPressure(track: List<TrackPoint>, startMs: Long?): Double? {
    if (startMs == null) return null
    return track.asSequence()
        .filter { !it.restartSeparator && it.tsUtcMs - startMs in 0..START_SAMPLE_WINDOW_MS && it.pressureHpa in barometerRangeHpa }
        .minByOrNull { it.tsUtcMs }
        ?.pressureHpa
}

internal fun altitudeFromStart(pressureHpa: Double, startPressureHpa: Double?): Double {
    if (startPressureHpa == null || startPressureHpa !in barometerRangeHpa || pressureHpa !in barometerRangeHpa) {
        return Double.NaN
    }
    return 44_330.0 * (1.0 - (pressureHpa / startPressureHpa).pow(1.0 / 5.255))
}
