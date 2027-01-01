package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class NewMarkStep { SOURCE, BASE, BEARING, TRACK, HISTORY, FIND }

@Composable
internal fun NewRouteMark(
    marks: List<Mark>, goals: List<HikeGoal>, fix: GoalFix?, track: List<TrackPoint>,
    here: (() -> Unit)?, cancel: () -> Unit, map: () -> Unit, coordinates: () -> Unit,
    history: (@Composable (Long?, (Long?) -> Unit, Boolean) -> Unit)? = null,
    preview: (Double, Double, String) -> Unit,
) {
    var requested by rememberSaveable { mutableStateOf(NewMarkStep.SOURCE) }
    var selectedHike by rememberSaveable { mutableStateOf<Long?>(null) }
    val originSaver = remember {
        listSaver<HikeGoal?, Any>(
            save = { point -> if (point == null) emptyList() else listOf(point.lat, point.lon, point.name) },
            restore = { values ->
                HikeGoal(0, values[0] as Double, values[1] as Double, GoalIcon.CIRCLE, name = values[2] as String)
            },
        )
    }
    var origin by rememberSaveable(stateSaver = originSaver) { mutableStateOf<HikeGoal?>(null) }
    val picker = remember { TrackMarkPicker(track) }
    val recorded = picker.fixes
    var clock by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    // A longer or corrected track must not silently replace the chosen fix on restore.
    val pointSaver = remember(recorded) {
        listSaver<Int?, Any>(
            save = { index ->
                index?.let(recorded::getOrNull)?.let { listOf(it.tsUtcMs, it.lat, it.lon) }.orEmpty()
            },
            restore = { values ->
                recorded.indexOfFirst { it.tsUtcMs == values[0] && it.lat == values[1] && it.lon == values[2] }
                    .takeIf { it >= 0 }
            },
        )
    }
    var sample by rememberSaveable(stateSaver = pointSaver) { mutableStateOf<Int?>(null) }
    val step = when {
        (requested == NewMarkStep.HISTORY || requested == NewMarkStep.FIND) && history == null -> NewMarkStep.SOURCE
        requested == NewMarkStep.TRACK && sample == null -> NewMarkStep.SOURCE
        requested == NewMarkStep.BEARING && origin == null -> NewMarkStep.BASE
        else -> requested
    }
    val fields = rememberSaveableStateHolder()
    fun back() {
        when (step) {
            NewMarkStep.FIND -> {
                fields.removeState("pastSearch")
                requested = NewMarkStep.HISTORY
            }
            NewMarkStep.SOURCE -> cancel()
            NewMarkStep.HISTORY -> if (selectedHike != null) selectedHike = null else requested = NewMarkStep.SOURCE
            NewMarkStep.BEARING -> requested = NewMarkStep.BASE
            else -> requested = NewMarkStep.SOURCE
        }
    }
    fun project(lat: Double, lon: Double, name: String) {
        origin = HikeGoal(0, lat, lon, GoalIcon.CIRCLE, name = name)
        requested = NewMarkStep.BEARING
    }
    if (step == NewMarkStep.BEARING) {
        BearingPointSheet(checkNotNull(origin), ::back) { lat, lon -> preview(lat, lon, "") }
        return
    }
    if (step == NewMarkStep.TRACK && clock && picker.canSeek) {
        ReplayClockSheet(
            start = recorded.first().tsUtcMs, end = recorded.last().tsUtcMs,
            selected = recorded[checkNotNull(sample)].tsUtcMs, zone = zone,
            close = { clock = false }, available = { picker.indexAt(it) != null },
        ) { time ->
            picker.indexAt(time)?.let {
                sample = it
                clock = false
            }
        }
        return
    }
    HikeConfirmationSheet(onDismiss = ::back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back) {
                val description = when {
                    step == NewMarkStep.FIND -> "Назад к выбору похода"
                    step != NewMarkStep.HISTORY -> "Назад к меткам"
                    selectedHike == null -> "Назад к созданию метки"
                    else -> "Назад к выбору похода"
                }
                Icon(Icons.AutoMirrored.Filled.ArrowBack, description, tint = Palette.Geo)
            }
            Text(when (step) {
                NewMarkStep.BASE -> "Откуда отложить"
                NewMarkStep.TRACK -> "Точка трека"
                NewMarkStep.FIND -> "Поиск меток"
                NewMarkStep.HISTORY -> if (selectedHike == null) "Выберите поход" else "Выберите метку"
                else -> "Новая метка"
            }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
            if (step == NewMarkStep.HISTORY && selectedHike == null) {
                IconButton({ requested = NewMarkStep.FIND }) {
                    Icon(Icons.Filled.Search, "Поиск меток во всех походах", tint = Palette.Geo)
                }
            }
        }
        when (step) {
            NewMarkStep.HISTORY -> fields.SaveableStateProvider("history") {
                history?.invoke(selectedHike, { selectedHike = it }, false)
            }
            NewMarkStep.FIND -> fields.SaveableStateProvider("pastSearch") {
                history?.invoke(null, {}, true)
            }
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
                    PhotoPinLink { lat, lon -> preview(lat, lon, "") }
                    HorizontalDivider(color = Palette.Outline)
                    GoalLink("Азимут и расстояние", Icons.Filled.Explore) { requested = NewMarkStep.BASE }
                    // From the preset editor, keep a local GPS draft without reopening the editor.
                    if (here == null && fix != null) {
                        HorizontalDivider(color = Palette.Outline)
                        GoalLink("Моя позиция GPS", Icons.Filled.GpsFixed) { preview(fix.lat, fix.lon, "") }
                    }
                    if (history != null) {
                        HorizontalDivider(color = Palette.Outline)
                        GoalLink("Из прошлых походов", Icons.Filled.History) { requested = NewMarkStep.HISTORY }
                    }
                    if (recorded.isNotEmpty()) {
                        HorizontalDivider(color = Palette.Outline)
                        GoalLink("Из трека", Icons.Filled.Route) {
                            clock = false
                            sample = recorded.lastIndex
                            requested = NewMarkStep.TRACK
                        }
                    }
                }
            }
            NewMarkStep.BASE -> fields.SaveableStateProvider("base") {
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
                var manual by rememberSaveable { mutableStateOf(bases.isEmpty() && fix == null) }
                PanelDisclosure("Другие координаты", manual, { manual = !manual })
                if (manual) {
                    var lat by rememberSaveable { mutableStateOf("") }
                    var lon by rememberSaveable { mutableStateOf("") }
                    val a = coordinate(lat, 90)
                    val b = coordinate(lon, 180)
                    CoordinatePairFields(lat, lon, enabled = true) { x, y ->
                        if (x != null) lat = x
                        if (y != null) lon = y
                    }
                    HikeActionButton("Задать азимут", Icons.Filled.Explore, Palette.Geo,
                        a != null && b != null && !(a == 0.0 && b == 0.0), Modifier.fillMaxWidth()) {
                        if (a != null && b != null && a == coordinate(lat, 90) && b == coordinate(lon, 180)) {
                            project(a, b, Fmt.coord(a, b))
                        }
                    }
                }
            }
            NewMarkStep.TRACK -> {
                val index = checkNotNull(sample)
                val point = recorded[index]
                Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val stamp = Instant.ofEpochMilli(point.tsUtcMs).atZone(zone)
                    val day = remember { DateTimeFormatter.ofPattern("d MMM yyyy", Locale("ru")) }
                    SectionLabel(stamp.format(day))
                    val time = Fmt.timeSec(point.tsUtcMs)
                    val action = if (picker.canSeek) Modifier.quietClick("Найти по времени или фото") { clock = true }
                        else Modifier
                    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(time, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
                        if (picker.canSeek) {
                            Icon(Icons.Filled.AccessTime, null, Modifier.size(19.dp), tint = Palette.Geo)
                            if (androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f) {
                                Text("Найти", color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    Text(Fmt.coord(point.lat, point.lon), color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
                }
                if (recorded.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ sample = sample?.minus(1)?.coerceAtLeast(0) }, enabled = index > 0) {
                            Icon(Icons.Filled.Remove, "Предыдущий замер")
                        }
                        ReviewScrubber(
                            progress = index.toFloat() / recorded.lastIndex,
                            label = Fmt.timeSec(point.tsUtcMs), stops = emptyList(),
                            onChange = { sample = (it * recorded.lastIndex).roundToInt().coerceIn(recorded.indices) },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton({ sample = sample?.plus(1)?.coerceAtMost(recorded.lastIndex) }, enabled = index < recorded.lastIndex) {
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
