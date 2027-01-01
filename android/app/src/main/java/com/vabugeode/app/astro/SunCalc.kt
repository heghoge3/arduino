package com.vabugeode.app.astro

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Расчёт заката и сумерек офлайн (алгоритм NOAA, около минуты в средних широтах).
 * Интернет не нужен — только координаты и дата.
 */
object SunCalc {

    /** Угол высоты Солнца для событий, градусы. */
    enum class Event(val altitudeDeg: Double) {
        SUNSET(-0.833),        // верхний край касается горизонта с учётом рефракции
        CIVIL_DUSK(-6.0),      // конец гражданских сумерек
        NAUTICAL_DUSK(-12.0),
    }

    data class SunTimes(
        val sunriseUtcMs: Long?,
        val sunsetUtcMs: Long?,
        val civilDuskUtcMs: Long?,
    )

    /** Дата журнала задана в зоне похода. Для times берём солнечные сутки,
     * содержащие местные 12:00. У линии перемены дат разница может составить сутки. */
    internal fun timesAtLocalNoon(date: LocalDate, lat: Double, lon: Double, zone: java.time.ZoneId): SunTimes {
        if (lon !in -180.0..180.0 || lat !in -90.0..90.0) return SunTimes(null, null, null)
        val offset = date.atTime(12, 0).atZone(zone).offset.totalSeconds
        val solarSeconds = 12 * 3600 - offset + lon * 240.0
        val solarDate = when {
            solarSeconds < 0 && date > LocalDate.MIN -> date.minusDays(1)
            solarSeconds >= 86400 && date < LocalDate.MAX -> date.plusDays(1)
            else -> date
        }
        return times(solarDate, lat, lon)
    }

    fun times(date: LocalDate, lat: Double, lon: Double): SunTimes = SunTimes(
        sunriseUtcMs = eventUtc(date, lat, lon, Event.SUNSET.altitudeDeg, rising = true),
        sunsetUtcMs = eventUtc(date, lat, lon, Event.SUNSET.altitudeDeg, rising = false),
        civilDuskUtcMs = eventUtc(date, lat, lon, Event.CIVIL_DUSK.altitudeDeg, rising = false),
    )

