package com.vabugeode.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vabugeode.app.R
import com.vabugeode.app.model.ForecastState
import com.vabugeode.app.model.PowerState
import kotlin.math.roundToInt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Старое имя по-прежнему приходит от выпущенных прошивок и хранится в настройках связи. */
@Composable
internal fun gadgetDisplayName(name: String): String =
    if (name.equals("vabuGEOde", ignoreCase = true)) stringResource(R.string.app_name) else name

/** Форматирование для интерфейса. Время показываем в часовом поясе телефона. */
object Fmt {
    fun batteryRunTime(power: PowerState): String = when {
        !power.batteryKnown -> "Заряд неизвестен"
        power.charging -> "Заряжается"
        power.load?.state == ForecastState.RISING -> "Напряжение растёт"
        power.load?.state == ForecastState.LEARNING -> "Оцениваем расход"
        power.load?.state == ForecastState.MISSING -> "Время неизвестно"
        !power.hoursLeft.isFinite() || power.hoursLeft < 0 || power.hoursLeft == 0.0 && power.percent > 0 ->
            "Время неизвестно"
        power.hoursLeft >= 24 -> power.hoursLeft.roundToInt().let { hours ->
            val rest = if (hours % 24 == 0) "" else " ${hours % 24} ч"
            "≈${hours / 24} д$rest до разряда"
        }
        power.hoursLeft < 1 -> "≈${num(power.hoursLeft * 60, 0)} мин до разряда"
        else -> "≈${num(power.hoursLeft, 0)} ч до разряда"
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    private val hms = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun time(ms: Long): String = time(ms, zone)
    fun time(ms: Long, timeZone: ZoneId): String = hm.format(Instant.ofEpochMilli(ms).atZone(timeZone))

    /** Часы похода продолжают считаться после полуночи. */
    fun hikeClock(ms: Long): String {
        val minutes = ms.coerceAtLeast(0) / 60_000
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
    }

    fun pace(secondsPerKm: Int): String = String.format(Locale.ROOT, "%d:%02d", secondsPerKm / 60, secondsPerKm % 60)
    private val dm = DateTimeFormatter.ofPattern("d MMMM", java.util.Locale("ru"))
    fun dayMonth(ms: Long): String = dayMonth(ms, zone)
    fun dayMonth(ms: Long, timeZone: ZoneId): String = dm.format(Instant.ofEpochMilli(ms).atZone(timeZone))
    fun timeSec(ms: Long): String = hms.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun dateTime(ms: Long): String = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale("ru"))
        .format(Instant.ofEpochMilli(ms).atZone(zone))

    /** 11 д 5 ч 19 мин / 2 ч 05 мин / 35 мин */
    fun activityDuration(ms: Long): String = when (ms) {
        in 1..999 -> "< 1 с"
        in 1000..59_999 -> "${ms / 1000} с"
        else -> duration(ms)
    }

    fun duration(ms: Long): String {
        val totalMin = abs(ms) / 60_000
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h >= 24 -> "${h / 24} д ${h % 24} ч ${"%02d".format(m)} мин"
            h > 0 -> "$h ч ${"%02d".format(m)} мин"
            else -> "$m мин"
        }
    }

    /** +01:23:45 — для монтажа */
    fun clock(ms: Long): String {
        val s = abs(ms) / 1000
        return "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }

    fun num(v: Double, digits: Int = 1): String {
        if (v.isNaN()) return "—"
        val formatted = String.format(Locale.US, "%.${digits}f", v)
        return if (formatted.all { it == '0' || it == '.' || it == '-' }) "0" else formatted.replace('.', ',')
    }

    fun signed(v: Double, digits: Int = 1): String {
        val magnitude = num(abs(v), digits)
        return when {
            magnitude == "0" -> magnitude
            v < 0 -> "−$magnitude"
            v > 0 -> "+$magnitude"
            else -> magnitude
        }
    }

    fun coord(lat: Double, lon: Double): String = String.format(Locale.US, "%.5f, %.5f", lat, lon)

    fun compass(deg: Double): String {
        val names = listOf("С", "СВ", "В", "ЮВ", "Ю", "ЮЗ", "З", "СЗ")
        return names[(((deg % 360) + 360) % 360 / 45.0 + 0.5).toInt() % 8]
    }
}
