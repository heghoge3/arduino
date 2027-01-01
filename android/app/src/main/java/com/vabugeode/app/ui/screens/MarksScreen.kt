package com.vabugeode.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.GoalDirection
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.directionBetween
import com.vabugeode.app.data.navigationFix
import com.vabugeode.app.data.valid
import com.vabugeode.app.data.MarkDelivery
import com.vabugeode.app.data.MarkDestination
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.Mark
import com.vabugeode.app.data.START_MARK
import com.vabugeode.app.data.isPlanned
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.data.phoneMarkFix
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

private data class MarkContext(
    val device: String,
    val destination: MarkDestination,
    val blocker: String?,
    val gps: String?,
    val stopped: Boolean,
)

private fun ProtocolDeviceRepository.markContext() = MarkContext(
    currentTransport.key, markDestination, markBlocker(), status.value?.markGps(statusFresh.value),
    statusFresh.value && status.value?.gpsSleeping() == true,
)

private fun hasCoordinates(lat: Double?, lon: Double?): Boolean =
    lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 &&
        (lat != 0.0 || lon != 0.0)

private fun coordinates(lat: Double?, lon: Double?): String? =
    if (lat != null && lon != null && hasCoordinates(lat, lon)) Fmt.coord(lat, lon) else null

internal fun DeviceStatus.gpsSleeping() = recording && mode != PowerMode.MOVING &&
    gps.fix == GpsFix.OFF && !gps.spoof && !gps.recovering && alerts and Proto.AL_SPOOF == 0

internal fun DeviceStatus.markGps(fresh: Boolean): String? {
    if (!fresh || alerts and Proto.AL_SPOOF != 0 || positionSource != PositionSource.GPS || gps.spoof || gps.recovering ||
        (gps.fix != GpsFix.FIX_2D && gps.fix != GpsFix.FIX_3D)
    ) return null
    return coordinates(lat, lon)
}

