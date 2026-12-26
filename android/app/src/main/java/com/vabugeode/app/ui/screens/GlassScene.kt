package com.vabugeode.app.ui.screens

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.Weather

import kotlin.math.abs

internal enum class GlassLight { DAY, DAWN, SUNSET, NIGHT }
internal enum class GlassSurface { CLEAR, RAIN, FROST }
internal data class GlassScene(
    val light: GlassLight = GlassLight.DAY,
    val strength: Float = 1f,
    val surface: GlassSurface = GlassSurface.CLEAR,
    val air: Air = Air(),
)

internal data class Air(
    val rain: Float = 0f, val snow: Float = 0f, val fog: Float = 0f,
    val wind: Float = 0f, val clouds: Float = 0f, val storm: Boolean = false, val heat: Float = 0f,
)

internal fun Weather.Forecast.recentObservation(now: Long) = current?.takeIf {
    hasRecentLocation(now) && now - fetchedMs in 0L..45 * 60_000L &&
        now - it.timeMs in -60_000L..60 * 60_000L
}

internal fun currentAir(forecast: Weather.Forecast?, now: Long): Air {
    val c = forecast?.recentObservation(now) ?: return Air()
    return Air(
        rain = when (c.code) {
            51, 53, 55, 56, 57 -> .28f
            61, 63, 66, 80, 81 -> .65f
            65, 67, 82, 95, 96, 99 -> 1f
            else -> 0f
        },
        snow = when (c.code) {
            71, 77 -> .35f
            73, 85 -> .65f
            75, 86 -> 1f
            else -> 0f
        },
        fog = if (c.code == 45 || c.code == 48) .95f else 0f,
        wind = (c.windMs.toFloat() / 20f).coerceIn(0f, 1f),
        clouds = c.cloudPercent / 100f,
        storm = c.code in listOf(95, 96, 99),
    )
}

internal fun heatLevel(temp: Double) = if (temp.isFinite()) ((temp.toFloat()-29f)/11f).coerceIn(0f,1f) else 0f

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
    val air = currentAir(forecast, phoneTime).copy(heat = if (live) heatLevel(temperature) else 0f)
    val surface = when {
        live && iceLevel(temperature, false) > 0f -> GlassSurface.FROST
        air.rain > 0f -> GlassSurface.RAIN
        else -> GlassSurface.CLEAR
    }
    return light.copy(surface = surface, air = air)
}

// Visual cold cue, independent of the actual freezing point of water.
internal fun iceLevel(temp: Double, frozen: Boolean): Float = when {
    !temp.isFinite() || temp >= 5.6 || (!frozen && temp > 5.0) -> 0f
    else -> (.09f + (5f - temp.toFloat()) * .91f / 25f).coerceIn(.07f, 1f)
}

internal fun approachGlass(value: Float, target: Float, millis: Long, duration: Long): Float {
    val step = millis.coerceIn(0, 250).toFloat() / duration
    return value + (target - value).coerceIn(-step, step)
}
