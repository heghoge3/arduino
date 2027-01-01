package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.Meter
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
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
    // Keep filters and expansion with the button. The sheet owns a separate window.
    val mixed = rows.any { it.demo } && rows.any { !it.demo }
    var showDemo by rememberSaveable { mutableStateOf(false) }
    val demo = if (mixed) showDemo else rows.all { it.demo }
    val zone = ZoneId.systemDefault()
    val periods = remember(rows, demo, zone) { ArchivePeriods(rows, demo, System.currentTimeMillis(), zone) }
    var year by rememberSaveable(demo) { mutableStateOf<Int?>(null) }
    val selected = year?.takeIf { it in periods.years }
    var period by rememberSaveable { mutableStateOf(ArchivePeriod.MONTHS) }
    var metric by rememberSaveable { mutableStateOf(SeasonMetric.DISTANCE) }
    var expanded by rememberSaveable(demo, selected, period) { mutableStateOf<String?>(null) }
    val scroll = rememberLazyListState()
    ModalBottomSheet(
        onDismissRequest = { visible = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 460.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        containerColor = lerp(Palette.Surface, Palette.SurfaceHigh, .6f),
        contentColor = Palette.Text,
        scrimColor = Color.Black.copy(alpha = .54f),
        dragHandle = { BottomSheetDefaults.DragHandle(width = 34.dp, height = 3.dp, color = Palette.TextDim) },
    ) {
        val seasonal = period == ArchivePeriod.SEASONS
        val months = remember(periods, selected) { periods.byYear(selected) }
        val total = remember(months) { ArchiveTotals(months.values.flatMap { it.hikes }) }
        val calendar = remember(months, period, zone) {
            if (period == ArchivePeriod.DAYS) archiveStartYears(months, zone) else emptyList()
        }
        val groups = remember(months, period) {
            if (period == ArchivePeriod.DAYS) return@remember emptyList()
            if (seasonal) archiveSeasons(months)
            else months.map { (month, stats) -> ArchiveSlice(month.toString(), month.format(monthName), stats) }
        }
        val peak = remember(groups, metric) { (if (seasonal) metric else SeasonMetric.DISTANCE).peak(groups) }
        LaunchedEffect(expanded) {
            val group = expanded?.substringBefore(':') ?: return@LaunchedEffect
            // Wait for the expanded list to be measured. A new hike may be entirely below the fold.
            withFrameNanos { }
            val layout = scroll.layoutInfo
            val row = layout.visibleItemsInfo.firstOrNull { it.key == group } ?: return@LaunchedEffect
            val first = layout.visibleItemsInfo.firstOrNull { it.index == row.index + 1 }
            if (first == null || first.offset + first.size > layout.viewportEndOffset) {
                scroll.animateScrollToItem(row.index)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp), state = scroll,
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.BarChart, null, Modifier.padding(end = 9.dp).size(22.dp), tint = Palette.Geo)
                    Text("Итоги походов", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, color = Palette.Text)
                    IconButton(onClick = { visible = false }) { Icon(Icons.Filled.Close, "Закрыть итоги") }
                }
            }
            if (mixed) item {
                Row(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(3.dp)) {
                    for (sample in listOf(false, true)) {
                        val active = demo == sample
                        ConsoleKey(Palette.Geo, { showDemo = sample }, Modifier.weight(1f), selected = active) {
                            Text(if (sample) "Демо" else "Мои походы", Modifier.padding(4.dp),
                                color = if (active) Palette.Geo else Palette.TextDim,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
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
                item("period-tabs") { ArchivePeriodTabs(period) { period = it } }
                if (seasonal) item("season-controls") {
                    SeasonComparisonControls(
                        selected ?: periods.years.singleOrNull(), metric,
                        partial = groups.any { it.stats.measured in 1 until it.stats.hikes.size },
                    ) { metric = it }
                }
                fun LazyListScope.tripRows(trips: List<HikeSummary>) {
                    items(trips, key = { "trip-${it.device}|${it.hike}" }) { hike ->
                        Row(Modifier.fillMaxWidth().quietClick("Открыть поход") {
                            visible = false
                            open(hike)
                        }.heightIn(min = 48.dp).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(title(hike), style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                                val day = Fmt.dayMonth(hike.startMs, zone)
                                val date = if (period != ArchivePeriod.MONTHS && selected == null && periods.years.size > 1) {
                                    "$day ${Instant.ofEpochMilli(hike.startMs).atZone(zone).year}"
                                } else day
                                val km = hike.archiveDistance()
                                if (period == ArchivePeriod.DAYS) {
                                    CalendarTripCaption(date, Fmt.time(hike.startMs, zone), km)
                                } else {
                                    Text("$date · ${archiveDistanceLabel(km)}",
                                        style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                                }
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Geo)
                        }
                    }
                }
                startCalendar(calendar, expanded, { expanded = it }) { tripRows(it) }
                for ((id, label, stats, season) in groups) {
                    val showHikes = expanded == id
                    item(id) {
                        val toggle = { expanded = if (showHikes) null else id }
                        if (season == null) MonthRow(label, stats, peak, showHikes, toggle)
                        else SeasonRow(season, stats, metric, peak, showHikes, toggle)
                    }
                    if (showHikes) tripRows(stats.hikes)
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

internal fun archiveDistanceLabel(km: Double?) =
    distanceReading(km)?.let { (value, unit) -> "$value $unit" } ?: "Дистанция неизвестна"

@Composable
private fun PeriodChoice(text: String, selected: Boolean, change: () -> Unit) {
    Row(
        Modifier.frameAction(Palette.Geo, selected = selected, onClick = change)
            .heightIn(min = 48.dp).padding(vertical = 5.dp)
            .readingPanelSurface(if (selected) Palette.Geo else Palette.Outline)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        SignalLamp(Palette.Geo, lit = selected)
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) Palette.Geo else Palette.TextDim)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodSummary(stats: ArchiveTotals) {
    Column(
        Modifier.fillMaxWidth().recessedDisplay().padding(horizontal = 18.dp, vertical = 17.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        val distance = distanceReading(stats.km)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth / LocalDensity.current.fontScale < 254.dp
            @Composable fun Distance(modifier: Modifier) {
                Column(modifier) {
                    Text("Пройдено", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    if (distance == null || distance.first.length > 7) {
                        Text(archiveDistanceLabel(stats.km), style = MaterialTheme.typography.bodyMedium, color = Palette.Geo)
                    } else {
                        BigValue(distance.first, distance.second, Palette.Geo, if (distance.first.length > 5) 29.sp else 38.sp)
                    }
                }
            }
            @Composable fun Elapsed(modifier: Modifier) {
                Column(modifier) {
                    Text("С остановками", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    if (stats.elapsedMs < 1_000 || stats.elapsedMs >= 86_400_000L) {
                        Text(Fmt.activityDuration(stats.elapsedMs), style = MaterialTheme.typography.bodyLarge, color = Palette.Geo)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((value, unit) in Fmt.activityDuration(stats.elapsedMs).split(' ').chunked(2)) {
                                BigValue(value, unit, Palette.Geo, 38.sp)
                            }
                        }
                    }
                }
            }
            if (stacked) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Distance(Modifier.fillMaxWidth())
                Elapsed(Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Distance(Modifier.weight(.9f))
                VerticalDivider(Modifier.height(52.dp), color = Palette.Outline)
                Elapsed(Modifier.weight(1.1f))
            }
        }
        HorizontalDivider(color = Palette.Outline)
        ArchiveCounters(stats)
        ArchivePartialDistance(stats)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArchiveCounters(stats: ArchiveTotals, includeTime: Boolean = false) {
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        @Composable fun Counter(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
            Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(icon, null, Modifier.size(14.dp), tint = Palette.TextDim)
                Text(text, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        if (includeTime) Counter(Icons.Filled.Timer, Fmt.activityDuration(stats.elapsedMs))
        Counter(Icons.Filled.DirectionsWalk, "Походов · ${stats.hikes.size}")
        Counter(Icons.Filled.Place, "Меток · ${stats.marks}")
    }
}

@Composable
internal fun ArchivePartialDistance(stats: ArchiveTotals) {
    if (stats.measured in 1 until stats.hikes.size) {
        Text("Дистанция по данным ${stats.measured} из ${stats.hikes.size} походов",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthRow(label: String, stats: ArchiveTotals, peakKm: Double, expanded: Boolean, toggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().readingPanelSurface(if (expanded) Palette.Geo else Palette.TextFaint)
            .frameAction(Palette.Geo, onClick = toggle)
            .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
            .heightIn(min = 56.dp).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f).padding(end = 10.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Text(archiveDistanceLabel(stats.km), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
            }
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                null, Modifier.size(18.dp), tint = Palette.Geo)
        }
        if (peakKm > 0 && stats.km != null) {
            Meter((stats.km / peakKm).toFloat(), Palette.Geo, height = 6.dp)
        }
        ArchiveCounters(stats, includeTime = true)
        ArchivePartialDistance(stats)
    }
}
