package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchiveTotalsButton(
    rows: List<HikeSummary>, title: (HikeSummary) -> String, open: (HikeSummary) -> Unit,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { visible = true }, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Filled.BarChart, "Итоги походов", Modifier.size(22.dp), tint = Palette.Geo)
    }
    if (!visible) return
    ModalBottomSheet(
        onDismissRequest = { visible = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Bg, contentColor = Palette.Text, sheetMaxWidth = 500.dp,
    ) {
        val mixed = rows.any { it.demo } && rows.any { !it.demo }
        var showDemo by rememberSaveable { mutableStateOf(false) }
        val demo = if (mixed) showDemo else rows.all { it.demo }
        val zone = ZoneId.systemDefault()
        val periods = remember(rows, demo, zone) { ArchivePeriods(rows, demo, System.currentTimeMillis(), zone) }
        var year by rememberSaveable(demo) { mutableStateOf<Int?>(null) }
        val selected = year?.takeIf { it in periods.years }
        var expanded by rememberSaveable(demo, selected) { mutableStateOf<String?>(null) }
        val months = remember(periods, selected) { periods.byYear(selected) }
        val total = remember(months) { ArchiveTotals(months.values.flatMap { it.hikes }) }
        val peakKm = months.values.maxOfOrNull { it.km ?: 0.0 } ?: 0.0
        LazyColumn(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Итоги походов", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, color = Palette.Geo)
                    IconButton(onClick = { visible = false }) { Icon(Icons.Filled.Close, "Закрыть итоги") }
                }
            }
            if (mixed) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { PeriodChoice("Мои походы", !demo) { showDemo = false } }
                    item { PeriodChoice("Демо", demo) { showDemo = true } }
                }
            } else if (demo) item { Text("Демо-походы", color = Palette.Warn) }
            if (periods.years.size > 1) item {
                key(demo) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { PeriodChoice("Все годы", selected == null) { year = null } }
                        items(periods.years) { y -> PeriodChoice(y.toString(), selected == y) { year = y } }
                    }
                }
            }
            if (months.isEmpty()) item {
                Text("Пока нет походов с подтверждёнными датами старта и финиша.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            } else {
                item { PeriodSummary(total) }
                if (periods.skipped > 0) item {
                    Text("Пропущено за все годы · ${periods.skipped}. Нужны подтверждённый финиш и верные даты.",
                        style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
                item {
                    Text("По месяцу старта", Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                }
                for ((month, stats) in months) {
                    val id = month.toString()
                    val showHikes = expanded == id
                    item(id) {
                        MonthRow(month.format(monthName), stats, peakKm, showHikes) {
                            expanded = if (showHikes) null else id
                        }
                    }
                    if (showHikes) items(stats.hikes, key = { "trip-${it.device}|${it.hike}" }) { hike ->
                        Row(Modifier.fillMaxWidth().quietClick("Открыть поход") {
                            visible = false
                            open(hike)
                        }.heightIn(min = 48.dp).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(title(hike), style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                                Text("${Fmt.dayMonth(hike.startMs)} · ${distanceLabel(hike.archiveDistance())}",
                                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Geo)
                        }
                    }
                }
            }
        }
    }
}

private val monthName = DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))
private fun distanceReading(km: Double?) = when {
    km == null -> null
    km > 0 && km < 0.001 -> "< 1" to "м"
    km > 0 && km < 0.1 -> Fmt.num(km * 1000, 0) to "м"
    else -> Fmt.num(km) to "км"
}

private fun distanceLabel(km: Double?) =
    distanceReading(km)?.let { (value, unit) -> "$value $unit" } ?: "Дистанция неизвестна"

@Composable
private fun PeriodChoice(text: String, selected: Boolean, change: () -> Unit) {
    FilterChip(
        selected = selected, onClick = change, label = { Text(text) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = Palette.Geo, selectedLabelColor = Palette.Bg, labelColor = Palette.TextDim,
        ),
    )
}

@Composable
private fun PeriodSummary(stats: ArchiveTotals) {
    Column(
        Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val distance = distanceReading(stats.km)
        if (distance == null || distance.first.length > 7) {
            Text(distanceLabel(stats.km), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        } else {
            BigValue(distance.first, distance.second, Palette.Geo, size = 36.sp)
        }
        Text("Походов · ${stats.hikes.size}    Меток · ${stats.marks}", style = MaterialTheme.typography.bodyMedium)
        Text("${Fmt.activityDuration(stats.elapsedMs)} с остановками",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        PartialDistance(stats)
    }
}

@Composable
private fun PartialDistance(stats: ArchiveTotals) {
    if (stats.measured in 1 until stats.hikes.size) {
        Text("Дистанция по данным ${stats.measured} из ${stats.hikes.size} походов",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}

@Composable
private fun MonthRow(label: String, stats: ArchiveTotals, peakKm: Double, expanded: Boolean, toggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().quietClick(onClick = toggle)
            .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
            .heightIn(min = 56.dp).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                null, tint = Palette.Geo)
        }
        if (peakKm > 0 && stats.km != null) {
            Box(Modifier.fillMaxWidth().height(5.dp).background(Palette.Outline)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((stats.km / peakKm).toFloat()).background(Palette.Geo))
            }
        }
        Text("${distanceLabel(stats.km)} · ${Fmt.activityDuration(stats.elapsedMs)}",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Geo)
        Text("Походов · ${stats.hikes.size}    Меток · ${stats.marks}",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        PartialDistance(stats)
    }
}
