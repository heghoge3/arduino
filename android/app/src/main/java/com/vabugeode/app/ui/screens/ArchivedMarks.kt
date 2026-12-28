package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vabugeode.app.model.Mark
import com.vabugeode.app.data.isPlanned
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

internal enum class MarkReplay(val status: String) {
    AVAILABLE("На карте"), NO_POSITION("Без координат"), NO_TIME("Время неизвестно"), OUTSIDE("Вне времени похода"),
}

/** A mark without a position remains in the journal. Never substitute a nearby track point. */
internal fun Mark.replayStatus(start: Long, end: Long) = when {
    isPlanned && hasMapPosition() -> MarkReplay.AVAILABLE
    tsUtcMs <= 0L -> MarkReplay.NO_TIME
    tsUtcMs !in start..end -> MarkReplay.OUTSIDE
    lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
        lat == 0.0 && lon == 0.0 -> MarkReplay.NO_POSITION
    else -> MarkReplay.AVAILABLE
}

private fun String.markTerm() = trim().lowercase().replace('ё', 'е')

internal fun archiveMarkRows(marks: List<Mark>, query: String): List<Mark> {
    val term = query.markTerm()
    val number = term.removePrefix("№").removePrefix("#").trim().toIntOrNull()
    return marks.filter {
        term.isEmpty() || it.id == number || term in it.type.title.markTerm() || term in it.text.markTerm()
    }.sortedWith(compareBy<Mark> { if (it.tsUtcMs > 0) it.tsUtcMs else Long.MAX_VALUE }.thenBy { it.id })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchivedMarks(
    marks: List<Mark>, start: Long, end: Long,
    remove: ((Mark) -> Unit)? = null, restore: (() -> Unit)? = null, onOpen: (Long) -> Unit,
) {
    if (marks.isEmpty() && restore == null) return
    var expanded by rememberSaveable(start) { mutableStateOf(false) }
    val mapped = remember(marks, start, end) { marks.count { it.replayStatus(start, end) == MarkReplay.AVAILABLE } }
    Row(
        Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.TextFaint)
            .frameAction(Palette.Geo, "Открыть список меток") { expanded = true }.heightIn(min = 56.dp).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Place, null, tint = Palette.Geo)
        Column(Modifier.weight(1f)) {
            Text("Метки похода · ${marks.size}", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (mapped != marks.size) {
                Text("На карте · $mapped из ${marks.size}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Geo)
    }
    if (!expanded) return
    ModalBottomSheet(
        onDismissRequest = { expanded = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 460.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        containerColor = lerp(Palette.Surface, Palette.SurfaceHigh, .6f),
        contentColor = Palette.Text,
        scrimColor = Color.Black.copy(alpha = .54f),
        dragHandle = { BottomSheetDefaults.DragHandle(width = 34.dp, height = 3.dp, color = Palette.TextDim) },
    ) {
        var query by rememberSaveable { mutableStateOf("") }
        var deleting by remember(start) { mutableStateOf<Mark?>(null) }
        deleting?.takeIf { it in marks }?.let { pin ->
            RemoveMarkDialog(pin, false, { deleting = null }) { remove?.invoke(pin) }
        }
        val visible = remember(marks, query) { archiveMarkRows(marks, query) }
        val focus = LocalFocusManager.current
        LazyColumn(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Place, null, Modifier.padding(end = 9.dp).size(21.dp), tint = Palette.Geo)
                    Text("Метки · ${visible.size}", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, color = Palette.Text)
                    IconButton(onClick = { expanded = false }) { Icon(Icons.Filled.Close, "Закрыть метки") }
                }
            }
            if (restore != null) item { TextButton(restore) { Text("Вернуть скрытые метки") } }
            if (marks.size > 4 || query.isNotEmpty()) item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
                    textStyle = MaterialTheme.typography.bodyMedium, shape = RoundedCornerShape(7.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Palette.Geo.copy(alpha = .56f),
                        unfocusedBorderColor = Palette.Outline,
                        focusedContainerColor = Palette.Surface,
                        unfocusedContainerColor = Palette.Surface,
                    ),
                    leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = Palette.TextDim) },
                    placeholder = { Text("Подпись, тип или №", style = MaterialTheme.typography.bodyMedium) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    trailingIcon = if (query.isEmpty()) null else ({
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, "Очистить поиск меток", tint = Palette.Geo)
                        }
                    }),
                )
            }
            if (visible.isEmpty()) item {
                Text("Метки не найдены", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
            items(visible) { mark ->
                ArchivedMarkRow(mark, mark.replayStatus(start, end), if (remove != null) ({ deleting = mark }) else null) {
                    expanded = false
                    onOpen(if (mark.isPlanned && mark.tsUtcMs !in start..end) end else mark.tsUtcMs)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchivedMarkRow(mark: Mark, status: MarkReplay, remove: (() -> Unit)?, onOpen: () -> Unit) {
    val available = status == MarkReplay.AVAILABLE
    val accent = if (available) Palette.Geo else Palette.TextDim
    val action = if (!available) Modifier else Modifier.frameAction(Palette.Geo, "Открыть момент на карте", onClick = onOpen)
    Row(
        Modifier.fillMaxWidth().readingPanelSurface(if (available) Palette.Geo else Palette.Outline)
            .then(action).heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val prefix = SpanStyle(color = Palette.TextDim, fontSize = MaterialTheme.typography.labelMedium.fontSize)
            Text(buildAnnotatedString {
                if (mark.id >= 0) withStyle(prefix) { append("№${mark.id} · ") }
                append(mark.text.ifBlank { mark.type.title })
            }, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (mark.tsUtcMs > 0L) {
                Text("${Fmt.dayMonth(mark.tsUtcMs)} · ${Fmt.timeSec(mark.tsUtcMs)}",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (mark.isPlanned) {
                    Text("На телефоне", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                } else if (mark.id >= 0 && mark.text.isNotBlank()) {
                    Text(mark.type.title, style = MaterialTheme.typography.labelMedium, color = markColor(mark.type))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(when (status) {
                        MarkReplay.AVAILABLE -> Icons.Filled.Place
                        MarkReplay.NO_POSITION -> Icons.Filled.LocationOff
                        else -> Icons.Filled.Timer
                    }, null, Modifier.size(14.dp), tint = accent)
                    Text(status.status, style = MaterialTheme.typography.labelMedium, color = accent)
                }
            }
        }
        if (remove != null) IconButton(onClick = remove) {
            Icon(Icons.Filled.DeleteOutline, "Удалить метку ${mark.text.ifBlank { mark.type.title }}", tint = Palette.TextDim)
        }
        if (available) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.Geo)
    }
}
