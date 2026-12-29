package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

private enum class NewMarkStep { SOURCE, BASE, BEARING, TRACK }

@Composable
internal fun NewRouteMark(
    marks: List<Mark>, goals: List<HikeGoal>, fix: GoalFix?, track: List<TrackPoint>,
    here: (() -> Unit)?, cancel: () -> Unit, map: () -> Unit, coordinates: () -> Unit,
    preview: (Double, Double, String) -> Unit,
) {
    var step by remember { mutableStateOf(NewMarkStep.SOURCE) }
    var origin by remember { mutableStateOf<HikeGoal?>(null) }
    // Freeze the recorded points for the lifetime of the picker. Incoming fixes must not shift a selection.
    val recorded = remember {
        track.filter { it.src == PositionSource.GPS && it.isRoutePoint() &&
            it.tsUtcMs > 0 && (it.lat != 0.0 || it.lon != 0.0) }
    }
    fun back() {
        when (step) {
            NewMarkStep.SOURCE -> cancel()
            NewMarkStep.BEARING -> step = NewMarkStep.BASE
            else -> step = NewMarkStep.SOURCE
        }
    }
    fun project(lat: Double, lon: Double, name: String) {
        origin = HikeGoal(0, lat, lon, GoalIcon.CIRCLE, name = name)
        step = NewMarkStep.BEARING
    }
    if (step == NewMarkStep.BEARING) {
        BearingPointSheet(checkNotNull(origin), ::back) { lat, lon -> preview(lat, lon, "") }
        return
    }
    HikeConfirmationSheet(onDismiss = ::back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к меткам", tint = Palette.Geo)
            }
            Text(when (step) {
                NewMarkStep.BASE -> "Откуда отложить"
                NewMarkStep.TRACK -> "Точка трека"
                else -> "Новая метка"
            }, style = MaterialTheme.typography.titleLarge, color = Palette.Text)
        }
        when (step) {
            NewMarkStep.SOURCE -> {
                Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
                    if (here != null) {
                        GoalLink("Моя позиция", Icons.Filled.MyLocation, here)
                        HorizontalDivider(color = Palette.Outline)
                    }
                    GoalLink("Выбрать на карте", Icons.Filled.Map, map)
                    HorizontalDivider(color = Palette.Outline)
                    GoalLink("Ввести координаты", Icons.Filled.EditLocationAlt, coordinates)
                    HorizontalDivider(color = Palette.Outline)
                    GoalLink("Азимут и расстояние", Icons.Filled.Explore) { step = NewMarkStep.BASE }
                    // From the preset editor, keep a local GPS draft without reopening the editor.
                    if (here == null && fix != null) {
                        HorizontalDivider(color = Palette.Outline)
                        GoalLink("Моя позиция GPS", Icons.Filled.GpsFixed) { preview(fix.lat, fix.lon, "") }
                    }
                    if (recorded.isNotEmpty()) {
                        HorizontalDivider(color = Palette.Outline)
                        GoalLink("Из трека", Icons.Filled.Route) { step = NewMarkStep.TRACK }
                    }
                }
            }
            NewMarkStep.BASE -> {
                val bases = remember(marks, goals) {
                    (marks.filter { it.canNavigate }.map {
                        HikeGoal(0, it.lat!!, it.lon!!, GoalIcon.CIRCLE, name = it.text.ifBlank { it.type.title })
                    } + goals.mapIndexed { index, point ->
                        if (point.name.isBlank()) point.copy(name = "Точка ${index + 1}") else point
                    }).distinctBy { it.lat to it.lon }
                }
                if (fix != null) {
                    GoalLink("Моя позиция GPS", Icons.Filled.GpsFixed) { project(fix.lat, fix.lon, "Позиция GPS") }
                }
                if (bases.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 256.dp).readingPanelSurface()) {
                        items(bases) { base ->
                            val name = base.name
                            Column(Modifier.fillMaxWidth().quietClick { project(base.lat, base.lon, name) }
                                .heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(name, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                                Text(Fmt.coord(base.lat, base.lon), style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                            }
                        }
                    }
                }
                var manual by remember { mutableStateOf(bases.isEmpty() && fix == null) }
                PanelDisclosure("Другие координаты", manual, { manual = !manual })
                if (manual) {
                    var lat by remember { mutableStateOf("") }
                    var lon by remember { mutableStateOf("") }
                    fun change(value: String, north: Boolean) {
                        val pair = coordinatePair(value)
                        if (pair != null) { lat = pair.first.goalText(); lon = pair.second.goalText() }
                        else if (north) lat = value.take(128) else lon = value.take(128)
                    }
                    val a = coordinate(lat, 90)
                    val b = coordinate(lon, 180)
                    CoordinateField("Широта", lat, 90, a == null, true) { change(it, true) }
                    CoordinateField("Долгота", lon, 180, b == null, true) { change(it, false) }
                    HikeActionButton("Задать азимут", Icons.Filled.Explore, Palette.Geo,
                        a != null && b != null && !(a == 0.0 && b == 0.0), Modifier.fillMaxWidth()) {
                        if (a != null && b != null) project(a, b, Fmt.coord(a, b))
                    }
                }
            }
            NewMarkStep.TRACK -> {
                var index by remember { mutableIntStateOf(recorded.lastIndex) }
                val point = recorded[index]
                Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel("Запись GPS")
                    Text(Fmt.dateTime(point.tsUtcMs), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                    Text(Fmt.coord(point.lat, point.lon), color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
                }
                if (recorded.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ index = (index - 1).coerceAtLeast(0) }, enabled = index > 0) {
                            Icon(Icons.Filled.Remove, "Предыдущий замер")
                        }
                        Slider(index.toFloat(), { index = it.roundToInt().coerceIn(recorded.indices) },
                            Modifier.weight(1f), valueRange = 0f..recorded.lastIndex.toFloat())
                        IconButton({ index = (index + 1).coerceAtMost(recorded.lastIndex) }, enabled = index < recorded.lastIndex) {
                            Icon(Icons.Filled.Add, "Следующий замер")
                        }
                    }
                }
                HikeActionButton("Проверить точку", Icons.Filled.Place, Palette.Geo, true, Modifier.fillMaxWidth()) {
                    preview(point.lat, point.lon, "Трек · " + Fmt.timeSec(point.tsUtcMs))
                }
            }
            NewMarkStep.BEARING -> Unit
        }
    }
}
