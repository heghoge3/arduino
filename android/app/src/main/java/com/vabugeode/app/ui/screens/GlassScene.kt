package com.vabugeode.app.ui.screens

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.Weather
import java.time.Instant
import kotlin.math.abs

internal enum class GlassLight { DAY, DAWN, SUNSET, NIGHT }
internal enum class GlassSurface { CLEAR, RAIN, FROST }
internal data class GlassScene(
    val light: GlassLight = GlassLight.DAY,
    val strength: Float = 1f,
    val surface: GlassSurface = GlassSurface.CLEAR,
)

/** Use the device's simulated or recorded clock for solar light. The phone's
 * forecast has a different clock and describes the day, not measured rainfall. */
internal fun glassScene(
    sun: SunSchedule?,
    deviceTime: Long,
    temperature: Double,
    live: Boolean,
    forecast: Weather.Forecast?,
    phoneTime: Long,
): GlassScene {
    val windowMs = 45 * 60_000L
    val closest = sun?.events?.asSequence()
        ?.filter { it.kind == SunSchedule.Kind.SUNRISE || it.kind == SunSchedule.Kind.SUNSET }
        ?.minByOrNull { abs(it.timeMs - deviceTime) }
    val light = when {
        closest != null && abs(closest.timeMs - deviceTime) < windowMs -> GlassScene(
            if (closest.kind == SunSchedule.Kind.SUNRISE) GlassLight.DAWN else GlassLight.SUNSET,
            1f - abs(closest.timeMs - deviceTime).toFloat() / windowMs,
        )
        sun?.isNight(deviceTime) == true -> GlassScene(GlassLight.NIGHT)
        else -> GlassScene()
    }
    if (!live) return light
    if (temperature.isFinite() && temperature < 0.0) return light.copy(surface = GlassSurface.FROST)
    if (forecast == null || phoneTime - forecast.fetchedMs !in 0L..6 * 3_600_000L) return light
    val today = Instant.ofEpochMilli(phoneTime).atZone(forecast.zone).toLocalDate().toString()
    val code = forecast.days.firstOrNull { it.date == today }?.code ?: return light
    return when (code) {
        in 51..67, in 80..82, 95, 96, 99 -> light.copy(surface = GlassSurface.RAIN)
        else -> light
    }
}

// Separate freeze and thaw thresholds keep a noisy zero crossing from switching surfaces.
internal fun iceLevel(temp: Double, frozen: Boolean): Float = when {
    !temp.isFinite() || temp >= .6 || (!frozen && temp >= 0) -> 0f
    else -> (.34f - temp.toFloat() * .075f).coerceIn(.34f, 1f)
}

internal fun approachGlass(value: Float, target: Float, millis: Long, duration: Long): Float {
    val step = millis.coerceIn(0, 250).toFloat() / duration
    return value + (target - value).coerceIn(-step, step)
}
