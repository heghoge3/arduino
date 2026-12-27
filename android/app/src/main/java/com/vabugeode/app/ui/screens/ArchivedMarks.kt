package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vabugeode.app.model.Mark
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

internal enum class MarkReplay(val status: String) {
    AVAILABLE("На карте"), NO_POSITION("Без координат"), NO_TIME("Время неизвестно"), OUTSIDE("Вне времени похода"),
}

/** A mark without a position remains in the journal. Never substitute a nearby track point. */
internal fun Mark.replayStatus(start: Long, end: Long) = when {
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
    marks: List<Mark>, start: Long, end: Long, onOpen: (Long) -> Unit,
) {
    if (marks.isEmpty()) return
    var expanded by rememberSaveable(start) { mutableStateOf(false) }
    val mapped = remember(marks, start, end) { marks.count { it.replayStatus(start, end) == MarkReplay.AVAILABLE } }
    Row(
        Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.TextFaint)
            .quietClick("Открыть список меток") { expanded = true }.heightIn(min = 56.dp).padding(12.dp),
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
        containerColor = Palette.Bg, contentColor = Palette.Text, sheetMaxWidth = 500.dp,
    ) {
        var query by rememberSaveable { mutableStateOf("") }
        val visible = remember(marks, query) { archiveMarkRows(marks, query) }
        val focus = LocalFocusManager.current
        LazyColumn(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Метки · ${visible.size}", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, color = Palette.Geo)
                    IconButton(onClick = { expanded = false }) { Icon(Icons.Filled.Close, "Закрыть метки") }
                }
            }
            if (marks.size > 4 || query.isNotEmpty()) item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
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
                val status = mark.replayStatus(start, end)
                val available = status == MarkReplay.AVAILABLE
                HorizontalDivider(color = Palette.Outline)
                val action = if (!available) Modifier else Modifier.quietClick("Открыть момент на карте") {
                    expanded = false
                    onOpen(mark.tsUtcMs)
                }
                Row(Modifier.fillMaxWidth().then(action).heightIn(min = 56.dp).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("№${mark.id} · ${mark.text.ifBlank { mark.type.title }}",
                            style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                        if (mark.tsUtcMs > 0L) {
                            Text("${Fmt.dayMonth(mark.tsUtcMs)} · ${Fmt.timeSec(mark.tsUtcMs)}",
                                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                        }
                        val kind = if (mark.text.isBlank()) "" else "${mark.type.title} · "
                        Text(kind + status.status, style = MaterialTheme.typography.labelMedium,
                            color = if (available) Palette.Geo else Palette.TextDim)
                    }
                    if (available) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Geo)
                }
            }
        }
    }
}
