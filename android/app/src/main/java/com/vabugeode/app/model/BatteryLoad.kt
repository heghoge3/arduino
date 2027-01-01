package com.vabugeode.app.model

enum class ForecastState(val code: Int) {
    MISSING(0), LEARNING(1), RISING(2), READY(3),
}

/** Device-side means in mA. Radio time overlaps moving and resting. */
data class BatteryLoad(
    val state: ForecastState,
    val averageMa: Double?,
    val movingMa: Double?,
    val restingMa: Double?,
    val bluetoothMa: Double?,
    val sleepSeconds: Long,
)