/** Метки текущего похода в панели карты. */
@Composable
fun MarksPanel(
    vm: AppViewModel,
    marks: List<Mark>,
    start: Long?,
    onAdded: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onUseAsGoal: ((Mark) -> Unit)? = null,
    onCreate: ((String) -> Unit)? = null,
    editorOnly: Boolean = false,
) {
    val repo = vm.repo
    val context by remember(repo) {
        combine(listOf<Flow<*>>(
            repo.link, repo.lifecycle, repo.lifecycleFresh, repo.lifecyclePending, repo.hikeStartMs,
            repo.status, repo.statusFresh, repo.firmwareConfirmed, repo.appVisible, repo.ota.state,
            repo.hikeBusy, repo.settingBusy,
        )) { repo.markContext() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = repo.markContext())
    val delivery by repo.markDelivery.collectAsStateWithLifecycle()
    // Keep an unfinished note across a temporary disconnect, never carry it to another hike.
    key(context.device, start) {
        val destination = context.destination
        val blocker = if (destination.startMs == start) context.blocker else "Уточняем состояние похода"
        MarksContent(
            marks, start, context.gps, blocker, delivery, onAdded, onClose, modifier, onUseAsGoal,
            onCreate = onCreate, editorOnly = editorOnly,
            saveAtStop = if (!context.stopped || start == null) null else { lat, lon, label ->
                val latest = repo.markContext()
                val sample = repo.status.value
                if (latest.destination != destination || latest.device != context.device ||
                    latest.blocker != null || !latest.stopped || sample == null) false
                else vm.hikeGoals.saveMark(HikeGoalKey(context.device, start / 1000), lat, lon,
                    label, sample.timeUtcMs) != null
            },
            takePosition = {
                val latest = repo.markContext()
                if (latest.destination == destination && latest.device == context.device &&
                    latest.blocker == null && latest.gps != null && repo.statusFresh.value) {
                    repo.status.value?.navigationFix()
                } else null
            },
            stillCurrent = { visible ->
                val latest = repo.markContext()
                latest.destination == destination && latest.device == context.device &&
                    latest.blocker == null && latest.gps == visible
            },
        ) { type, text -> repo.submitMark(type, text, destination) }
    }
}

private enum class MarkPreset(val title: String, val icon: ImageVector, val tint: Color) {
    POINT("Точка", Icons.Outlined.Place, Palette.Geo),
    WATER("Вода", Icons.Outlined.WaterDrop, Palette.Humidity),
    CAMP("Лагерь", Icons.Outlined.Cabin, Palette.Good),
    FORK("Развилка", Icons.Outlined.Signpost, Palette.Geo),
    VIEW("Вид", Icons.Outlined.Landscape, Palette.Altitude),
    RISK("Риск", Icons.Outlined.WarningAmber, Palette.Warn),
}

private val MarkKeyShape = RoundedCornerShape(7.dp)

private fun markLabel(preset: MarkPreset?, note: String): String {
    val text = note.trim()
    return when {
        preset == null || preset == MarkPreset.POINT -> text
        text.isEmpty() -> preset.title
        else -> "${preset.title} · $text"
    }
}

private fun remainingBytes(label: String): Int? =
    if (label.any { it.isISOControl() }) null else Codec.markTextBytes(label)?.let { Proto.MAX_TEXT - it }

@Composable
internal fun MarksContent(
    marks: List<Mark>,
    start: Long?,
    gps: String?,
    blocker: String?,
    delivery: MarkDelivery,
    onAdded: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onUseAsGoal: ((Mark) -> Unit)? = null,
    takePosition: (() -> GoalFix?)? = null,
    onCreate: ((String) -> Unit)? = null,
    editorOnly: Boolean = false,
    saveAtStop: ((Double, Double, String) -> Boolean)? = null,
    stillCurrent: (String) -> Boolean,
    onSubmit: (MarkType, String) -> Boolean,
) {
    var preset by remember { mutableStateOf<MarkPreset?>(null) }
    var note by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var locatedOnly by remember { mutableStateOf(false) }
    val allowPosition = searching && gps != null && blocker == null && takePosition != null
    // Do not move a row under the user's finger as new GPS fixes arrive.
    var anchor by remember(allowPosition) { mutableStateOf<GoalFix?>(null) }
    val list = rememberLazyListState()
    val visible = remember(marks, searching, query, locatedOnly) {
        if (searching) findMarks(marks, query, locatedOnly) else marks
    }
    BackHandler(enabled = searching) { searching = false }
    val history = remember(visible) {
        visible.asReversed().sortedByDescending { it.id == START_MARK }
    }
    val origin = anchor
    val nearest = if (origin == null) null else key(visible, origin) {
        produceState<List<Pair<Mark, GoalDirection>>?>(null) {
            value = withContext(Dispatchers.Default) { nearestMarks(visible, origin) }
        }.value
    }
    LaunchedEffect(searching, query, locatedOnly, origin) { list.scrollToItem(0) }
    val focus = LocalFocusManager.current
    LaunchedEffect(delivery, waiting) {
        if (waiting && delivery == MarkDelivery.ACCEPTED) {
            waiting = false
            onClose()
            onAdded(requireNotNull(delivery.message))
        }
    }

    Column(modifier.fillMaxWidth().background(lerp(Palette.Surface, Palette.SurfaceHigh, 0.6f)).imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (editorOnly) "Поставить здесь" else "Метки · ${marks.size}", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                color = Palette.Text)
            if (marks.isNotEmpty() || searching) {
                IconButton(
                    enabled = delivery != MarkDelivery.PENDING,
                    onClick = { focus.clearFocus(); searching = !searching },
                ) {
                    val tint = if (delivery == MarkDelivery.PENDING) Palette.TextFaint else Palette.Geo
                    if (searching) Icon(Icons.Outlined.SearchOff, "Завершить поиск", tint = tint)
                    else Icon(Icons.Outlined.Search, "Поиск меток", tint = tint)
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Закрыть метки", tint = Palette.TextDim) }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (delivery.message != null && delivery != MarkDelivery.PENDING) {
                item("receipt") {
                    MarkNotice(delivery.message, if (delivery == MarkDelivery.ACCEPTED) Palette.Good else Palette.Warn)
                }
            }
            if (searching) {
                item("search") {
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth(), shape = MarkKeyShape,
                        singleLine = true,
                        label = { Text("Подпись, тип или номер") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        trailingIcon = if (query.isBlank()) null else {
                            { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Очистить запрос") } }
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                    MarkSearchKeys(locatedOnly, allowPosition, origin, toggleGps = {
                        locatedOnly = !locatedOnly
                        anchor = null
                    }, nearby = { refresh ->
                        focus.clearFocus()
                        locatedOnly = false
                        anchor = if (refresh || origin == null) takePosition?.invoke()?.takeIf { it.valid } else null
                    })
                }
            } else if (blocker != null) {
                item("blocked") {
                    MarkNotice(blocker, Palette.TextDim)
                }
            } else if (delivery != MarkDelivery.UNKNOWN) {
                item("editor") {
                    val label = markLabel(preset, note)
                    val remaining = remainingBytes(label)
                    val valid = (preset != null || label.isNotEmpty()) && remaining != null && remaining >= 0
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        PositionReadout(gps, stillCurrent, saveAtStop != null)
                        if (saveAtStop != null && !delivery.blocked && gps == null) {
                            val context = LocalContext.current
                            PhoneMarkAction(label.ifEmpty { preset?.title ?: "Стоянка" }, { lat, lon, name ->
                                saveAtStop(lat, lon, name).also { saved ->
                                    if (saved) {
                                        onClose()
                                        onAdded("Метка сохранена на телефоне")
                                    }
                                }
                            }) { phoneMarkFix(context) }
                        }
                        Presets(preset, enabled = !delivery.blocked) { preset = it }
                        MarkInput(note, remaining, enabled = !delivery.blocked) { note = it }
                        val canSubmit = valid && !delivery.blocked
                        val pending = delivery == MarkDelivery.PENDING
                        val accent = if (canSubmit || pending) Palette.Geo else Palette.TextFaint
                        ConsoleKey(
                            color = accent, enabled = canSubmit,
                            modifier = Modifier.fillMaxWidth().testTag("marks-submit")
                                .border(1.dp, if (canSubmit) Palette.Geo.copy(alpha = 0.6f) else Palette.Outline,
                                    RoundedCornerShape(2.dp)),
                            onClick = {
                                focus.clearFocus()
                                val type = if (label.isBlank()) MarkType.MARK else MarkType.TEXT
                                waiting = onSubmit(type, label)
                            },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Icon(if (pending) Icons.Outlined.HourglassTop else Icons.Outlined.AddLocationAlt,
                                    null, Modifier.size(20.dp), tint = accent)
                                Text(when {
                                    pending -> "Ждём ответ устройства…"
                                    gps == null -> "Поставить без GPS"
                                    else -> "Поставить метку"
                                }, color = accent, style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            if (onCreate != null && !searching && delivery != MarkDelivery.PENDING) {
                item("custom-mark") {
                    CompactHikeButton("Другие способы", Icons.Outlined.AddLocationAlt, Palette.Geo, true, false,
                        Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp)) { onCreate(markLabel(preset, note)) }
                }
            }
            if (editorOnly) return@LazyColumn
            item("history") {
                val heading = when {
                    marks.isEmpty() -> "Пока нет меток"
                    origin != null && nearest == null -> "Считаем расстояния…"
                    origin != null && !nearest.isNullOrEmpty() -> "По расстоянию · ${nearest.size}"
                    origin != null || visible.isEmpty() -> "Ничего не найдено"
                    searching -> "Найдено · ${visible.size}"
                    else -> "Метки похода"
                }
                Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel(heading)
                    HorizontalDivider(Modifier.weight(1f), color = Palette.Outline)
                }
            }
            if (origin != null) {
                items(nearest.orEmpty(), key = { it.first.id }) { (mark, direction) ->
                    MarkLine(mark, start, onUseAsGoal = onUseAsGoal, fromPosition = direction.description())
                }
            } else {
                items(history, key = { it.id }) { mark ->
                    MarkLine(mark, start, onUseAsGoal = onUseAsGoal)
                }
            }
        }
    }
}

internal fun nearestMarks(marks: List<Mark>, from: GoalFix): List<Pair<Mark, GoalDirection>> {
    if (!from.valid || from.lat == 0.0 && from.lon == 0.0) return emptyList()
    return marks.mapNotNull { mark ->
        val lat = mark.lat ?: return@mapNotNull null
        val lon = mark.lon ?: return@mapNotNull null
        if (!hasCoordinates(lat, lon)) return@mapNotNull null
        directionBetween(from.lat, from.lon, lat, lon)?.let { mark to it }
    }.sortedWith(compareBy<Pair<Mark, GoalDirection>> { it.second.metres }.thenByDescending { it.first.id })
}

@Composable
internal fun MarkSearchKeys(
    located: Boolean, allowPosition: Boolean, origin: GoalFix?, toggleGps: () -> Unit, nearby: (Boolean) -> Unit,
) {
    @Composable fun Filter(modifier: Modifier, label: String, icon: ImageVector, active: Boolean, tap: () -> Unit) {
        ConsoleKey(Palette.Geo, tap, modifier.markKeySurface(active, Palette.Geo), selected = active) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (active) Icons.Outlined.Check else icon, null, Modifier.size(18.dp), tint = Palette.Geo)
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (active) Palette.Geo else Palette.Text)
            }
        }
    }
    if (LocalDensity.current.fontScale > 1.25f) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Filter(Modifier.fillMaxWidth(), "Только с GPS", Icons.Outlined.GpsFixed, located, toggleGps)
            if (allowPosition) Filter(Modifier.fillMaxWidth(), "Ближайшие", Icons.Outlined.NearMe, origin != null) { nearby(false) }
        }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Filter(Modifier.weight(1f), "Только с GPS", Icons.Outlined.GpsFixed, located, toggleGps)
        if (allowPosition) Filter(Modifier.weight(1f), "Ближайшие", Icons.Outlined.NearMe, origin != null) { nearby(false) }
    }
    if (origin != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("От GPS в ${Fmt.timeSec(origin.timeMs)} · по прямой", Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            IconButton(onClick = { nearby(true) }) {
                Icon(Icons.Outlined.Refresh, "Обновить позицию для поиска", Modifier.size(20.dp), tint = Palette.Geo)
            }
        }
    }
}