    /**
     * Время события (восход/заход до заданной высоты) в UTC, мс.
     * date — расчётная дата солнечного полудня. Само событие может попасть на соседнюю дату UTC.
     * null — если в этот день Солнце не опускается/не поднимается до этой высоты (полярный день/ночь).
     */
    fun eventUtc(date: LocalDate, lat: Double, lon: Double, altitudeDeg: Double, rising: Boolean): Long? {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || altitudeDeg !in -90.0..90.0) return null
        val day = date.toEpochDay()
        if (day !in (Long.MIN_VALUE / DAY + 2)..(Long.MAX_VALUE / DAY - 2)) return null
        val jd0 = julianDay(date)
        val target = sin(Math.toRadians(altitudeDeg))
        val sn = sin(Math.toRadians(lat))
        val cs = cos(Math.toRadians(lat))
        var minutes = 720.0 - 4.0 * lon
        for (i in 0 until 3) {
            val t = (jd0 + minutes / 1440.0 - 2451545.0) / 36525.0
            val decl = Math.toRadians(sunDeclination(t))
            val delta = target - sn * sin(decl)
            val range = cs * cos(decl)
            // Запас на сдвиг склонения за сутки (< 0,5°).
            if (abs(delta) > range + 0.01) return null
            if (abs(delta) >= 0.95 * range || abs(lat) > 85.0) {
                minutes = crossing(jd0, lat, lon, target, rising) ?: return null
                break
            }
            val ha = Math.toDegrees(acos(delta / range))
            minutes = 720.0 - 4.0 * (lon + if (rising) ha else -ha) - equationOfTime(t)
        }
        return day * DAY + (minutes * 60_000.0).toLong()
    }

    private const val DAY = 86_400_000L

    // На границе полярной ночи склонение в полдень уже не определяет наличие восхода.
    // Проверяем фактическую высоту на границах солнечных полусуток.
    private fun crossing(jd0: Double, lat: Double, lon: Double, target: Double, rising: Boolean): Double? {
        fun transit(local: Double): Double {
            val m = local - 4.0 * lon
            return m - equationOfTime((jd0 + m / 1440.0 - 2451545.0) / 36525.0)
        }
        // У самого полюса сезонное изменение может превысить суточное.
        val pole = abs(lat) > 89.0
        val start = transit(if (pole || rising) 0.0 else 720.0)
        val end = transit(if (pole || !rising) 1440.0 else 720.0)
        val parts = if (pole) 24 else 1
        var lo = start
        var prev = sinAltitude(jd0, lo, lat, lon) >= target
        for (i in 1..parts) {
            var hi = start + (end - start) * i / parts
            val next = sinAltitude(jd0, hi, lat, lon) >= target
            if (next != prev && next == rising) {
                repeat(16) {
                    val mid = (lo + hi) * 0.5
                    if ((sinAltitude(jd0, mid, lat, lon) >= target) == rising) hi = mid else lo = mid
                }
                return (lo + hi) * 0.5
            }
            prev = next
            lo = hi
        }
        return null
    }

    private fun julianDay(date: LocalDate): Double {
        var y = date.year
        var m = date.monthValue
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + date.dayOfMonth + b - 1524.5
    }

    private fun geomMeanLongSun(t: Double): Double {
        var l0 = 280.46646 + t * (36000.76983 + t * 0.0003032)
        l0 %= 360.0
        if (l0 < 0) l0 += 360.0
        return l0
    }

    private fun geomMeanAnomalySun(t: Double) = 357.52911 + t * (35999.05029 - 0.0001537 * t)

    private fun eccentricityEarthOrbit(t: Double) = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)

    private fun sunEqOfCenter(t: Double): Double {
        val m = Math.toRadians(geomMeanAnomalySun(t))
        return sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * m) * (0.019993 - 0.000101 * t) +
            sin(3 * m) * 0.000289
    }

    private fun sunApparentLong(t: Double): Double {
        val trueLong = geomMeanLongSun(t) + sunEqOfCenter(t)
        val omega = 125.04 - 1934.136 * t
        return trueLong - 0.00569 - 0.00478 * sin(Math.toRadians(omega))
    }

    private fun obliquityCorrection(t: Double): Double {
        val seconds = 21.448 - t * (46.8150 + t * (0.00059 - t * 0.001813))
        val e0 = 23.0 + (26.0 + seconds / 60.0) / 60.0
        val omega = 125.04 - 1934.136 * t
        return e0 + 0.00256 * cos(Math.toRadians(omega))
    }

    private fun sunDeclination(t: Double): Double {
        val e = Math.toRadians(obliquityCorrection(t))
        val lambda = Math.toRadians(sunApparentLong(t))
        return Math.toDegrees(asin(sin(e) * sin(lambda)))
    }

    /** Уравнение времени, минуты. */
    private fun equationOfTime(t: Double): Double {
        val epsilon = Math.toRadians(obliquityCorrection(t))
        val l0 = Math.toRadians(geomMeanLongSun(t))
        val e = eccentricityEarthOrbit(t)
        val m = Math.toRadians(geomMeanAnomalySun(t))
        var y = tan(epsilon / 2.0)
        y *= y
        val eq = y * sin(2.0 * l0) - 2.0 * e * sin(m) + 4.0 * e * y * sin(m) * cos(2.0 * l0) -
            0.5 * y * y * sin(4.0 * l0) - 1.25 * e * e * sin(2.0 * m)
        return Math.toDegrees(eq) * 4.0
    }

    /** Высота Солнца в заданный момент, градусы. */
    fun altitudeAt(timeUtc: ZonedDateTime, lat: Double, lon: Double): Double {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return Double.NaN
        val utc = timeUtc.withZoneSameInstant(ZoneOffset.UTC)
        val minutes = utc.toLocalTime().toNanoOfDay() / 60_000_000_000.0
        val altitude = sinAltitude(julianDay(utc.toLocalDate()), minutes, lat, lon)
        return Math.toDegrees(asin(altitude.coerceIn(-1.0, 1.0)))
    }

    private fun sinAltitude(jd0: Double, minutes: Double, lat: Double, lon: Double): Double {
        val t = (jd0 + minutes / 1440.0 - 2451545.0) / 36525.0
        val decl = Math.toRadians(sunDeclination(t))
        val ha = Math.toRadians((minutes + equationOfTime(t)) / 4.0 + lon - 180.0)
        val latR = Math.toRadians(lat)
        return sin(latR) * sin(decl) + cos(latR) * cos(decl) * cos(ha)
    }
}
