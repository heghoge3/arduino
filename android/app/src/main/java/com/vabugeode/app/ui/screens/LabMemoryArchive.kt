package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LocalLabRequest
import com.vabugeode.app.ui.lab.labOn
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class MemoryMode(val title: String, val icon: ImageVector, val feature: LabFeature? = null) {
    LIST("Список", Icons.AutoMirrored.Filled.ViewList),
    ALBUM("Альбом", Icons.Default.GridView, LabFeature.MEMORY_ALBUM),
    CALENDAR("Даты", Icons.Default.CalendarMonth, LabFeature.MEMORY_CALENDAR),
    COMPARE("Пара", Icons.AutoMirrored.Filled.CompareArrows, LabFeature.MEMORY_COMPARE),
    SEASON("Сезон", Icons.Default.Terrain, LabFeature.MEMORY_SEASON),
}

@Composable
internal fun memoryModes() = MemoryMode.entries.filter { it.feature == null || labOn(it.feature) }

@Composable
internal fun MemoryShortcut(modes: List<MemoryMode>, scroll: LazyListState, choose: (MemoryMode) -> Unit) {
    val request = LocalLabRequest.current
    var last by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(request) {
        if (request == null || request.serial == last) return@LaunchedEffect
        val mode = if (request.feature == LabFeature.MEMORY_SEED) MemoryMode.LIST
            else modes.firstOrNull { it.feature == request.feature } ?: return@LaunchedEffect
        last = request.serial
        choose(mode)
        scroll.scrollToItem(0)
    }
}

