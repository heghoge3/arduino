package com.vabugeode.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.MarkDelivery
import com.vabugeode.app.data.MarkDestination
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

private data class MarkContext(
    val device: String,
    val destination: MarkDestination,
    val blocker: String?,
    val gps: String?,
)

private fun ProtocolDeviceRepository.markContext() = MarkContext(
    currentTransport.key, markDestination, markBlocker(), status.value?.markGps(statusFresh.value),
)

private fun hasCoordinates(lat: Double?, lon: Double?): Boolean =
    lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 &&
        (lat != 0.0 || lon != 0.0)

private fun coordinates(lat: Double?, lon: Double?): String? =
    if (lat != null && lon != null && hasCoordinates(lat, lon)) Fmt.coord(lat, lon) else null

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
        ) { type, text -> repo.submitMark(type, text, destination) }
    }
}

private enum class MarkPreset(val title: String, val icon: ImageVector) {
    POINT("Точка", Icons.Outlined.Place),
    WATER("Вода", Icons.Outlined.WaterDrop),
    CAMP("Лагерь", Icons.Outlined.Cabin),
    FORK("Развилка", Icons.Outlined.Signpost),
    VIEW("Вид", Icons.Outlined.Landscape),
    RISK("Риск", Icons.Outlined.WarningAmber),
}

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
    onSubmit: (MarkType, String) -> Boolean,
) {
    var preset by remember { mutableStateOf<MarkPreset?>(null) }
    var note by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var locatedOnly by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val visible = remember(marks, searching, query, locatedOnly) {
        if (searching) findMarks(marks, query, locatedOnly) else marks
    }
    BackHandler(enabled = searching) { searching = false }
    LaunchedEffect(searching, query, locatedOnly) { list.scrollToItem(0) }
    val focus = LocalFocusManager.current
    LaunchedEffect(delivery, waiting) {
        if (waiting && delivery == MarkDelivery.ACCEPTED) {
            waiting = false
            onClose()
            onAdded(requireNotNull(delivery.message))
        }
    }

    Column(modifier.fillMaxWidth().background(Palette.Bg).imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Метки · ${marks.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                color = Palette.Text)
            if (marks.isNotEmpty() || searching) {
                IconButton(
                    enabled = delivery != MarkDelivery.PENDING,
                    onClick = { focus.clearFocus(); searching = !searching },
                ) {
                    if (searching) Icon(Icons.Outlined.SearchOff, "Завершить поиск", tint = Palette.Geo)
                    else Icon(Icons.Outlined.Search, "Поиск меток", tint = Palette.TextDim)
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Закрыть метки", tint = Palette.TextDim) }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (delivery.message != null && delivery != MarkDelivery.PENDING) {
                item("receipt") {
                    Text(delivery.message, Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (delivery == MarkDelivery.ACCEPTED) Palette.Good else Palette.Warn,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (searching) {
                item("search") {
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Подпись, тип или номер") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        trailingIcon = if (query.isBlank()) null else {
                            { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Очистить запрос") } }
                        },
                    )
                    FilterChip(
                        selected = locatedOnly, onClick = { locatedOnly = !locatedOnly },
                        label = { Text("Только с GPS") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Palette.Geo,
                            selectedLabelColor = Palette.Bg,
                            selectedLeadingIconColor = Palette.Bg,
                        ),
                        leadingIcon = if (!locatedOnly) null else {
                            { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) }
                        },
                    )
                }
            } else if (blocker != null) {
                item("blocked") {
                    Text(blocker, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                }
            } else if (delivery != MarkDelivery.UNKNOWN) {
                item("editor") {
                    val label = markLabel(preset, note)
                    val remaining = remainingBytes(label)
                    val valid = (preset != null || label.isNotEmpty()) && remaining != null && remaining >= 0
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (gps != null) "GPS · $gps" else "Нет надёжного GPS. Метка может остаться без координат.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (gps != null) Palette.Good else Palette.Warn,
                        )
                        Presets(preset, enabled = !delivery.blocked) { preset = it }
                        MarkInput(note, remaining, enabled = !delivery.blocked) { note = it }
                        Button(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("marks-submit"),
                            shape = MaterialTheme.shapes.small,
                            enabled = valid && !delivery.blocked,
                            onClick = {
                                focus.clearFocus()
                                val type = if (label.isBlank()) MarkType.MARK else MarkType.TEXT
                                waiting = onSubmit(type, label)
                            },
                        ) {
                            Text(when {
                                delivery == MarkDelivery.PENDING -> "Ждём ответ устройства…"
                                gps == null -> "Поставить без GPS"
                                else -> "Поставить метку"
                            })
                        }
                    }
                }
            }
            item("history") {
                val heading = when {
                    marks.isEmpty() -> "Пока нет меток"
                    visible.isEmpty() -> "Ничего не найдено"
                    searching -> "Найдено · ${visible.size}"
                    else -> "Сначала новые"
                }
                SectionLabel(heading, Modifier.padding(top = if (searching) 4.dp else 20.dp, bottom = 6.dp))
            }
            items(visible.asReversed(), key = { it.id }) { mark ->
                MarkLine(mark, start, onUseAsGoal = onUseAsGoal)
            }
        }
    }
}

private fun findMarks(marks: List<Mark>, query: String, locatedOnly: Boolean): List<Mark> {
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
private fun Presets(selected: MarkPreset?, enabled: Boolean, onSelect: (MarkPreset?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            width >= 320.dp -> 3
            width >= 208.dp -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MarkPreset.entries.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { preset ->
                        val active = selected == preset
                        Surface(
                            selected = active, enabled = enabled,
                            onClick = { onSelect(if (active) null else preset) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            color = if (active) Palette.Geo else Palette.Surface,
                            contentColor = if (active) Palette.Bg else Palette.Text,
                            border = BorderStroke(1.dp, if (active) Palette.Geo else Palette.Outline),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                            ) {
                                Icon(if (active) Icons.Outlined.Check else preset.icon, null, Modifier.size(18.dp))
                                Text(preset.title, style = MaterialTheme.typography.labelLarge)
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
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Подпись по желанию", style = MaterialTheme.typography.bodyMedium) },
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
                })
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
fun MarkLine(m: Mark, start: Long?, compact: Boolean = false, onUseAsGoal: ((Mark) -> Unit)? = null) {
    val gps = coordinates(m.lat, m.lon)
    val color = markColor(m.type)
    val textOnly = m.type == MarkType.TEXT && m.text.isNotBlank()
    Column(
        Modifier.fillMaxWidth().padding(vertical = if (compact) 6.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("#" + m.id, style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
            Text(Fmt.timeSec(m.tsUtcMs), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            if (start != null && m.tsUtcMs >= start) {
                Text("+" + Fmt.clock(m.tsUtcMs - start), style = MaterialTheme.typography.labelMedium,
                    color = Palette.TextFaint)
            }
        }
        Text(if (textOnly) m.text else m.type.title, style = MaterialTheme.typography.titleMedium, color = color)
        if (!textOnly && m.text.isNotBlank()) {
            Text(m.text, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        }
        if (gps != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CopyCoordinates(gps, m.id)
                if (onUseAsGoal != null) {
                    TextButton(onClick = { onUseAsGoal(m) }) {
                        Icon(Icons.Outlined.Flag, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Как цель")
                    }
                }
            }
        } else {
            Text("Без GPS", style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
        }
    }
    HorizontalDivider(color = Palette.Outline)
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
            Icon(Icons.Outlined.ContentCopy, "Скопировать координаты метки $id",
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
