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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.achievements.AchievementCatalog
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SignalLamp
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
internal fun HikesScreen(
    vm: AppViewModel,
    contentPadding: PaddingValues,
    openId: String?,
    onOpenHike: (String?) -> Unit,
    batch: Set<String>,
    onAchievements: () -> Unit,
) {
    val hikes by vm.hikes.collectAsStateWithLifecycle()
    val pending by vm.pendingDeletions.collectAsStateWithLifecycle()
    val deletions = remember(pending) { pending.associate { "${it.device}|${it.hike}" to it.sending } }
    val achievements by vm.achievements.progress.collectAsStateWithLifecycle()
    var demoExpanded by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val list = hikes ?: return Waiting(contentPadding, "Читаем базу походов")
    val (recorded, demo) = remember(list) { list.partition { !it.demo } }
    val showDemo = demoExpanded ?: recorded.isEmpty()
    val open = openId?.let { id -> list.firstOrNull { it.id() == id } }
    LaunchedEffect(openId, open) {
        if (openId != null && open == null) onOpenHike(null)
    }
    if (open != null) {
        BackHandler { onOpenHike(null) }
        key(open.device, open.hike) {
            HikeDetail(vm, open, contentPadding, deletions[open.id()]) { onOpenHike(null) }
        }
        return
    }

    val newHikes = remember(list, batch) { if (batch.isEmpty()) emptyList() else list.filter { it.id() in batch } }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(batch) { if (batch.isNotEmpty()) scroll.scrollToItem(0) }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (newHikes.size > 1) item { ArchiveReview(newHikes) }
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
            HikeCard(hike, hike.id() in deletions) { onOpenHike(hike.id()) }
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
            HikeCard(hike, hike.id() in deletions) { onOpenHike(hike.id()) }
        }
    }
}

