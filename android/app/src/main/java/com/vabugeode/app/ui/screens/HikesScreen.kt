package com.vabugeode.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.achievements.AchievementCatalog
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.components.Waiting
import com.vabugeode.app.ui.components.drawPixelTrace
import com.vabugeode.app.ui.components.pixelTraceStep
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val startDateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))
private fun HikeSummary.startDate() = startDateFormat.format(Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()))
private fun HikeSummary.defaultTitle() = "Поход ${number ?: startDate()}"
private fun HikeSummary.id() = "$device|$hike"
private fun HikeSummary.title() = name?.takeIf { it.isNotBlank() } ?: defaultTitle()

private fun HikeSummary.headingDate(completed: Boolean): String {
    if (!completed) return startDate()
    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
    val finish = Instant.ofEpochMilli((completedAtMs ?: endMs).coerceAtLeast(startMs)).atZone(zone).toLocalDate()
    return when {
        start == finish -> startDateFormat.format(start)
        start.year == finish.year && start.month == finish.month -> "${start.dayOfMonth}–${startDateFormat.format(finish)}"
        start.year == finish.year -> "${Fmt.dayMonth(startMs)} — ${startDateFormat.format(finish)}"
        else -> "${startDateFormat.format(start)} — ${startDateFormat.format(finish)}"
    }
}

private data class HikeLabel(val text: String, val color: Color, val lamp: Boolean? = null)

private fun HikeSummary.label(current: Boolean): HikeLabel? = when {
    demo -> HikeLabel("Эмулятор", Palette.TextDim, lamp = false)
    phase == HikeStateMsg.ENDED -> HikeLabel("Завершён", Palette.TextDim)
    phase == HikeStateMsg.RECOVERY -> HikeLabel("Прерван", Palette.Warn, lamp = true)
    current -> HikeLabel("Последняя запись", Palette.Geo, lamp = true)
    else -> null
}

private fun HikeSummary.timeLabels(): Pair<String, String> {
    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
    val end = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate()
    return when {
        start == end -> Fmt.time(startMs) to Fmt.time(endMs)
        start.year != end.year -> Fmt.dateTime(startMs) to Fmt.dateTime(endMs)
        else -> "${Fmt.dayMonth(startMs)}, ${Fmt.time(startMs)}" to "${Fmt.dayMonth(endMs)}, ${Fmt.time(endMs)}"
    }
}