internal fun findMarks(marks: List<Mark>, query: String, locatedOnly: Boolean): List<Mark> {
    val term = query.trim()
    if (term.isEmpty() && !locatedOnly) return marks
    val id = term.removePrefix("#").toIntOrNull()
    return marks.filter {
        (!locatedOnly || hasCoordinates(it.lat, it.lon)) &&
            (term.isEmpty() || id == it.id || it.text.contains(term, ignoreCase = true) ||
                it.type.title.contains(term, ignoreCase = true))
    }
}

@Composable
private fun MarkNotice(message: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).readingPanelSurface(color).padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SignalLamp(color, lit = true)
        Text(message, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PositionReadout(gps: String?, stillCurrent: (String) -> Boolean, stopped: Boolean) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().recessedDisplay().padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FlowRow(
            Modifier.weight(1f).padding(start = 5.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val color = if (gps == null) Palette.Warn else Palette.Good
            Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                SignalLamp(color, lit = true)
                Text(if (stopped) "Стоянка" else if (gps == null) "Нет надёжного GPS" else "GPS",
                    color = color, style = MaterialTheme.typography.labelLarge)
            }
            Text(gps ?: if (stopped) "GPS прибора выключен" else "Метка может остаться без координат.",
                Modifier.align(Alignment.CenterVertically), textAlign = TextAlign.Center,
                style = if (gps != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                color = if (gps != null) Palette.Text else Palette.TextDim)
        }
        if (gps != null) {
            IconButton(onClick = {
                if (stillCurrent(gps)) copyPrivateCoordinates(context, gps)
                else Toast.makeText(context, "Позиция изменилась. Проверьте GPS.", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Outlined.ContentCopy, "Скопировать текущие координаты",
                    Modifier.size(18.dp), tint = Palette.Geo)
            }
        }
    }
}

private fun Modifier.markKeySurface(active: Boolean, color: Color) =
    then(if (active) Modifier.border(1.dp, color, MarkKeyShape) else Modifier)
        .readingPanelSurface().clip(MarkKeyShape)

@Composable
private fun Presets(selected: MarkPreset?, enabled: Boolean, onSelect: (MarkPreset?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            width >= 264.dp -> 3
            width >= 152.dp -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MarkPreset.entries.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { preset ->
                        val active = selected == preset
                        val color = if (enabled) preset.tint else Palette.TextFaint
                        ConsoleKey(
                            color = color, selected = active, enabled = enabled,
                            onClick = { onSelect(if (active) null else preset) },
                            modifier = Modifier.weight(1f).markKeySurface(active, color),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 5.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(if (active) Icons.Outlined.CheckCircle else preset.icon,
                                    null, Modifier.size(20.dp), tint = color)
                                Text(preset.title, color = if (active || !enabled) color else Palette.Text,
                                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkInput(text: String, remaining: Int?, enabled: Boolean, onTextChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = text, onValueChange = onTextChange,
        modifier = Modifier.fillMaxWidth(), shape = MarkKeyShape,
        leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp), tint = Palette.TextDim) },
        placeholder = {
            Text(if (LocalDensity.current.fontScale >= 1.4f) "Подпись" else "Подпись по желанию",
                style = MaterialTheme.typography.bodyMedium)
        },
        enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        isError = remaining == null || remaining < 0,
        supportingText = if (text.isEmpty()) null else {
            {
                Text(when {
                    remaining == null -> "Исправьте некорректный символ"
                    remaining < 0 -> "Превышен лимит · ${Proto.MAX_TEXT - remaining}/${Proto.MAX_TEXT} байт"
                    else -> "Осталось $remaining из ${Proto.MAX_TEXT} байт"
                }, style = MaterialTheme.typography.labelMedium)
            }
        },
    )
}

@Composable
internal fun MarkTextDialog(onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val label = text.trim()
    val remaining = remainingBytes(label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Метка с текстом") },
        text = { MarkInput(text, remaining, enabled = true) { text = it } },
        confirmButton = {
            TextButton(
                enabled = remaining != null && remaining >= 0 && label.isNotEmpty(),
                onClick = { onSubmit(label) },
            ) { Text("Поставить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkLine(m: Mark, start: Long?, compact: Boolean = false, onUseAsGoal: ((Mark) -> Unit)? = null,
    fromPosition: String? = null) {
    val gps = coordinates(m.lat, m.lon)
    val textOnly = m.type == MarkType.TEXT && m.text.isNotBlank()
    val category = if (textOnly) MarkPreset.entries.firstOrNull {
        m.text == it.title || m.text.startsWith(it.title + " · ")
    } else null
    val accent = category?.tint ?: if (textOnly) Palette.Geo else markColor(m.type)
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).readingPanelSurface()
            .padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(category?.icon ?: Icons.Outlined.Place, null, Modifier.size(20.dp), tint = accent)
            Text(if (textOnly) m.text else m.type.title, Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (m.id != START_MARK) Text(if (m.isPlanned) "На телефоне" else "#${m.id}",
                style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
        }
        if (fromPosition != null) {
            Text(fromPosition, style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        }
        if (!textOnly && m.text.isNotBlank()) {
            Text(m.text, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        }
        if (m.tsUtcMs > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MarkTime(Icons.Outlined.Schedule, Fmt.timeSec(m.tsUtcMs))
            if (start != null && m.tsUtcMs >= start) MarkTime(Icons.Outlined.Timer, "+" + Fmt.clock(m.tsUtcMs - start))
        }
        if (gps != null) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CopyCoordinates(gps, m.id)
                if (onUseAsGoal != null) {
                    CompactHikeButton(if (m.id == START_MARK) "К старту" else "Как цель", Icons.Outlined.Flag, Palette.Geo, enabled = true, narrow = true,
                        modifier = Modifier.heightIn(min = 48.dp)) { onUseAsGoal(m) }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Outlined.GpsOff, null, Modifier.size(16.dp), tint = Palette.Warn)
                Text("Без GPS", style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
            }
        }
    }
}

@Composable
private fun MarkTime(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(15.dp), tint = Palette.TextFaint)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}

@Composable
private fun CopyCoordinates(gps: String, id: Int) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(gps, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextDim)
        IconButton(onClick = {
            copyPrivateCoordinates(context, gps)
        }) {
            Icon(Icons.Outlined.ContentCopy, if (id < 0) "Скопировать координаты" else "Скопировать координаты метки $id",
                Modifier.size(18.dp), tint = Palette.Geo)
        }
    }
}

internal fun copyPrivateCoordinates(context: android.content.Context, gps: String) {
    val clip = ClipData.newPlainText("Координаты", gps)
    clip.description.extras = PersistableBundle().apply {
        // The extra predates the public Android 13 constant. Set it on every supported API.
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val success = try {
        clipboard?.setPrimaryClip(clip)
        clipboard != null
    } catch (_: SecurityException) {
        false
    }
    // Android 13+ provides its own redacted clipboard confirmation.
    if (!success || Build.VERSION.SDK_INT < 33) {
        val text = if (success) "Координаты скопированы" else "Не удалось скопировать координаты"
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
