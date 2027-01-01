package com.vabugeode.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.Waiting
import com.vabugeode.app.ui.components.drawPixelTrace
import com.vabugeode.app.ui.components.pixelTraceStep
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.frameAction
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

/** Вкладка «Походы»: список сохранённых в телефоне походов и экран одного похода. */
@Composable
internal fun HikesScreen(
    vm: AppViewModel,
    contentPadding: PaddingValues,
    openId: String?,
    onOpenHike: (String?) -> Unit,
    batch: Set<String>,
    scroll: LazyListState,
    localArchive: Boolean,
) {
    val hikes by vm.hikes.collectAsStateWithLifecycle()
    val pending by vm.pendingDeletions.collectAsStateWithLifecycle()
    val deletions = remember(pending) { pending.associate { "${it.device}|${it.hike}" to it.sending } }
    var demoExpanded by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val list = hikes ?: return Waiting(contentPadding, "Читаем базу походов")
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    // Restore the filter and list position without reopening the keyboard.
    var focusSearch by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ArchiveFilter.ALL) }
    val searching = query.isNotBlank() || filter != ArchiveFilter.ALL
    val zone = ZoneId.systemDefault()
    val filtered = remember(list, filter) { list.filter(filter::accepts) }
    val matches = archiveMatches(filtered, if (openId == null) query else "")
    val (recorded, demo) = remember(filtered, query, matches, zone) {
        val lookup = ArchiveQuery(query, zone)
        filtered.filter { lookup.matches(it, it.title()) || matches?.source(it) != null }.partition { !it.demo }
    }
    val showDemo = searching || (demoExpanded ?: recorded.isEmpty())
    val scope = rememberCoroutineScope()
    val thumbnails = remember { ImprintThumbnails() }
    var selectedMode by rememberSaveable { mutableStateOf(MemoryMode.LIST) }
    val archiveState = rememberSaveableStateHolder()
    val open = openId?.let { id -> list.firstOrNull { it.id() == id } }
    LaunchedEffect(openId, open) {
        if (openId != null && open == null) onOpenHike(null)
    }
    if (open != null) {
        BackHandler { onOpenHike(null) }
        key(open.device, open.hike) {
            HikeDetail(vm, open, contentPadding, deletions[open.id()], thumbnails.clock) { onOpenHike(null) }
        }
        return
    }

    thumbnails.clock.Tick(scroll)
    val focus = LocalFocusManager.current
    fun closeSearch() {
        focus.clearFocus()
        query = ""
        filter = ArchiveFilter.ALL
        searchOpen = false
        focusSearch = false
    }
    BackHandler(enabled = searchOpen) { closeSearch() }
    // Search, arrival batches and cancellation of pending deletions retain the original list UX.
    val showModes = !searchOpen && list.isNotEmpty()
    val mode = if (showModes) selectedMode else MemoryMode.LIST
    val currentStart by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val currentKey = currentStart?.let { "${vm.repo.currentTransport.key}|${it / 1000}" }
    val showSeed = !localArchive &&
        (mode == MemoryMode.LIST || mode == MemoryMode.ALBUM)
    val seed = if (showSeed) currentMemorySeed(list, vm.repo.currentTransport.key, currentStart)
        ?.takeUnless { it.id() in deletions }
        ?.takeIf { !searchOpen || it in recorded || it in demo && showDemo } else null
    val demoRows = remember(seed, demo) { if (seed != null) demo.filterNot { it.id() == seed.id() } else demo }
    val archiveEntries = remember(list, deletions, currentKey, zone, mode) {
        if (mode == MemoryMode.LIST) emptyList()
        else memoryEntries(list, deletions.keys, currentKey, zone, calendar = mode == MemoryMode.CALENDAR)
    }
    val columns = when {
        LocalDensity.current.fontScale > 1.65f -> 1
        LocalConfiguration.current.screenWidthDp >= 520 -> 3
        else -> 2
    }
    BackHandler(enabled = mode != MemoryMode.LIST) {
        selectedMode = MemoryMode.LIST
        scope.launch { scroll.scrollToItem(0) }
    }
    val newHikes = remember(list, batch) { if (batch.isEmpty()) emptyList() else list.filter { it.id() in batch } }
    val months = remember(recorded, zone, seed) {
        val month = DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))
        recorded.filterNot { seed != null && it.id() == seed.id() }
            .groupBy { month.format(Instant.ofEpochMilli(it.startMs).atZone(zone)) }
    }
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        if (newHikes.isNotEmpty() && (scroll.canScrollBackward || searching)) {
            TextButton(
                onClick = {
                    closeSearch()
                    val arrived = newHikes.singleOrNull()
                    if (arrived != null) onOpenHike(arrived.id())
                    else scope.launch { scroll.scrollToItem(0) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Новые походы · ${newHikes.size} ↑") }
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag("hike-list"),
            state = scroll,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (newHikes.size > 1 && !searching) item("batch") { ArchiveReview(newHikes) }
            item("history-header") {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Мои походы", Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                    if (!searchOpen && list.isNotEmpty()) {
                        ArchiveTotalsButton(list, { it.title() }) { onOpenHike(it.id()) }
                    }
                    if (list.isNotEmpty() || searchOpen) {
                        IconButton(
                            onClick = {
                                if (searchOpen) closeSearch() else {
                                    searchOpen = true
                                    focusSearch = true
                                }
                            },
                            modifier = Modifier.size(48.dp).testTag("hike-search-toggle"),
                            colors = IconButtonDefaults.iconButtonColors(contentColor = Palette.Geo),
                        ) {
                            Icon(if (searchOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.Search,
                                if (searchOpen) "Закрыть поиск" else "Поиск походов", Modifier.size(22.dp))
                        }
                    }
                }
                if (searchOpen) {
                    val requester = remember { FocusRequester() }
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(requester),
                        singleLine = true, shape = RoundedCornerShape(7.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Palette.Geo.copy(alpha = .56f),
                            unfocusedBorderColor = Palette.Outline,
                            focusedContainerColor = Palette.Surface,
                            unfocusedContainerColor = Palette.Surface,
                        ),
                        leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = Palette.TextDim) },
                        placeholder = { Text("Название или дата", style = MaterialTheme.typography.bodyMedium) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        trailingIcon = if (query.isEmpty()) null else ({
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, "Очистить поиск", tint = Palette.Geo)
                            }
                        }),
                    )
                    ArchiveFilters(filter) {
                        focus.clearFocus()
                        filter = it
                    }
                    Text(
                        when {
                            !searching -> "Заметки, метки и любой день пути (ДД.ММ)"
                            matches == null -> "Поиск в заметках и метках…"
                            matches.incomplete -> "Часть заметок или меток недоступна"
                            recorded.isEmpty() && demo.isEmpty() -> "Походы не найдены"
                            demo.isNotEmpty() -> "Походов · ${recorded.size} · демо · ${demo.size}"
                            else -> "Найдено походов · ${recorded.size}"
                        },
                        modifier = Modifier.padding(start = 4.dp, top = 5.dp, bottom = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (matches?.incomplete == true) Palette.Warn else Palette.TextDim,
                    )
                    LaunchedEffect(focusSearch) {
                        if (focusSearch) {
                            requester.requestFocus()
                            focusSearch = false
                        }
                    }
                }
            }
            if (showModes) item("memory-tabs") {
                MemoryTabs(mode) {
                    selectedMode = it
                    scope.launch { scroll.scrollToItem(0) }
                }
            }
            if (seed != null) item("memory-seed-" + seed.id()) {
                MemorySeedCard(seed, vm, scroll, thumbnails, onOpenHike, match = matches?.source(seed))
            }
            if (mode != MemoryMode.LIST) {
                if (archiveEntries.firstOrNull()?.hike?.demo == true) {
                    item("memory-demo") { SectionLabel("Демо-походы") }
                }
                if (archiveEntries.isEmpty()) {
                    item("memory-none") {
                        val message = if (mode == MemoryMode.CALENDAR) "Здесь появятся завершённые походы."
                            else "Здесь появятся завершённые походы с замерами."
                        Text(message, Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                    }
                } else if (mode == MemoryMode.ALBUM) {
                    memoryAlbum(archiveEntries, thumbnails, onOpenHike, columns)
                } else {
                    item("memory-" + mode.name) {
                        archiveState.SaveableStateProvider(mode.name) {
                            when (mode) {
                                MemoryMode.CALENDAR -> MemoryCalendar(archiveEntries, thumbnails, onOpenHike)
                                MemoryMode.COMPARE -> MemoryCompare(archiveEntries, thumbnails, onOpenHike)
                                MemoryMode.SEASON -> MemorySeason(archiveEntries, thumbnails, onOpenHike)
                                else -> Unit
                            }
                        }
                    }
                }
                return@LazyColumn
            }
            if (localArchive) item("local-backups") { BackupPanel(localArchive = true) }
            if (!searching && recorded.isEmpty() && seed == null) item("empty") {
                Text(when {
                    localArchive -> "На телефоне пока нет походов. Выберите файл .polymer, чтобы восстановить их."
                    else -> "Сохранённых походов с прибора пока нет."
                },
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
            months.forEach { (month, hikes) ->
                if (months.size > 1 && recorded.size >= 6) item("month-$month") { SectionLabel(month) }
                items(hikes, key = { it.id() }) { hike ->
                    HikeListEntry(vm, hike, deletions[hike.id()], thumbnails, searching, matches?.source(hike), onOpenHike)
                }
            }
            if (demoRows.isNotEmpty() && searching) item("demo-search") { SectionLabel("Демо-походы") }
            if (demoRows.isNotEmpty() && !searching) item("demo") {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .quietClick { demoExpanded = !showDemo }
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
            if (showDemo) items(demoRows, key = { it.id() }) { hike ->
                HikeListEntry(vm, hike, deletions[hike.id()], thumbnails, searching, matches?.source(hike), onOpenHike)
            }
        }
    }
}

@Composable
private fun HikeListEntry(
    vm: AppViewModel, hike: HikeSummary, sending: Boolean?, thumbnails: ImprintThumbnails,
    searching: Boolean, match: String?, onOpen: (String) -> Unit,
) {
    Column {
        val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
        val current = vm.repo.currentTransport.key == hike.device && start == hike.hike * 1000
        HikeCard(hike, sending != null, current, thumbnails, searching, match) { onOpen(hike.id()) }
        if (sending == false) {
            TextButton(onClick = { vm.cancelDeletion(hike) }, modifier = Modifier.fillMaxWidth()) {
                Text("Отменить удаление")
            }
        }
    }
}

@Composable
private fun HikeCard(
    h: HikeSummary, pending: Boolean, current: Boolean, thumbnails: ImprintThumbnails,
    searching: Boolean, match: String?, onClick: () -> Unit,
) {
    val print = h.imprint?.takeIf { h.phase == HikeStateMsg.ENDED || h.phase == null && !current }
    val hasTrack = h.preview.isNotEmpty()
    val unfinished = h.phase == HikeStateMsg.ACTIVE || h.phase == HikeStateMsg.RECOVERY ||
        h.phase == null && current && h.completedAtMs == null
    val hasPreview = unfinished || print != null || hasTrack
    val thumbnail: @Composable (Modifier) -> Unit = { modifier ->
        when {
            unfinished -> SavedMemorySeed(h.imprint, thumbnails, modifier)
            print != null -> {
                val art = rememberImprintArt(print, thumbnails)
                if (art != null) thumbnails.clock.Miniature(h.id(), art, modifier.testTag("archive-imprint"))
                else Spacer(modifier.testTag("archive-imprint-loading"))
            }
            hasTrack -> RouteThumbnail(h, modifier)
        }
    }
    val elapsed = ((h.completedAtMs ?: h.endMs) - h.startMs).coerceAtLeast(0)
    val hours = elapsed / 3_600_000L
    val duration = if (hours >= 24) "${hours / 24} д ${hours % 24} ч" else Fmt.duration(elapsed)
    val distance = h.archiveDistance()?.let { Fmt.num(it) } ?: "—"
    val width = LocalConfiguration.current.screenWidthDp
    val compact = searching && width in 320..349
    val large = LocalDensity.current.fontScale > 1.25f || width < 350 && !compact
    val distanceSize = with(LocalDensity.current) {
        when {
            distance.length > 5 || large -> 32.dp
            h.demo -> 36.dp
            else -> 41.dp
        }.toSp()
    }
    val date = if (h.demo && hasPreview) Fmt.dayMonth(h.startMs) else h.startDate()
    val previewHeight = when {
        print != null -> if (h.demo) 88.dp else 101.dp
        h.demo -> 72.dp
        else -> 88.dp
    }
    val leftWeight = if (compact && hasPreview) .64f else if (h.demo && hasPreview) .85f else if (print != null) .90f else 1.13f
    val frameAccent = if (h.demo) Palette.Outline else Palette.Geo
    Row(
        Modifier.fillMaxWidth().readingPanelSurface(frameAccent).clip(RoundedCornerShape(7.dp))
            .frameAction(Palette.Geo, onClick = onClick)
            .heightIn(min = if (h.demo) 52.dp else 80.dp).padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (large) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HikeCardHeading(h, h.startDate(), pending, match)
                if (hasPreview) thumbnail(Modifier.fillMaxWidth().height(previewHeight))
                else Text("Без трека", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
                BigValue(distance, "км", Palette.Geo, size = distanceSize)
                Text(duration, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.TextDim)
            return@Row
        }
        if (hasPreview) {
            thumbnail(Modifier.weight(leftWeight).height(previewHeight))
        } else {
            Column(Modifier.weight(leftWeight).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                HikeCardHeading(h, date, pending, match)
                Text("Без трека", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
            }
        }
        VerticalDivider(Modifier.height(if (hasPreview) previewHeight else 46.dp), color = Palette.Outline)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (hasPreview) HikeCardHeading(h, date, pending, match)
            BigValue(distance, "км", Palette.Geo, size = distanceSize)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Timer, null, tint = Palette.TextDim, modifier = Modifier.size(14.dp))
                Text(duration, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun HikeCardHeading(h: HikeSummary, date: String, pending: Boolean, match: String?) {
    Text(
        h.title(), style = if (h.demo) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
        color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Text(date, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    if (match != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, Modifier.size(14.dp), tint = Palette.Geo)
            Text(match, style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
        }
    }
    if (h.phase == HikeStateMsg.ACTIVE || h.phase == HikeStateMsg.RECOVERY) {
        Text(if (h.phase == HikeStateMsg.RECOVERY) "Запись прервана" else "Без финиша",
            style = MaterialTheme.typography.labelSmall, color = Palette.Warn)
    }
    if (pending) Text("Ожидает удаления", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
    if (h.localOnly) {
        Text(if (h.remoteDeleted) "Удалён с прибора · сохранён на телефоне" else "Из копии · только на телефоне", style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
    }
}

@Composable
internal fun RouteThumbnail(h: HikeSummary, modifier: Modifier) {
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
private fun SavedJournal(note: HikeNote, photo: JournalPhoto) {
    var text by remember(note) { mutableStateOf(note.read()) }
    var image by remember(photo) { mutableStateOf(photo.read()) }
    if (text.isEmpty() && image == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (text.isNotEmpty()) JournalNoteButton(note, text, Modifier.weight(1f)) { text = it }
        image?.let { uri -> JournalPhotoButton(photo, uri) { image = it } }
    }
}

@Composable
private fun HikeMenuAction(
    label: String,
    remove: Boolean = false,
    icon: ImageVector = if (remove) Icons.Filled.DeleteOutline else Icons.Filled.Edit,
    onClick: () -> Unit,
) {
    val accent = if (remove) Palette.Bad else Palette.Geo
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp))
            .frameAction(accent, shape = RoundedCornerShape(6.dp), onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null,
            Modifier.background(accent.copy(alpha = .1f), CircleShape).padding(7.dp).size(18.dp), tint = accent)
        Text(label, color = if (remove) Palette.BadText else Palette.Text,
            style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HikeDetail(
    vm: AppViewModel, h: HikeSummary, contentPadding: PaddingValues, deletionSending: Boolean?,
    clock: ImprintClock, onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val note = remember(h.device, h.hike) { if (h.demo) null else HikeNote(context, h) }
    val photo = remember(h.device, h.hike) { if (h.demo) null else JournalPhoto(context, h) }
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val protected=selected.any{it.device==h.device&&it.hike==h.hike}
    // Измениться может содержимое с прежним числом точек и меток.
    var export by rememberSaveable(h.device, h.hike) { mutableStateOf(false) }
    var loadedRevision by remember(h.device, h.hike) { mutableStateOf<Long?>(null) }
    var data by remember(h.device, h.hike) { mutableStateOf<Pair<List<TrackPoint>, List<Mark>>?>(null) }
    LaunchedEffect(h.device, h.hike, h.contentRevision) {
        data = vm.loadHike(h.device, h.hike)
        loadedRevision = h.contentRevision
    }
    var menu by remember { mutableStateOf(false) }
    var rename by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    val currentStart by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val pdr by vm.pdrSettings.collectAsStateWithLifecycle()
    val current = vm.repo.currentTransport.key == h.device && currentStart == h.hike * 1000
    val canDelete = !current && !protected && deletionSending == null
    val completed = h.phase == HikeStateMsg.ENDED || h.phase == null && !current
    val paused = if (current && h.phase == HikeStateMsg.ACTIVE) {
        val status by vm.repo.status.collectAsStateWithLifecycle()
        val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
        fresh && status?.recording == false
    } else false
    val stage = LocalFinishStage.current
    val print = if (stage == FinishStage.IMPRINT) remember { h.imprint } else h.imprint
    val art = if (completed) print?.let { rememberImprintArt(it) } else null
    var inspect by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf(Offset.Unspecified) }
    val scroll = key(completed) { rememberScrollState() }
    clock.Tick(scroll, covered = inspect || menu || rename || delete || export || stage < FinishStage.TOTALS)
    if (inspect && art != null) ImprintSheet(art) { inspect = false }
    val headerButtonSize = 48.dp
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 29.sp)
    val titleInset = with(LocalDensity.current) { ((headerButtonSize - titleStyle.lineHeight.toDp()) / 2).coerceAtLeast(0.dp) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(h.title(), Modifier.weight(1f).padding(top = titleInset), style = titleStyle, color = Palette.Text)
                if (completed && h.imprint != null) {
                    Box(Modifier.size(52.dp).onGloballyPositioned {
                        target = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                    }) {
                        if (stage >= FinishStage.TOTALS) clock.Miniature(h.id(), art, Modifier.matchParentSize()
                            .semantics { contentDescription = "Открыть отпечаток похода" }
                            .clip(CircleShape).frameAction(Palette.Geo, shape = CircleShape, enabled = art != null) { inspect = true })
                    }
                }
                Box {
                    IconButton(
                        onClick = { menu = true },
                        modifier = Modifier.size(headerButtonSize),
                        colors = IconButtonDefaults.iconButtonColors(contentColor = Palette.Geo),
                    ) {
                        Icon(Icons.Filled.MoreVert, "Действия с походом",
                            tint = if (menu) Palette.Geo else Palette.TextDim)
                    }
                    DropdownMenu(
                        expanded = menu, onDismissRequest = { menu = false },
                        modifier = Modifier.widthIn(min = 218.dp, max = 280.dp).testTag("hike-actions"),
                        shape = RoundedCornerShape(9.dp),
                        containerColor = Palette.Surface,
                        border = BorderStroke(1.dp, Palette.Geo.copy(alpha = .32f)),
                        tonalElevation = 0.dp, shadowElevation = 8.dp,
                    ) {
                        HikeMenuAction("Переименовать поход") {
                            menu = false
                            rename = true
                        }
                        if (completed && deletionSending == null && loadedRevision == h.contentRevision) {
                            remember(h) { hikeReceipt(h) }?.let { text ->
                                HikeMenuAction("Скопировать итоги", icon = Icons.Outlined.ContentCopy) {
                                    menu = false
                                    copyHikeReceipt(context, text)
                                }
                            }
                            HikeMenuAction("Сохранить GPX", icon = Icons.Filled.SaveAlt) {
                                menu = false
                                export = true
                            }
                        }
                        if (canDelete) {
                            HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                color = Palette.Outline)
                            HikeMenuAction("Удалить поход", remove = true) {
                                menu = false
                                delete = true
                            }
                        }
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

        if (h.localOnly) Text(
            if (h.remoteDeleted) "Удалён с прибора · сохранён на телефоне" else "Из копии · только на телефоне",
            color = Palette.TextDim,
        )
        if (deletionSending != null) {
            Panel(fill = Palette.Surface) {
                Text(if (deletionSending) "Ждём подтверждения удаления от Полимера"
                    else "Поход будет удалён при подключении Полимера", color = Palette.Warn)
                if (!deletionSending) TextButton(onClick = { vm.cancelDeletion(h) }) {
                    Text("Отменить удаление")
                }
            }
        }
        HikeDetailsReview(h, data, pdr.strideCm / 100.0, completed, markStore = vm.hikeGoals,
            // Keep the sheet (including the privacy choices and the active picker)
            // across a track refresh. Never write the older set of points.
            export = if (!export || deletionSending != null) null
                else { track, marks, edits ->
                    key(h.device, h.hike, h.completedAtMs) {
                        GpxExportSheet(track, marks, loadedRevision, edits,
                            interval = h.startMs..(h.completedAtMs ?: h.endMs).coerceAtLeast(h.startMs),
                            revisionMatches = { vm.hikeRevisionMatches(h) },
                            current = {
                                loadedRevision == h.contentRevision && vm.hikeGoals.markEdits.value == edits &&
                                    !vm.isCurrent(h) && vm.hikes.value?.any {
                                        it.device == h.device && it.hike == h.hike &&
                                            it.contentRevision == h.contentRevision &&
                                            it.phase == h.phase && it.completedAtMs == h.completedAtMs
                                    } == true
                            },
                            onClose = { export = false })
                    }
                },
            imprint = { FinishImprint(art) { target } },
            afterSummary = {
                if (current && !completed) HikeControls(vm.repo, compactOnHome = h.phase == HikeStateMsg.ACTIVE)
            },
            compare = {
                if (protected && completed) ComparePanel(vm, h)
                if (completed && deletionSending == null && LocalFinishStage.current == FinishStage.DONE) {
                    val history by vm.hikes.collectAsStateWithLifecycle()
                    HikeVersus(h, history.orEmpty(), vm.repo.currentTransport.key, currentStart?.div(1000L)) { before ->
                        val currentTrack = data?.first
                        if (currentTrack != null && loadedRevision == h.contentRevision) {
                            ComparePaths { vm.comparePaths(before, h, currentTrack) }
                        }
                    }
                }
            },
            journal = {
                if (note != null && photo != null) SavedJournal(note, photo)
            },
        )
        if (LocalFinishStage.current != FinishStage.DONE) return@Column
        if (protected && completed) HikeBadges(vm, h)
        if (protected) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = Palette.TextDim)
                Text("В статистике · защищён от удаления", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }

        if (current) {
            if (completed) HikeControls(vm.repo, allowStart = false)
            if(!protected)Text("Последняя запись устройства защищена от удаления до следующего похода.", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        }

        Spacer(Modifier.height(8.dp))
    }

    if (rename) {
        RenameHikeDialog(h, completed = completed, onDismiss = { rename = false }, onSave = vm::renameHike)
    }
    if (delete && canDelete) {
        val connected = vm.repo.currentTransport.key == h.device && link == com.vabugeode.app.model.LinkState.CONNECTED
        DeleteHikeSheet(
            h, busy, connected, !note?.read().isNullOrEmpty(), photo,
            onDismiss = { delete = false },
        ) {
            delete = false
            vm.deleteHike(h, onClose)
        }
    }
}

@Composable
internal fun RenameHikeDialog(
    h: HikeSummary, completed: Boolean = true, onDismiss: () -> Unit, onSave: suspend (HikeSummary, String) -> Boolean,
) {
    val original by rememberSaveable { mutableStateOf(h.name) }
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(original.orEmpty()))
    }
    var beforeIdea by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val limit = com.vabugeode.app.backup.MAX_HIKE_TITLE
    val tooLong = draft.text.trim().length > limit
    LaunchedEffect(pending) {
        if (!pending) return@LaunchedEffect
        if (onSave(h.copy(name = original), draft.text)) {
            onDismiss()
        } else {
            pending = false
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = { if (!pending) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.widthIn(max = 416.dp).fillMaxWidth().padding(horizontal = 12.dp)
            .border(1.dp, Palette.Outline, RoundedCornerShape(10.dp)),
        shape = RoundedCornerShape(10.dp),
        containerColor = Palette.Surface,
        tonalElevation = 0.dp,
        title = { Text("Название похода", color = Palette.Text, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    draft, { draft = it; failed = false }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(h.defaultTitle()) }, singleLine = true,
                    readOnly = pending, isError = tooLong || failed,
                    supportingText = when {
                        tooLong -> { { Text("Сократите название до $limit символов") } }
                        failed -> { { Text("Не удалось сохранить название. Попробуйте ещё раз.") } }
                        else -> null
                    },
                )
                if (completed) NameIdeaButton(h, draft.text, pending, beforeIdea) { value, undo ->
                    beforeIdea = undo
                    draft = TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length))
                    failed = false
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !tooLong && !pending, onClick = { pending = true }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(enabled = !pending, onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun DeleteHikeSheet(
    hike: HikeSummary, busy: Boolean, connected: Boolean, hasNote: Boolean, photo: JournalPhoto?,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    val local = hike.localOnly
    val narrow = LocalConfiguration.current.screenWidthDp < 348 || LocalDensity.current.fontScale > 1.25f
    var copying by remember { mutableStateOf(false) }
    val enabled = !busy && !copying
    HikeConfirmationSheet({ if (enabled) onDismiss() }) {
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
            local -> "Удалится только копия на этом телефоне. Отменить удаление нельзя."
            connected -> "Поход и метки удалятся с Полимера и телефона. После отправки команды отмена недоступна."
            else -> "Поход и метки удалятся с прибора и телефона при подключении Полимера. До отправки команды можно отменить удаление в списке походов."
        }, style = MaterialTheme.typography.bodyMedium)
        if (!local) Text("На других телефонах поход удалится при синхронизации. Записи с названием, заметкой, фото или в статистике сохранятся в обновлённом приложении.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
        if (hasNote) Text("Заметка на этом телефоне тоже удалится.", color = Palette.Warn)
        if (photo != null) PhotoRemovalWarning(photo, copying) { copying = it }
        CompactHikeButton("Отмена", Icons.Filled.Close, Palette.Geo, enabled, narrow,
            Modifier.fillMaxWidth().heightIn(min = 48.dp), onDismiss)
        CompactHikeButton(
            when {
                busy -> "Удаление…"
                local -> "Удалить с телефона"
                else -> "Удалить с прибора и телефона"
            },
            Icons.Filled.DeleteOutline, Palette.Bad, enabled, narrow, Modifier.fillMaxWidth().heightIn(min = 48.dp), onConfirm,
        )
    }
}
