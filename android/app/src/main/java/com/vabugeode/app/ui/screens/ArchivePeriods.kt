package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** One local calendar, grouped by the month of departure even when the hike crosses New Year. */
internal class ArchivePeriods(
    rows: List<HikeSummary>, demo: Boolean, nowMs: Long, zone: ZoneId,
) {
    private val source = rows.filter { it.demo == demo }
    private val finished = source.filter { row ->
        row.phase == HikeStateMsg.ENDED && row.startMs > 0L &&
            row.completedAtMs != null && row.completedAtMs in row.startMs..nowMs
    }
    val skipped = source.size - finished.size
    val months = finished.groupBy { YearMonth.from(Instant.ofEpochMilli(it.startMs).atZone(zone)) }
        .toSortedMap(reverseOrder())
    val years = months.keys.map { it.year }.distinct()

    fun byYear(year: Int?): Map<YearMonth, ArchiveTotals> =
        months.filterKeys { year == null || it.year == year }.mapValues { ArchiveTotals(it.value) }
}

internal fun HikeSummary.archiveDistance() = km.takeIf { points >= 2 && it.isFinite() && it >= 0.0 }

/** Inputs are confirmed finishes from [ArchivePeriods]. Elapsed time includes rests. */
internal class ArchiveTotals(val hikes: List<HikeSummary>) {
    val elapsedMs = hikes.sumOf { checkNotNull(it.completedAtMs) - it.startMs }
    val marks = hikes.sumOf { it.marks.toLong() }
    private val distances = hikes.mapNotNull { it.archiveDistance() }
    val measured = distances.size
    val km = distances.sum().takeIf { measured > 0 && it.isFinite() }
}
