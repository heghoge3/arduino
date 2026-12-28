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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val quick: () -> Unit,
    val restore: (() -> Unit)? = null,
)

@Composable
private fun MarkCheck(canChoose: Boolean, number: Int?, color: androidx.compose.ui.graphics.Color) {
    // Keep the square centred and the title in place when a mark is toggled.
    val room = with(LocalDensity.current) { 16.sp.toDp() }
    Box(Modifier.widthIn(min = 32.dp), contentAlignment = Alignment.Center) {
        val icon = when {
            !canChoose -> Icons.Filled.LocationOff
            number != null -> Icons.Filled.CheckBox
            else -> Icons.Filled.CheckBoxOutlineBlank
        }
        Icon(icon, null, Modifier.padding(vertical = room).size(22.dp), tint = color)
        if (number != null) {
            Text(number.toString(), Modifier.align(Alignment.TopEnd).clearAndSetSemantics {
                contentDescription = "Порядок выбора: $number"
            }, style = MaterialTheme.typography.labelLarge, lineHeight = 16.sp, maxLines = 1, color = color)
        }
    }
}

@Composable
internal fun GoalMarkList(plan: HikeGoalPlan, picker: MarkSelection, fix: GoalFix?) {
    val chosen = picker.selected
    val inPlan = remember(plan.goals) { plan.goals.associateBy { it.markId } }
    var query by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Mark?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var search by remember { mutableStateOf(false) }
    var gpsOnly by remember { mutableStateOf(false) }
    var origin by remember(fix != null) { mutableStateOf<GoalFix?>(null) }
    val marks = remember(picker.entries, search, query, gpsOnly, origin) {
        val filtered = if (search) findMarks(picker.entries, query, gpsOnly) else picker.entries
        val anchor = origin
        if (search && anchor != null) nearestMarks(filtered, anchor).map { it.first }
        else filtered.asReversed().sortedByDescending { it.id == START_MARK && it.canNavigate }
    }
    val stack = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f ||
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 350
    @Composable fun Quick(modifier: Modifier) {
        CompactHikeButton("Здесь", Icons.Filled.MyLocation, Palette.Geo, true, true,
            modifier.heightIn(min = 48.dp), picker.quick)
    }
    if (search) {
        OutlinedTextField(query, { query = it.take(80) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), label = { Text("Поиск меток") },
            trailingIcon = { IconButton({ search = false; query = ""; origin = null; gpsOnly = false }) {
                Icon(Icons.Filled.Close, "Завершить поиск")
            } })
        MarkSearchKeys(gpsOnly, fix != null, origin, toggleGps = { gpsOnly = !gpsOnly; origin = null },
            nearby = { refresh -> gpsOnly = false; origin = if (origin == null || refresh) fix else null })
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!stack) Quick(Modifier.weight(1f))
            CompactHikeButton("Новая метка", Icons.Filled.AddLocationAlt, Palette.Geo, true, true,
                Modifier.weight(1.45f).heightIn(min = 48.dp), picker.create)
            if (picker.entries.isNotEmpty()) IconButton(onClick = { search = true }) {
                Icon(Icons.Filled.Search, "Поиск меток", tint = Palette.Geo)
            }
        }
        if (stack) Quick(Modifier.fillMaxWidth())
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
                    }.heightIn(min = 60.dp).padding(start = 6.dp, end = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    MarkCheck(canChoose, if (selected) order + 1 else null, color)
                    Column(Modifier.weight(1f).padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val symbol = mark.pinIcon()
                            androidx.compose.foundation.Image(remember(symbol) { symbol.bitmap().asImageBitmap() },
                                null, Modifier.size(19.dp, 24.dp))
                            Text(mark.text.ifBlank { mark.type.title }, style = MaterialTheme.typography.titleMedium,
                            color = if (selected) color else Palette.Text)
                        }
                        if (mark.tsUtcMs > 0) Text(Fmt.timeSec(mark.tsUtcMs), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        val point = inPlan[mark.id]
                        Text(when {
                            !canChoose -> if (start) "Нет позиции на старте" else "Без координат"
                            point != null && !point.reached -> "В целях · точка ${point.id}"
                            point?.reached == true -> "Пройдена"
                            fix != null -> directionBetween((origin ?: fix).lat, (origin ?: fix).lon, mark.lat!!, mark.lon!!)?.description()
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
                            if (canChoose) DropdownMenuItem(text = { Text("Скопировать координаты") },
                                onClick = {
                                    more = false
                                    copyPrivateCoordinates(context, Fmt.coord(mark.lat!!, mark.lon!!))
                                })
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
            else -> "В цели · ${chosen.size}"
        }
        HikeActionButton(label, Icons.Filled.Flag, Palette.Good, true,
            Modifier.fillMaxWidth()) { picker.submit(true) }
        if (plan.activeId != null) {
            CompactHikeButton("В конец списка", Icons.AutoMirrored.Filled.PlaylistAdd, Palette.Geo, true, false,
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
            if (inPlan) " Точка останется в списке целей." else "") },
        confirmButton = { TextButton({ close(); remove() }) { Text("Удалить", color = Palette.Bad) } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}
