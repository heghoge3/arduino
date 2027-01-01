package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.Meter
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

internal val ArchiveSeason.accent get() = when (this) {
    ArchiveSeason.WINTER -> Palette.Geo
    ArchiveSeason.SPRING -> Palette.Good
    ArchiveSeason.SUMMER -> Palette.Warn
    ArchiveSeason.AUTUMN -> Palette.Sunset
}

internal enum class ArchivePeriod(val label: String) {
    MONTHS("Месяцы"), SEASONS("Сезоны"), DAYS("Дни"),
}

@Composable
internal fun ArchivePeriodTabs(period: ArchivePeriod, change: (ArchivePeriod) -> Unit) {
    val scale = LocalDensity.current.fontScale
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in ArchivePeriod.entries) {
            val active = period == option
            val tint = if (active) Palette.Geo else Palette.TextDim
            ConsoleKey(
                Palette.Geo, { change(option) },
                Modifier.weight(if (option == ArchivePeriod.DAYS) .78f else 1f)
                    .readingPanelSurface(if (active) Palette.Geo else Palette.Outline)
                    .clip(RoundedCornerShape(7.dp)),
                selected = active,
            ) {
                Row(
                    Modifier.padding(vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (scale <= 1.15f) {
                        val icon = when (option) {
                            ArchivePeriod.MONTHS -> Icons.Filled.CalendarMonth
                            ArchivePeriod.SEASONS -> Icons.Filled.WbSunny
                            ArchivePeriod.DAYS -> Icons.Filled.GridOn
                        }
                        Icon(icon, null, Modifier.size(18.dp), tint = tint)
                    }
                    Text(option.label, style = MaterialTheme.typography.labelLarge, color = tint)
                }
            }
        }
    }
}

@Composable
internal fun SeasonComparisonControls(
    year: Int?, metric: SeasonMetric, partial: Boolean, select: (SeasonMetric) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val scope = if (year == null) "Все годы по дате старта" else "Год старта · $year"
        Text("$scope\nЗима — январь, февраль и декабрь.",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        BoxWithConstraints(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(2.dp)) {
            val columns = if (maxWidth / LocalDensity.current.fontScale < 258.dp) 2 else 4
            Column {
                for (line in SeasonMetric.entries.chunked(columns)) {
                    Row(Modifier.fillMaxWidth()) {
                        for (choice in line) {
                            val active = choice == metric
                            ConsoleKey(Palette.Geo, { select(choice) }, Modifier.weight(1f), selected = active) {
                                Text(choice.title, style = MaterialTheme.typography.labelLarge,
                                    color = if (active) Palette.Geo else Palette.TextDim)
                            }
                        }
                    }
                }
            }
        }
        if (metric == SeasonMetric.ELAPSED) {
            Text("От старта до финиша с остановками", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        if (metric == SeasonMetric.DISTANCE && partial) {
            Text("* Дистанция известна для части походов", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeasonRow(
    season: ArchiveSeason, stats: ArchiveTotals, metric: SeasonMetric, peak: Double, expanded: Boolean, toggle: () -> Unit,
) {
    val accent = season.accent
    val icon = when (season) {
        ArchiveSeason.WINTER -> Icons.Filled.AcUnit
        ArchiveSeason.SPRING -> Icons.Filled.LocalFlorist
        ArchiveSeason.SUMMER -> Icons.Filled.WbSunny
        ArchiveSeason.AUTUMN -> Icons.Filled.Eco
    }
    val empty = stats.hikes.isEmpty()
    val fraction = metric.fraction(stats, peak)
    val reading = when {
        empty -> "Нет походов"
        fraction == null -> "Нет замеров"
        metric == SeasonMetric.DISTANCE -> archiveDistanceLabel(stats.km) + if (stats.measured < stats.hikes.size) "*" else ""
        metric == SeasonMetric.ELAPSED -> Fmt.activityDuration(stats.elapsedMs)
        metric == SeasonMetric.TRIPS -> stats.hikes.size.toString()
        else -> stats.marks.toString()
    }
    val action = if (empty) Modifier else Modifier.frameAction(Palette.Geo, onClick = toggle)
        .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
    Column(
        Modifier.fillMaxWidth().readingPanelSurface(if (expanded) accent else Palette.Outline)
            .then(action).heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (empty) Palette.TextFaint else accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(season.title, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleMedium,
                        color = if (empty) Palette.TextDim else Palette.Text)
                    Text(reading, style = MaterialTheme.typography.titleMedium,
                        color = if (fraction == null) Palette.TextDim else accent)
                }
                if (fraction != null) Meter(fraction, accent, height = 6.dp)
            }
            if (!empty) Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                null, Modifier.size(18.dp), tint = Palette.TextDim)
            else Spacer(Modifier.size(18.dp))
        }
        if (expanded) {
            HorizontalDivider(color = Palette.Outline)
            ArchiveCounters(stats, includeTime = true)
            if (metric != SeasonMetric.DISTANCE) {
                Text("Путь · ${archiveDistanceLabel(stats.km)}", style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
            }
            if (stats.km != null && stats.measured > 1) {
                val label = if (stats.measured == stats.hikes.size) "В среднем за поход" else "Среднее по измеренным"
                Text("$label · ${archiveDistanceLabel(stats.km / stats.measured)}",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
            }
            ArchivePartialDistance(stats)
        }
    }
}
