package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** One cell per local departure date. Duplicate starts stay distinct in the list. */
internal class ArchiveStartMonth(val date: YearMonth, val hikes: List<HikeSummary>, zone: ZoneId) {
    val firstCell = date.atDay(1).dayOfWeek.value - 1 // Monday first
    private val starts = hikes.fold(0) { mask, hike ->
        val day = Instant.ofEpochMilli(hike.startMs).atZone(zone).dayOfMonth
        mask or (1 shl (day - 1))
    }
    val days = Integer.bitCount(starts)

    fun startedOn(day: Int) = day in 1..date.lengthOfMonth() && starts and (1 shl (day - 1)) != 0
}

internal class ArchiveStartYear(val year: Int, months: List<ArchiveStartMonth>) {
    val days = months.sumOf { it.days }
    val rows = months.chunked(4)
}

/** Reuse the same source, time zone and confirmed finishes as ArchivePeriods. */
internal fun archiveStartYears(months: Map<YearMonth, ArchiveTotals>, zone: ZoneId): List<ArchiveStartYear> =
    months.keys.map { it.year }.distinct().sortedDescending().map { year ->
        ArchiveStartYear(year, (1..12).map { number ->
            val date = YearMonth.of(year, number)
            ArchiveStartMonth(date, months[date]?.hikes.orEmpty(), zone)
        })
    }