@Composable
internal fun MemoryTabs(modes: List<MemoryMode>, active: MemoryMode, choose: (MemoryMode) -> Unit) {
    val large = LocalDensity.current.fontScale > 1.24f
    Row(Modifier.fillMaxWidth().readingPanelSurface().padding(3.dp)
        .then(if (large) Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
        for (mode in modes) {
            val selected = active == mode
            val ink = if (selected) Palette.Geo else Palette.TextDim
            Column(
                (if (large) Modifier.widthIn(min = 88.dp) else Modifier.weight(1f))
                    .testTag("memory-" + mode.name.lowercase())
                    .background(if (selected) Palette.Geo.copy(alpha = .14f) else Color.Transparent, RoundedCornerShape(6.dp))
                    .frameAction(ink, selected = selected) { choose(mode) }
                    .heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Icon(mode.icon, contentDescription = null, modifier = Modifier.size(19.dp), tint = ink)
                Text(mode.title, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1)
            }
        }
    }
}

private val locale = Locale.forLanguageTag("ru")
private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
private val shortMonthFormat = DateTimeFormatter.ofPattern("LLL", locale)
private val cardDateFormat = DateTimeFormatter.ofPattern("d MMM", locale)
private val yearDateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
private val HikeSummary.memoryId get() = "$device|$hike"
private val HikeSummary.elapsed get() = ((completedAtMs ?: endMs) - startMs).coerceAtLeast(0)
private val HikeSummary.caption get() = name?.takeIf { it.isNotBlank() } ?: "Поход " + (number ?: Fmt.dayMonth(startMs))

internal data class MemoryEntry(val hike: HikeSummary, val date: LocalDate) {
    val month: YearMonth = YearMonth.from(date)
    val season = month.year to ArchiveSeason.from(month.month)
    val id get() = hike.memoryId
}

/** A trip belongs to the local date of its start, including overnight and year-boundary trips.
 * Real and demo totals are deliberately separate. Never include a running or pending-deletion hike.
 */
internal fun memoryEntries(
    hikes: List<HikeSummary>, pending: Set<String>, current: String?, zone: ZoneId, now: Long = System.currentTimeMillis(),
): List<MemoryEntry> {
    val demoOnly = hikes.all { it.demo }
    return hikes.asSequence()
        .filter { it.demo == demoOnly && it.memoryId !in pending && it.archiveDistance() != null && it.startMs > 0L }
        .filter { h ->
            h.phase == HikeStateMsg.ENDED && h.completedAtMs != null && h.completedAtMs in h.startMs..now ||
                h.demo && h.phase == null && h.memoryId != current && h.endMs in h.startMs..now
        }
        .sortedByDescending { it.startMs }
        .map { MemoryEntry(it, Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate()) }
        .toList()
}

private fun MemoryEntry.open(action: (String) -> Unit) = action(id)

private val memoryTile = RoundedCornerShape(7.dp)

@Composable
private fun Sign(entry: MemoryEntry, thumbnails: ImprintThumbnails, modifier: Modifier) {
    key(entry.id) {
        val print = entry.hike.imprint
        when {
            print != null -> {
                val art = rememberImprintArt(print, thumbnails)
                thumbnails.clock.Miniature(entry.id, art, modifier)
            }
            entry.hike.preview.isNotEmpty() -> RouteThumbnail(entry.hike, modifier.padding(12.dp))
            else -> Box(modifier, contentAlignment = Alignment.Center) {
                Text("Без трека", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
    }
}

@Composable
private fun SmallText(text: String, color: Color = Palette.TextDim, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.labelMedium, color = color)
}

@Composable
private fun Headline(text: String, modifier: Modifier = Modifier, color: Color = Palette.Text) {
    Text(text, modifier, color = color, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun EntryRow(
    entry: MemoryEntry, thumbnails: ImprintThumbnails, onClick: () -> Unit,
    label: String = entry.hike.caption, value: String = Fmt.num(entry.hike.km) + " км", selected: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().clip(memoryTile)
            .background(if (selected) Palette.Geo.copy(.12f) else Color.Transparent)
            .frameAction(Palette.Geo, onClick = onClick).padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Sign(entry, thumbnails, Modifier.size(54.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SmallText(yearDateFormat.format(entry.date))
        }
        Text(value, Modifier.widthIn(max = 98.dp), color = Palette.Geo, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
        Icon(if (selected) Icons.Default.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            null, tint = Palette.TextDim, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun AlbumTile(
    entry: MemoryEntry, thumbnails: ImprintThumbnails, onClick: () -> Unit,
    modifier: Modifier, accent: Color = Palette.Geo, picker: Boolean = false,
) {
    Column(modifier.clip(memoryTile).readingPanelSurface(accent).frameAction(accent, onClick = onClick)
        .padding(9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SmallText((if (picker) yearDateFormat else cardDateFormat).format(entry.date), accent, Modifier.weight(1f))
            if (picker) Icon(Icons.Default.UnfoldMore, "Сменить поход", Modifier.size(18.dp), tint = accent)
            else entry.hike.number?.let { SmallText("№$it", Palette.TextFaint) }
        }
        Sign(entry, thumbnails, Modifier.fillMaxWidth().height(if (picker) 92.dp else 120.dp))
        Text(entry.hike.caption, style = MaterialTheme.typography.labelLarge, color = Palette.Text,
            maxLines = if (picker) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (!picker) {
            Text(Fmt.num(entry.hike.km) + " км", style = MaterialTheme.typography.bodyMedium, color = accent)
        }
    }
}

internal fun LazyListScope.memoryAlbum(
    entries: List<MemoryEntry>, thumbnails: ImprintThumbnails, open: (String) -> Unit, columns: Int,
) {
    entries.groupBy { it.month }.forEach { (month, trips) ->
        item("sign-$month") {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Headline(monthFormat.format(month).replaceFirstChar { it.uppercase() }, Modifier.weight(1f))
                SmallText(Fmt.num(trips.sumOf { it.hike.km }) + " км", Palette.Geo)
            }
        }
        items(trips.chunked(columns), key = { "sign-row-" + it.first().id }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (entry in row) {
                    AlbumTile(entry, thumbnails, { entry.open(open) }, Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PeriodHeader(title: String, index: Int, last: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { choose(index + 1) }, enabled = index < last) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий период")
        }
        Text(title, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        IconButton(onClick = { choose(index - 1) }, enabled = index > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий период")
        }
    }
}

@Composable
internal fun MemoryCalendar(entries: List<MemoryEntry>, thumbnails: ImprintThumbnails, open: (String) -> Unit) {
    val months = remember(entries) { entries.groupBy { it.month }.toList() }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val chosenDay = selected?.let { LocalDate.ofEpochDay(it) }?.takeIf { day -> entries.any { it.date == day } } ?: entries.first().date
    val current = months.indexOfFirst { it.first == YearMonth.from(chosenDay) }
    val (month, trips) = months[current]
    val days = remember(trips) { trips.groupBy { it.date.dayOfMonth } }
    val offset = month.atDay(1).dayOfWeek.value - 1
    val scale = LocalDensity.current.fontScale
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(6.dp)) {
        PeriodHeader(monthFormat.format(month).replaceFirstChar { it.uppercase() }, current, months.lastIndex) {
            selected = months[it].second.first().date.toEpochDay()
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            for (day in listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")) {
                Text(day, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                    color = Palette.TextFaint, textAlign = TextAlign.Center)
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { weekday ->
                    val n = 7 * week + weekday - offset + 1
                    val count = days[n]?.size ?: 0
                    val active = n == chosenDay.dayOfMonth
                    val mark = if (count > 0) Modifier
                        .background(Palette.Geo.copy(if (active) .23f else .06f), memoryTile)
                        .semantics { contentDescription = "${month.atDay(n).format(cardDateFormat)}, походов $count" }
                        .frameAction(Palette.Geo, selected = active) { selected = month.atDay(n).toEpochDay() }
                        else Modifier
                    Column(Modifier.weight(1f).padding(1.dp).then(mark).heightIn(min = 46.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (n in 1..month.lengthOfMonth()) {
                            Text("$n", color = if (count > 0) Palette.Text else Palette.TextFaint.copy(.66f),
                                style = if (scale > 1.3f) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge)
                            Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(count.coerceAtMost(3)) {
                                    Spacer(Modifier.size(4.dp).background(if (active) Palette.Temp else Palette.Geo, CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 5.dp), color = Palette.Outline)
        for (entry in days.getValue(chosenDay.dayOfMonth)) {
            EntryRow(entry, thumbnails, { entry.open(open) })
        }
    }
}

private val MemoryEntry.seasonTitle: String
    get() = season.second.title + " " + season.first

@Composable
internal fun MemorySeason(entries: List<MemoryEntry>, thumbnails: ImprintThumbnails, open: (String) -> Unit) {
    val seasons = remember(entries) {
        entries.groupBy { it.season }.toList()
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = seasons.indexOfFirst { it.first.toString() == selected }.coerceAtLeast(0)
    val (start, trips) = seasons[current]
    val color = when (start.second) {
        ArchiveSeason.SPRING -> Palette.Humidity
        ArchiveSeason.SUMMER -> Palette.Altitude
        ArchiveSeason.AUTUMN -> Palette.Temp
        else -> Palette.Geo
    }
    val months = remember(trips) {
        (1..12).map { YearMonth.of(start.first, it) }.filter { ArchiveSeason.from(it.month) == start.second }
            .map { m -> m to trips.filter { it.month == m } }
    }
    val sums = remember(months) { months.map { (_, rows) -> rows.sumOf { it.hike.km } } }
    val maxKm = sums.maxOrNull()?.coerceAtLeast(.001) ?: 1.0
    var focus by rememberSaveable(start.toString()) { mutableStateOf<Int?>(null) }
    val filtered = focus?.let { months[it].second }?.takeIf { it.isNotEmpty() } ?: trips
    Column(Modifier.fillMaxWidth().readingPanelSurface(color).padding(horizontal = 10.dp, vertical = 6.dp)) {
        PeriodHeader(trips.first().seasonTitle, current, seasons.lastIndex) {
            selected = seasons[it].first.toString()
            focus = null
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            BigValue(Fmt.num(filtered.sumOf { it.hike.km }), "км", color, size = with(LocalDensity.current) { 46.dp.toSp() })
            SmallText("Походов · ${filtered.size}   /   " + Fmt.duration(filtered.sumOf { it.hike.elapsed }))
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            months.forEachIndexed { index, (month, rows) ->
                val active = focus == index
                val ink = if (rows.isEmpty()) Palette.TextFaint else if (active || focus == null) color else Palette.TextDim
                Column(
                    Modifier.weight(1f)
                        .background(ink.copy(if (active) .12f else .025f), memoryTile)
                        .frameAction(ink, selected = active, enabled = rows.isNotEmpty()) { focus = if (active) null else index }
                        .padding(vertical = 9.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SmallText(if (rows.isNotEmpty()) Fmt.num(sums[index]) else "—", ink)
                    Box(Modifier.fillMaxWidth().height(80.dp).padding(vertical = 6.dp), Alignment.BottomCenter) {
                        if (rows.isNotEmpty()) {
                            val n = kotlin.math.ceil(sums[index] / maxKm * 12).toInt().coerceIn(0, 12)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(n) { block ->
                                    Spacer(
                                        Modifier.fillMaxWidth(.7f).height(3.5.dp)
                                            .background(ink.copy(alpha = 1f - .55f * block / 12))
                                    )
                                }
                            }
                        }
                    }
                    Text(shortMonthFormat.format(month).trimEnd('.').uppercase(locale), color = ink, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        // Records are computed only among this visible archive slice, never written to achievements.
        HorizontalDivider(color = Palette.Outline)
        val far = filtered.maxBy { it.hike.km }
        val longest = filtered.maxBy { it.hike.elapsed }
        EntryRow(far, thumbnails, { far.open(open) }, "Больше всего км")
        EntryRow(longest, thumbnails, { longest.open(open) }, "Дольше всего", Fmt.duration(longest.hike.elapsed))
        filtered.filter { it.hike.tempMin.isFinite() }.minByOrNull { it.hike.tempMin }?.let { cold ->
            EntryRow(cold, thumbnails, { cold.open(open) }, "Холоднее всего", Fmt.num(cold.hike.tempMin) + " °C")
        }
        SmallText("По дате старта · " + if (focus == null) "сезон" else "месяц", modifier = Modifier.padding(vertical = 6.dp, horizontal = 5.dp))
    }
}

@Composable
private fun PairMetric(label: String, left: String, right: String, values: Pair<Double, Double>? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall,
            color = Palette.TextDim, textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(left, Modifier.weight(1f), color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
            Text(right, Modifier.weight(1f), color = Palette.Temp, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
        }
        if (values != null) {
            val max = maxOf(values.first, values.second, .001)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0..1) {
                    val value = if (i == 0) values.first else values.second
                    val ink = if (i == 0) Palette.Geo else Palette.Temp
                    val fraction = (value / max).takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f,1f) ?: 0f
                    Box(
                        Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Palette.Outline),
                        if (i == 0) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(ink))
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemoryCompare(entries: List<MemoryEntry>, thumbnails: ImprintThumbnails, open: (String) -> Unit) {
    if (entries.size < 2) {
        SmallText("Для сравнения нужны два завершённых похода.", modifier = Modifier.padding(12.dp))
        return
    }
    var left by rememberSaveable { mutableStateOf(entries[0].id) }
    var right by rememberSaveable { mutableStateOf(entries[1].id) }
    var picker by rememberSaveable { mutableIntStateOf(-1) }
    val first = entries.find { it.id == left } ?: entries.first { it.id != right }
    val second = entries.find { it.id == right && it.id != first.id } ?: entries.first { it.id != first.id }
    val a = first.hike
    val b = second.hike
    fun swap() {
        left = second.id
        right = first.id
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AlbumTile(first, thumbnails, { picker = 0 }, Modifier.weight(1f).testTag("memory-pick-left"), Palette.Geo, picker = true)
            AlbumTile(second, thumbnails, { picker = 1 }, Modifier.weight(1f).testTag("memory-pick-right"), Palette.Temp, picker = true)
        }
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(vertical = 4.dp)) {
            PairMetric("Путь", Fmt.num(a.km) + " км", Fmt.num(b.km) + " км", a.km to b.km)
            PairMetric("Время", Fmt.duration(a.elapsed), Fmt.duration(b.elapsed), a.elapsed.toDouble() to b.elapsed.toDouble())
            PairMetric("На приборе, °C", a.temperatures(), b.temperatures())
            PairMetric("Замеры", a.points.toString(), b.points.toString(), a.points.toDouble() to b.points.toDouble())
            if (a.marks > 0 || b.marks > 0) {
                PairMetric("Метки", a.marks.toString(), b.marks.toString(), a.marks.toDouble() to b.marks.toDouble())
            }
            HorizontalDivider(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Palette.Outline)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { first.open(open) }, modifier = Modifier.weight(1f)) {
                    Text("Открыть", color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
                }
                IconButton(onClick = ::swap) {
                    Icon(Icons.Default.SwapHoriz, "Поменять местами", tint = Palette.TextDim)
                }
                TextButton(onClick = { second.open(open) }, modifier = Modifier.weight(1f)) {
                    Text("Открыть", color = Palette.Temp, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (picker >= 0) {
        Dialog(onDismissRequest = { picker = -1 }) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.78f).clip(memoryTile).background(Palette.Surface).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Headline("Выбрать поход", Modifier.weight(1f).padding(start = 4.dp))
                    IconButton(onClick = { picker = -1 }) { Icon(Icons.Default.Close, "Закрыть", tint = Palette.TextDim) }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(entries, key = { it.id }) { row ->
                        EntryRow(row, thumbnails, {
                            when {
                                picker == 0 && row.id == second.id || picker == 1 && row.id == first.id -> swap()
                                picker == 0 -> { left = row.id; right = second.id }
                                else -> { right = row.id; left = first.id }
                            }
                            picker = -1
                        }, selected = row.id == if (picker == 0) first.id else second.id)
                    }
                }
            }
        }
    }
}

private fun HikeSummary.temperatures() = when {
    !tempMin.isFinite() || !tempMax.isFinite() -> "—"
    tempMin == tempMax -> Fmt.num(tempMin)
    else -> Fmt.num(tempMin) + "…" + Fmt.num(tempMax)
}