@Composable
private fun HikeCard(h: HikeSummary, pending: Boolean, onClick: () -> Unit) {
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
                HikeCardHeading(h, date, pending)
                Text("Без трека", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
            }
        }
        VerticalDivider(Modifier.height(if (hasTrack) previewHeight else 46.dp), color = Palette.Outline)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (hasTrack) HikeCardHeading(h, date, pending)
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
private fun HikeCardHeading(h: HikeSummary, date: String, pending: Boolean) {
    Text(
        h.title(), style = if (h.demo) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
        color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Text(date, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    if (pending) Text("Ожидает удаления", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
    if (h.device.startsWith("restored:")) {
        Text("Из копии · только на телефоне", style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
    }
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
private fun HikeDetail(vm: AppViewModel, h: HikeSummary, contentPadding: PaddingValues, deletionSending: Boolean?, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val note = remember(h.device, h.hike) { if (h.demo) null else HikeNote(context, h) }
    val photo = remember(h.device, h.hike) { if (h.demo) null else JournalPhoto(context, h) }
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val protected=selected.any{it.device==h.device&&it.hike==h.hike}
    // Перечитываем, когда в текущий поход дописались точки
    val data by produceState<Pair<List<TrackPoint>, List<Mark>>?>(null, h.device, h.hike, h.points, h.endMs, h.marks) {
        value = vm.loadHike(h.device, h.hike)
    }
    var menu by remember { mutableStateOf(false) }
    var info by rememberSaveable { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val currentStart by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val pdr by vm.pdrSettings.collectAsStateWithLifecycle()
    val current = vm.repo.currentTransport.key == h.device && currentStart == h.hike * 1000
    val completed = h.phase == HikeStateMsg.ENDED || h.phase == null && !current
    val paused = if (current && h.phase == HikeStateMsg.ACTIVE) {
        val status by vm.repo.status.collectAsStateWithLifecycle()
        val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
        fresh && status?.recording == false
    } else false
    val headerButtonSize = 48.dp
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 29.sp)
    val titleInset = with(LocalDensity.current) { ((headerButtonSize - titleStyle.lineHeight.toDp()) / 2).coerceAtLeast(0.dp) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(key(completed) { rememberScrollState() })
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(h.title(), Modifier.weight(1f).padding(top = titleInset), style = titleStyle, color = Palette.Text)
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(headerButtonSize)) {
                        Icon(Icons.Filled.MoreVert, "Действия с походом", tint = Palette.TextDim)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Palette.SurfaceHigh) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Edit, null, tint = Palette.Geo) },
                            text = { Text("Переименовать поход", color = Palette.Text) },
                            onClick = { menu = false; rename = true },
                        )
                        if (!current && !protected && deletionSending == null) DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, null, tint = Palette.Bad) },
                            text = { Text("Удалить поход", color = Palette.Bad) },
                            onClick = { menu = false; delete = true },
                        )
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(h.headingDate(completed), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                Text(
                    when {
                        completed -> "· завершён"
                        h.phase == HikeStateMsg.RECOVERY -> "· прерван"
                        paused -> "· на паузе"
                        h.phase == HikeStateMsg.ACTIVE -> "· в процессе"
                        else -> "· не завершён"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (h.phase == HikeStateMsg.RECOVERY) Palette.Warn else Palette.TextDim,
                )
            }
        }

        if (h.device.startsWith("restored:")) Text("Из копии · только на телефоне", color = Palette.TextDim)
        if (deletionSending != null) {
            Panel(fill = Palette.Surface) {
                Text(if (deletionSending) "Ждём подтверждения удаления от Полимера"
                    else "Поход будет удалён при подключении Полимера", color = Palette.Warn)
                if (!deletionSending) TextButton(onClick = { vm.cancelDeletion(h) }) {
                    Text("Отменить удаление")
                }
            }
        }
        HikeDetailsReview(h, data, pdr.strideCm / 100.0, completed,
            afterSummary = {
                if (current && !completed) HikeControls(vm.repo, compactOnHome = h.phase == HikeStateMsg.ACTIVE)
            },
            compare = { if (protected && completed) ComparePanel(vm, h) },
            journal = {
                if (note != null && photo != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        JournalNoteButton(note, Modifier.weight(1f))
                        JournalPhotoButton(photo)
                    }
                }
            },
        )
        if (LocalFinishStage.current != FinishStage.DONE) return@Column
        if (protected && completed) HikeBadges(vm, h)
        if (completed) HikePostcardButton(h, data?.first)
        if (!h.demo && deletionSending == null) HikeStatisticsControl(vm, h)
        TextButton(onClick = { info = !info }) {
            Text(if (info) "Скрыть сведения" else "Сведения о записи")
        }
        if (info) Panel(title = "Запись", fill = Palette.Surface) {
            if (completed || h.demo) h.label(current)?.let { HikeStatus(it) }
            HikeTimes(h)
            h.completedAtMs?.let { HikeField("Завершение", Fmt.dateTime(it)) }
            Spacer(Modifier.height(6.dp))
            HikeField("Температура", "${Fmt.num(h.tempMin)} … ${Fmt.num(h.tempMax)} °C", Palette.Temp)
            HikeField("Метки", "${data?.second?.size ?: h.marks}")
            HikeField("Точек записано", "${h.points}")
        }

        if (current) {
            if (completed) HikeControls(vm.repo, allowStart = false)
            if(!protected)Text("Последняя запись устройства защищена от удаления до следующего похода.", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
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
    if (delete && !protected && !current && deletionSending == null) {
        val connected = vm.repo.currentTransport.key == h.device && link == com.vabugeode.app.model.LinkState.CONNECTED
        DeleteHikeSheet(
            h, busy, connected, !note?.read().isNullOrEmpty(), photo?.read() != null,
            onDismiss = { delete = false },
        ) {
            delete = false
            vm.deleteHike(h, onClose)
        }
    }
}

@Composable
private fun DeleteHikeSheet(
    hike: HikeSummary, busy: Boolean, connected: Boolean, hasNote: Boolean, hasPhoto: Boolean,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    val local = hike.device.startsWith("restored:")
    val narrow = LocalConfiguration.current.screenWidthDp < 348
    HikeConfirmationSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.DeleteOutline, null, tint = Palette.Bad)
            Text("Удалить поход?", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(hike.title(), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
            Text("${Fmt.dateTime(hike.startMs)}  ·  ${Fmt.num(hike.km)} км",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        Text(when {
            local -> "Копия похода будет удалена с телефона. Отменить удаление нельзя."
            connected -> "Поход и его метки будут удалены с Полимера и телефона. Отменить удаление нельзя."
            else -> "При следующем подключении этого Полимера поход и метки удалятся с прибора и телефона. До отправки команды удаление можно отменить в походе."
        }, style = MaterialTheme.typography.bodyMedium)
        if (hasNote) Text("Заметка тоже будет удалена.", color = Palette.Warn)
        if (hasPhoto) Text("Фотография останется в галерее.", color = Palette.TextDim)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompactHikeButton("Отмена", Icons.Filled.Close, Palette.Geo, !busy, narrow, Modifier.weight(1f), onDismiss)
            CompactHikeButton(
                if (busy) "Удаление…" else "Удалить", Icons.Filled.DeleteOutline, Palette.Bad,
                !busy, narrow, Modifier.weight(1f), onConfirm,
            )
        }
    }
}