/** Вкладка «Походы»: список сохранённых в телефоне походов и экран одного похода. */
@Composable
fun HikesScreen(vm: AppViewModel, contentPadding: PaddingValues, onAchievements:()->Unit={}) {
    val hikes by vm.hikes.collectAsStateWithLifecycle()
    val achievements by vm.achievements.progress.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var demoExpanded by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val list = hikes ?: return Waiting(contentPadding, "Читаем базу походов")
    val (recorded, demo) = remember(list) { list.partition { !it.demo } }
    val showDemo = demoExpanded ?: recorded.isEmpty()
    val open = openId?.let { id -> list.firstOrNull { it.id() == id } }
    if (open != null) {
        BackHandler { openId = null }
        HikeDetail(vm, open, contentPadding) { openId = null }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Мои походы", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                TextButton(onClick = onAchievements) {
                    Text("Полевой архив · ${achievements.count { it.unlocked }}/${AchievementCatalog.total}")
                }
            }
        }
        if (recorded.isEmpty()) item {
            Text("Сохранённых походов с прибора пока нет.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
        items(recorded, key = { it.id() }) { hike ->
            HikeCard(hike) { openId = hike.id() }
        }
        if (demo.isNotEmpty()) item {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp)
                    .clickable(role = Role.Button, onClick = { demoExpanded = !showDemo })
                    .semantics { stateDescription = if (showDemo) "Развёрнуты" else "Свёрнуты" }
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Демо-походы", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
                Icon(
                    if (showDemo) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Palette.TextDim,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (showDemo) items(demo, key = { it.id() }) { hike ->
            HikeCard(hike) { openId = hike.id() }
        }
    }
}

@Composable
private fun HikeCard(h: HikeSummary, onClick: () -> Unit) {
    val hasTrack = h.preview.isNotEmpty()
    val elapsed = ((h.completedAtMs ?: h.endMs) - h.startMs).coerceAtLeast(0)
    val hours = elapsed / 3_600_000L
    val duration = if (hours >= 24) "${hours / 24} д ${hours % 24} ч" else Fmt.duration(elapsed)
    val distance = Fmt.num(h.km)
    val distanceSize = when {
        distance.length > 5 -> 34.sp
        h.demo -> 36.sp
        else -> 41.sp
    }
    val date = if (h.demo && hasTrack) Fmt.dayMonth(h.startMs) else h.startDate()
    val previewHeight = if (h.demo) 72.dp else 88.dp
    val leftWeight = if (h.demo && hasTrack) 0.85f else 1.13f
    val frameAccent = if (h.demo) Palette.Outline else Palette.Geo
    Row(
        Modifier.fillMaxWidth().readingPanelSurface(frameAccent).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = if (h.demo) 52.dp else 80.dp).padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (hasTrack) {
            RouteThumbnail(h, Modifier.weight(leftWeight).height(previewHeight))
        } else {
            Column(Modifier.weight(leftWeight).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                HikeCardHeading(h, date)
                Text("Без трека", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
            }
        }
        VerticalDivider(Modifier.height(if (hasTrack) previewHeight else 46.dp), color = Palette.Outline)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (hasTrack) HikeCardHeading(h, date)
            BigValue(distance, "км", Palette.Geo, size = distanceSize)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Timer, null, tint = Palette.TextDim, modifier = Modifier.size(14.dp))
                Text(duration, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Palette.TextDim,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun HikeCardHeading(h: HikeSummary, date: String) {
    Text(
        h.title(), style = if (h.demo) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
        color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Text(date, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
}

@Composable
private fun RouteThumbnail(h: HikeSummary, modifier: Modifier) {
    val points = remember(h.preview) { h.preview.flatten() }
    val background = if (h.demo) Palette.Surface else Palette.SurfaceHigh
    Box(modifier.background(background).border(1.dp, Palette.Outline).drawWithCache {
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val inset = 7.dp.toPx()
        val scale = minOf(
            (size.width - 2 * inset) / (maxX - minX).coerceAtLeast(Float.MIN_VALUE),
            (size.height - 2 * inset) / (maxY - minY).coerceAtLeast(Float.MIN_VALUE),
        )
        val x0 = size.width / 2 - (maxX + minX) * scale / 2
        val y0 = size.height / 2 - (maxY + minY) * scale / 2
        val pixel = pixelTraceStep.toPx()
        fun gridX(x: Float) = ((x0 + x * scale) / pixel).roundToInt()
        fun gridY(y: Float) = ((y0 + y * scale) / pixel).roundToInt()
        val path = Path()
        for (segment in h.preview) {
            var x = gridX(segment.first().x)
            var y = gridY(segment.first().y)
            path.moveTo(x * pixel, y * pixel)
            for (point in segment.drop(1)) {
                val nextX = gridX(point.x)
                val nextY = gridY(point.y)
                val dx = nextX - x
                val dy = nextY - y
                val steps = maxOf(abs(dx), abs(dy))
                var previousY = y
                for (step in 1..steps) {
                    val xx = x + (dx.toFloat() * step / steps).roundToInt()
                    val yy = y + (dy.toFloat() * step / steps).roundToInt()
                    path.lineTo(xx * pixel, previousY * pixel)
                    path.lineTo(xx * pixel, yy * pixel)
                    previousY = yy
                }
                x = nextX
                y = nextY
            }
        }
        val grid = Palette.Geo.copy(alpha = if (h.demo) 0.055f else 0.09f)
        val gridStroke = 0.7.dp.toPx()
        onDrawBehind {
            for (cell in 1..13) {
                val x = size.width * cell / 14
                drawLine(grid, Offset(x, 0f), Offset(x, size.height), gridStroke)
            }
            for (cell in 1..5) {
                val y = size.height * cell / 6
                drawLine(grid, Offset(0f, y), Offset(size.width, y), gridStroke)
            }
            drawPixelTrace(path, Palette.Geo)
        }
    })
}

@Composable
private fun HikeStatus(label: HikeLabel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        label.lamp?.let { SignalLamp(label.color, lit = it) }
        Text(label.text, style = MaterialTheme.typography.labelMedium, color = label.color)
    }
}

@Composable
private fun HikeMetrics(h: HikeSummary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            SectionLabel("Расстояние")
            BigValue(Fmt.num(h.km), "км", Palette.Geo)
        }
        Column(Modifier.weight(1f)) {
            SectionLabel("Длительность")
            Spacer(Modifier.height(6.dp))
            Text(Fmt.duration(h.endMs - h.startMs), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        }
    }
}

@Composable
private fun HikeTimes(h: HikeSummary) {
    val (start, end) = h.timeLabels()
    Column {
        HikeField("Начало", start)
        HikeField("Последний замер", end)
    }
}

@Composable
private fun HikeField(label: String, value: String, color: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        Text(value, Modifier.weight(1.25f), style = MaterialTheme.typography.bodyMedium, color = color, textAlign = TextAlign.End)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HikeDetail(vm: AppViewModel, h: HikeSummary, contentPadding: PaddingValues, onClose: () -> Unit) {
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val protected=selected.any{it.device==h.device&&it.hike==h.hike}
    // Перечитываем, когда в текущий поход дописались точки
    val data by produceState<Pair<List<TrackPoint>, List<Mark>>?>(null, h.device, h.hike, h.points) {
        value = vm.loadHike(h.device, h.hike)
    }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var fromSd by remember(h.device, h.hike) { mutableStateOf(!h.demo) }
    val currentStart by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val pdr by vm.pdrSettings.collectAsStateWithLifecycle()
    val current = vm.repo.currentTransport.key == h.device && currentStart == h.hike * 1000
    val completed = h.phase == HikeStateMsg.ENDED || h.phase == null && !current
    val headerButtonSize = 48.dp
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 26.sp)
    val titleInset = with(LocalDensity.current) { ((headerButtonSize - titleStyle.lineHeight.toDp()) / 2).coerceAtLeast(0.dp) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Top) {
            IconButton(onClick = onClose, modifier = Modifier.size(headerButtonSize)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к походам", Modifier.size(20.dp), tint = Palette.TextDim)
            }
            Column(
                Modifier.weight(1f).padding(start = 4.dp, top = titleInset, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(h.title(), style = titleStyle, color = Palette.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        h.headingDate(completed), Modifier.weight(1f, fill = false).alignByBaseline(),
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
                    )
                    if (completed) {
                        Text("· завершён", Modifier.alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    }
                }
                if (!completed) h.label(current)?.let { HikeStatus(it) }
            }
            IconButton(onClick = { rename = true }, modifier = Modifier.size(headerButtonSize)) {
                Icon(Icons.Filled.Edit, "Переименовать поход", Modifier.size(20.dp), tint = Palette.Geo)
            }
        }

        if (completed) CompletedHikeReview(h, data, pdr.strideCm / 100.0)

        Panel(title = if (completed) "Запись" else null, fill = Palette.Surface) {
            if (completed) h.label(current)?.let { HikeStatus(it) }
            else {
                HikeMetrics(h)
                Spacer(Modifier.height(6.dp))
            }
            HikeTimes(h)
            h.completedAtMs?.let { HikeField("Завершение", Fmt.dateTime(it)) }
            Spacer(Modifier.height(6.dp))
            HikeField("Температура", "${Fmt.num(h.tempMin)} … ${Fmt.num(h.tempMax)} °C", Palette.Temp)
            HikeField("Метки", "${h.marks}")
            HikeField("Точек записано", "${h.points}")
            if (h.spoofPoints > 0) HikeField("Подозрение на подмену", "${h.spoofPoints} точек", Palette.Warn)
        }

        if (!current && !protected) TermButton("✕ Удалить", Palette.Bad) { delete = true }
        if (!h.demo) HikeStatisticsControl(vm, h)
        if (current) {
            HikeControls(vm.repo)
            if(!protected)Text("Последняя запись устройства защищена от удаления до следующего похода.", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        }

        data?.first?.count {it.uncertain}?.takeIf{it>0}?.let { Text("Непроверенных GPS-точек: $it. Они сохранены отдельно и не входят в достоверную геометрию.",color=Palette.Warn) }
        val d = data
        if (d == null) {
            if (!completed) Text("Загрузка…", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        } else {
            val (track, marks) = d
            if (!completed) {
                Panel(accent = Palette.Outline, title = "Трек", padding = PaddingValues(start = 0.dp, end = 0.dp, top = 6.dp, bottom = 8.dp)) {
                    TrackMap(track, marks, Modifier.fillMaxWidth().height(320.dp), insideScrollablePage = true)
                    Row(Modifier.padding(horizontal = 12.dp)) { MapLegend(track.count { it.spoof }) }
                }
                if (track.size >= 2) {
                    val sun = remember(h.hike, track.size) {
                        track.firstOrNull { !it.lat.isNaN() }?.let { p -> SunSchedule.compute(h.startMs, h.endMs, p.lat, p.lon) }
                    }
                    ChartsBody(track, h.startMs, sun, "Закат и температура")
                }
            }
            SectionLabel("Метки | ${marks.size}", Modifier.padding(top = 4.dp))
            Column { marks.forEach { MarkLine(it, h.startMs) } }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (rename) {
        var text by remember { mutableStateOf(h.name ?: "") }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Название похода") },
            text = {
                OutlinedTextField(text, { text = it }, placeholder = { Text(h.defaultTitle()) }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { vm.renameHike(h, text); rename = false }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Отмена") } },
        )
    }
    if (delete && !protected) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text("Удалить поход?") },
            text = { Column {
                Text("Удалить «${h.title()}»? Отменить удаление нельзя.")
                if (!h.demo) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = fromSd, onCheckedChange = { fromSd = it }, enabled = !busy)
                    Text("Также удалить трек и метки с SD гаджета")
                }
                if (fromSd && (vm.repo.currentTransport.key != h.device || link != com.vabugeode.app.model.LinkState.CONNECTED))
                    Text("Подключите тот гаджет, который записал поход.", color = Palette.Warn)
                if (!fromSd) Text("Копия на SD останется.")
            } },
            confirmButton = {
                TextButton(enabled = !busy && !current && (!fromSd ||
                    (vm.repo.currentTransport.key == h.device && link == com.vabugeode.app.model.LinkState.CONNECTED)),
                    onClick = { vm.deleteHike(h, fromSd) { delete = false; onClose() } }) { Text(if (busy) "Удаление…" else "Удалить", color = Palette.Bad) }
            },
            dismissButton = { TextButton(onClick = { delete = false }) { Text("Отмена") } },
        )
    }

}
