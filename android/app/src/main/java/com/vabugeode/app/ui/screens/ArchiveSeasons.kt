package com.vabugeode.app.ui.screens

import java.time.Month
import java.time.YearMonth

internal enum class ArchiveSeason(val title: String) {
    WINTER("Зима"), SPRING("Весна"), SUMMER("Лето"), AUTUMN("Осень");

    companion object {
        fun from(month: Month) = when (month) {
            Month.JANUARY, Month.FEBRUARY, Month.DECEMBER -> WINTER
            Month.MARCH, Month.APRIL, Month.MAY -> SPRING
            Month.JUNE, Month.JULY, Month.AUGUST -> SUMMER
            Month.SEPTEMBER, Month.OCTOBER, Month.NOVEMBER -> AUTUMN
        }
    }
}

internal data class ArchiveSlice(
    val id: String,
    val title: String,
    val stats: ArchiveTotals,
    val season: ArchiveSeason? = null,
)

/** Use the same confirmed, source- and year-filtered start months as the calendar view.
 * December never migrates into another calendar year. */
internal fun archiveSeasons(months: Map<YearMonth, ArchiveTotals>): List<ArchiveSlice> {
    val grouped = months.entries.groupBy { ArchiveSeason.from(it.key.month) }
    return ArchiveSeason.entries.map { season ->
        val hikes = grouped[season].orEmpty().flatMap { it.value.hikes }.sortedByDescending { it.startMs }
        ArchiveSlice("season-${season.name}", season.title, ArchiveTotals(hikes), season)
    }
}

internal enum class SeasonMetric(val title: String) {
    DISTANCE("Путь"), ELAPSED("Время"), TRIPS("Походы"), MARKS("Метки");

    fun value(stats: ArchiveTotals): Double? {
        if (stats.hikes.isEmpty()) return null
        return when (this) {
            DISTANCE -> stats.km
            ELAPSED -> stats.elapsedMs.toDouble()
            TRIPS -> stats.hikes.size.toDouble()
            MARKS -> stats.marks.toDouble()
        }
    }

    fun peak(seasons: List<ArchiveSlice>) = seasons.maxOfOrNull { value(it.stats) ?: 0.0 } ?: 0.0

    fun fraction(stats: ArchiveTotals, peak: Double): Float? {
        val measured = value(stats) ?: return null
        return if (peak == 0.0) 0f else (measured / peak).toFloat().coerceIn(0f, 1f)
    }
}
