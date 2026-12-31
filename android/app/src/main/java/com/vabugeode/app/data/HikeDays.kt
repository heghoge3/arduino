package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import java.time.Instant
import java.time.LocalDate

/** Calendar date in the same time zone as the hike review and its hourly breakdown. */
internal data class HikeDay(
    val date: LocalDate,
    val startMs: Long,
    val endMs: Long,
    val activity: HikeActivity,
    val lowC: Double?,
    val highC: Double?,
    val gpsTimeMs: Long?,
) {
    val missingMs get() = (endMs - startMs - activity.knownMs).coerceAtLeast(0)
}

private fun HikeReview.dateAt(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

// The wire timestamps span at most an unsigned 32-bit number of seconds.
// Reject malformed durations before allocating a calendar for an imported track.
internal fun HikeReview.spansDays(): Boolean =
    startMs >= 0 && endMs > startMs && durationMs <= 0x1_0000_0000L * 1000 &&
        dateAt(startMs) < dateAt(endMs - 1)

/** Compute only on demand. Gaps contribute neither distance nor idle time. */
internal fun HikeReview.dailyBreakdown(
    temperatures: List<Pair<Long, Double>>,
    route: HikeReplay,
): List<HikeDay> {
    if (!spansDays()) return emptyList()
    val days = mutableListOf<HikeDay>()
    var from = startMs
    val last = dateAt(endMs - 1)
    while (from < endMs) {
        val date = dateAt(from)
        // Do not add a fixed 24 hours. Days can start at 01:00 or be skipped altogether.
        val to = if (date == last) endMs else minOf(
            endMs, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )
        if (to <= from) return emptyList()
        days += HikeDay(date, from, to, activityBetween(from, to), null, null, null)
        from = to
    }

    // One point at the actual finish belongs to the final day, unless the
    // finish was exactly midnight. Never attribute it to yesterday.
    val includeEnd = dateAt(endMs) == last
    fun indexAt(time: Long): Int {
        if (time < startMs || time > endMs || (time == endMs && !includeEnd)) return -1
        val match = days.binarySearchBy(time) { it.startMs }
        return if (match >= 0) match else -match - 2
    }
    for ((time, value) in temperatures) {
        if (!value.isFinite()) continue
        val i = indexAt(time)
        if (i < 0) continue
        val day = days[i]
        val low = minOf(day.lowC ?: value, value)
        val high = maxOf(day.highC ?: value, value)
        if (low != day.lowC || high != day.highC) days[i] = day.copy(lowC = low, highC = high)
    }
    for (line in route.lines) {
        if (line.source != PositionSource.GPS) continue
        // At the first point ReplayLine.until() has no visible segment yet.
        for (j in 1 until line.points.size) {
            val p = line.points[j]
            if (p.lat !in -90.0..90.0 || p.lon !in -180.0..180.0 || (p.lat == 0.0 && p.lon == 0.0)) continue
            if (p.tsMs <= line.points[j - 1].tsMs) continue
            val i = indexAt(p.tsMs)
            if (i < 0) continue
            val day = days[i]
            if (day.gpsTimeMs == null || p.tsMs < day.gpsTimeMs) days[i] = day.copy(gpsTimeMs = p.tsMs)
        }
    }
    return days
}
