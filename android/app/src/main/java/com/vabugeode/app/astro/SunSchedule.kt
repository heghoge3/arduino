package com.vabugeode.app.astro

import java.time.Instant
import java.time.ZoneOffset

/**
 * Все восходы, закаты и сумерки за отрезок времени — для многодневных походов.
 * Ночь на графике — от конца вечерних сумерек до начала утренних.
 */
data class SunSchedule(val events: List<Event>, private val initiallyDark: Boolean = false) {

    enum class Kind { DAWN, SUNRISE, SUNSET, DUSK }

    data class Event(val timeMs: Long, val kind: Kind)

    fun of(kind: Kind) = events.filter { it.kind == kind }

    /** Ближайшее событие этого вида после t */
    fun next(kind: Kind, t: Long) = events.firstOrNull { it.kind == kind && it.timeMs > t }

    /** Последнее событие этого вида до t */
    fun last(kind: Kind, t: Long) = events.lastOrNull { it.kind == kind && it.timeMs <= t }

    /** Тёмная часть суток, видимая в [t0, t1]: пары (начало, конец) — от вечерних до утренних сумерек */
    fun nights(t0: Long, t1: Long): List<Pair<Long, Long>> {
        if (t0 >= t1) return emptyList()
        val out = ArrayList<Pair<Long, Long>>()
        var start: Long? = if (isNight(t0)) t0 else null
        for (e in events) {
            if (e.timeMs <= t0 || e.timeMs >= t1) continue
            if (e.kind == Kind.DUSK) start = e.timeMs
            if (e.kind == Kind.DAWN && start != null) {
                out += start to e.timeMs
                start = null
            }
        }
        if (start != null) out += start to t1
        return out
    }

    /** Ночь ли в момент t: последнее событие до t — конец сумерек */
    fun isNight(t: Long): Boolean {
        val prev = events.lastOrNull { it.timeMs <= t && (it.kind == Kind.DUSK || it.kind == Kind.DAWN) }
        return if (prev != null) prev.kind == Kind.DUSK else initiallyDark
    }

    companion object {
        private const val DAY = 86_400_000L

        fun compute(fromMs: Long, toMs: Long, lat: Double, lon: Double): SunSchedule {
            // Максимальный интервал протокола — UInt секунд и запас на ближайшие сутки.
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || fromMs > toMs ||
                fromMs < Long.MIN_VALUE + DAY || toMs > Long.MAX_VALUE - DAY ||
                toMs - fromMs !in 0L..(0xffff_ffffL * 1000 + 2 * DAY)) return SunSchedule(emptyList())
            val d0 = Instant.ofEpochMilli(fromMs - DAY).atZone(ZoneOffset.UTC).toLocalDate()
            val d1 = Instant.ofEpochMilli(toMs + DAY).atZone(ZoneOffset.UTC).toLocalDate()
            val out = ArrayList<Event>()
            var d = d0
            while (!d.isAfter(d1)) {
                SunCalc.eventUtc(d, lat, lon, -6.0, rising = true)?.let { out += Event(it, Kind.DAWN) }
                SunCalc.eventUtc(d, lat, lon, SunCalc.Event.SUNSET.altitudeDeg, rising = true)?.let { out += Event(it, Kind.SUNRISE) }
                SunCalc.eventUtc(d, lat, lon, SunCalc.Event.SUNSET.altitudeDeg, rising = false)?.let { out += Event(it, Kind.SUNSET) }
                SunCalc.eventUtc(d, lat, lon, SunCalc.Event.CIVIL_DUSK.altitudeDeg, rising = false)?.let { out += Event(it, Kind.DUSK) }
                d = d.plusDays(1)
            }
            val events = out.sortedBy { it.timeMs }.distinctBy { it.kind to it.timeMs / 600_000 }
            // До первого рассвета уже темно. Если гражданских сумерек нет вообще,
            // отличаем полярную ночь от полярного дня и белых ночей по высоте Солнца.
            val initiallyDark = when (events.firstOrNull { it.kind == Kind.DAWN || it.kind == Kind.DUSK }?.kind) {
                Kind.DAWN -> true
                Kind.DUSK -> false
                else -> SunCalc.altitudeAt(Instant.ofEpochMilli(fromMs).atZone(ZoneOffset.UTC), lat, lon) <
                    SunCalc.Event.CIVIL_DUSK.altitudeDeg
            }
            return SunSchedule(events, initiallyDark)
        }
    }
}
