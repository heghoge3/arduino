package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

internal class MarkSelection(
    val entries: List<Mark>,
    val selected: List<Mark>,
    val update: (List<Mark>) -> Unit,
    val submit: (Boolean) -> Unit,
    val delete: (Mark) -> Unit,
    val create: () -> Unit,
    val restore: (() -> Unit)? = null,
)

@Composable
internal fun GoalMarkList(plan: HikeGoalPlan, picker: MarkSelection, fix: GoalFix?) {
    val chosen = picker.selected
    val inPlan = remember(plan.goals) { plan.goals.associateBy { it.markId } }
    var query by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Mark?>(null) }
    val marks = remember(picker.entries, query) {
        val term = query.trim()
        picker.entries.asReversed().sortedByDescending { it.id == START_MARK && it.canNavigate }
            .filter { it.text.contains(term, true) ||
            it.type.title.contains(term, true) || it.id >= 0 && it.id.toString() == term.removePrefix("#") }
    }
    HikeActionButton("Новая метка", Icons.Filled.AddLocationAlt, Palette.Geo, true,
        Modifier.fillMaxWidth(), picker.create)
    if (picker.entries.size > 6) {
        OutlinedTextField(query, { query = it.take(80) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), label = { Text("Поиск меток") },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Очистить поиск") } })
    }
    if (marks.isEmpty()) Text("Метки не найдены", color = Palette.TextDim)
    else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 296.dp).readingPanelSurface().testTag("goal-mark-list")) {
        itemsIndexed(marks, key = { _, mark -> mark.id }) { index, mark ->
            if (index > 0) HorizontalDivider(color = Palette.Outline)
            val order = chosen.indexOf(mark)
            val selected = order >= 0
            val start = mark.id == START_MARK
            val canChoose = mark.canNavigate
            val color = when {
                selected -> Palette.Good
                !canChoose -> Palette.TextDim
                else -> Palette.Geo
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).testTag("pick-mark-${mark.id}")
                    .toggleable(selected, enabled = canChoose, role = Role.Checkbox) {
                        picker.update(if (selected) chosen - mark else chosen + mark)
                    }.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (selected) Text((order + 1).toString(), Modifier.widthIn(min = 22.dp),
                        style = MaterialTheme.typography.titleLarge, color = color)
                    else Icon(if (canChoose) Icons.Filled.CheckBoxOutlineBlank else Icons.Filled.LocationOff,
                        null, Modifier.size(22.dp), tint = color)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(mark.text.ifBlank { mark.type.title }, style = MaterialTheme.typography.titleMedium,
                            color = if (selected) color else Palette.Text)
                        val point = inPlan[mark.id]
                        Text(when {
                            !canChoose -> if (start) "Нет позиции на старте" else "Без координат"
                            point != null && !point.reached -> "В маршруте · точка ${point.id}"
                            point?.reached == true -> "Пройдена"
                            fix != null -> directionBetween(fix.lat, fix.lon, mark.lat!!, mark.lon!!)?.description()
                                ?: Fmt.coord(mark.lat, mark.lon)
                            else -> Fmt.coord(mark.lat!!, mark.lon!!)
                        }, color = if (selected) color else Palette.TextDim, style = MaterialTheme.typography.labelLarge)
                    }
                }
                key(mark.id) {
                    var more by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ more = true }) { Icon(Icons.Filled.MoreVert, "Действия с меткой ${mark.text.ifBlank { mark.type.title }}") }
                        DropdownMenu(more, { more = false }) {
                            DropdownMenuItem(text = { Text("Удалить метку", color = Palette.Bad) },
                                onClick = { more = false; pending = mark })
                        }
                    }
                }
            }
        }
    }
    if (chosen.isNotEmpty()) {
        val label = when {
            chosen.singleOrNull()?.id == START_MARK -> "К старту"
            chosen.size == 1 -> "Выбрать целью"
            plan.activeId != null -> "В начало · ${chosen.size}"
            else -> "В маршрут · ${chosen.size}"
        }
        HikeActionButton(label, Icons.Filled.Flag, Palette.Good, true,
            Modifier.fillMaxWidth()) { picker.submit(true) }
        if (plan.activeId != null) {
            CompactHikeButton("В конец маршрута", Icons.AutoMirrored.Filled.PlaylistAdd, Palette.Geo, true, false,
                Modifier.fillMaxWidth().heightIn(min = 48.dp)) { picker.submit(false) }
        }
    } else if (marks.any { it.canNavigate }) {
        Text("Выберите метки по порядку.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
    picker.restore?.let { restore ->
        TextButton(onClick = restore) { Text("Вернуть скрытые метки") }
    }
    pending?.takeIf { it in picker.entries }?.let { mark ->
        RemoveMarkDialog(mark, mark.id in inPlan, { pending = null }) { picker.delete(mark) }
    }
}

@Composable
internal fun RemoveMarkDialog(mark: Mark, inPlan: Boolean, close: () -> Unit, remove: () -> Unit) {
    val source = when {
        mark.isPlanned -> "Метка будет удалена с телефона."
        mark.id == START_MARK -> "Старт скроется в приложении. Его можно вернуть."
        else -> "Метка скроется в приложении. На приборе запись останется."
    }
    AlertDialog(onDismissRequest = close,
        title = { Text("Удалить метку?") },
        text = { Text(mark.text.ifBlank { mark.type.title } + "\n" + source +
            if (inPlan) " Точка останется в маршруте." else "") },
        confirmButton = { TextButton({ close(); remove() }) { Text("Удалить", color = Palette.Bad) } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}
