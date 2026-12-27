package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.key
import com.vabugeode.app.data.HikeGoal
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.GoalDirection
import com.vabugeode.app.data.GOAL_RADIUS_M
import com.vabugeode.app.data.GOAL_NAME_LIMIT
import com.vabugeode.app.data.directionTo
import kotlin.math.roundToInt
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.GoalIcon
import com.vabugeode.app.data.HikeGoalPlan
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette

internal class GoalActions(
    val coordinates: () -> Unit,
    val toStart: (() -> Unit)?,
    val rename: (Int, String) -> Unit,
    val navigate: (Int) -> Unit,
    val locate: (HikeGoal) -> Unit,
    val send: ((HikeGoal?) -> Unit)?,
)

internal fun GoalDirection.description(): String {
    val distance = if (metres < 1000) "${metres.roundToInt()} м" else "${Fmt.num(metres / 1000.0, 2)} км"
    return when {
        metres <= GOAL_RADIUS_M -> "Рядом · $distance"
        trueBearing != null -> "$distance · $trueBearing° ${Fmt.compass(trueBearing.toDouble())}"
        else -> distance
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HikeGoalsSheet(
    plan: HikeGoalPlan,
    newIcon: GoalIcon,
    onNewIcon: (GoalIcon) -> Unit,
    onAdd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onChangeIcon: (Int, GoalIcon) -> Unit,
    onRemove: (Int) -> Unit,
    addedGoal: Int?,
    onUndo: (Int) -> Unit,
    onClose: () -> Unit,
    fix: GoalFix? = null,
    actions: GoalActions? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Bg,
        contentColor = Palette.Text,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Точки маршрута", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Geo)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть точки") }
            }
            if (plan.key == null) {
                Text("Начните поход, чтобы отмечать точки на телефоне.", color = Palette.TextDim)
                return@Column
            }
            if (plan.recovered) {
                Text("Часть данных точек не удалось прочитать. Проверьте маршрут. Исходная копия сохранена на телефоне.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
            }
            if (addedGoal != null && plan.goals.any { it.id == addedGoal }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Точка $addedGoal сохранена на телефоне", Modifier.weight(1f), color = Palette.Good)
                    TextButton(onClick = { onUndo(addedGoal) }) { Text("Отменить") }
                }
            }
            if (plan.goals.isEmpty()) {
                Text("Выберите значок и добавьте первую точку. До сохранения можно проверить координаты.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            } else {
                val count = plan.goals.count { it.reached }
                Text(if (count == plan.goals.size) "Все точки пройдены" else "Пройдено $count из ${plan.goals.size}",
                    style = MaterialTheme.typography.titleMedium, color = if (count == plan.goals.size) Palette.Good else Palette.Text)
                Text(if (fix == null) "Для расстояния и азимута ждём свежую позицию GPS."
                    else "По прямой от позиции GPS. Азимут от истинного севера.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            var pendingRemoval by remember(plan.key) { mutableStateOf<Int?>(null) }
            var editing by remember(plan.key) { mutableStateOf<Int?>(null) }
            plan.goals.firstOrNull { it.id == pendingRemoval }?.let { point ->
                AlertDialog(
                    onDismissRequest = { pendingRemoval = null },
                    title = { Text("Убрать точку ${point.id}?") },
                    text = { Text(listOf(point.name, Fmt.coord(point.lat, point.lon)).filter { it.isNotBlank() }.joinToString("\n")) },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingRemoval = null
                            onRemove(point.id)
                        }) { Text("Убрать точку", color = Palette.Bad) }
                    },
                    dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Отмена") } },
                )
            }
            plan.goals.firstOrNull { it.id == editing }?.let { point ->
                var name by remember(point.id) { mutableStateOf(point.name) }
                AlertDialog(
                    onDismissRequest = { editing = null }, title = { Text("Название точки ${point.id}") },
                    text = {
                        OutlinedTextField(name, { if (it.length <= GOAL_NAME_LIMIT) name = it }, singleLine = true,
                            label = { Text("Название") }, supportingText = { Text("${name.length}/$GOAL_NAME_LIMIT") })
                    },
                    confirmButton = { TextButton(onClick = { actions?.rename?.invoke(point.id, name); editing = null }) { Text("Сохранить") } },
                    dismissButton = { TextButton(onClick = { editing = null }) { Text("Отмена") } },
                )
            }
            val context = LocalContext.current
            val activeId = plan.activeId
            val inlineArrows = LocalConfiguration.current.screenWidthDp >= 224 + 156 * LocalDensity.current.fontScale
            plan.goals.forEachIndexed { index, goal -> key(goal.id) {
                val active = goal.id == activeId
                var chooseIcon by remember { mutableStateOf(false) }
                var more by remember { mutableStateOf(false) }
                val id = goal.id
                @Composable fun ReorderButtons() {
                    IconButton(enabled = index > 0, onClick = { onMove(id, -1) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Поднять точку $id")
                    }
                    IconButton(enabled = index < plan.goals.lastIndex, onClick = { onMove(id, 1) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Опустить точку $id")
                    }
                }
                HorizontalDivider(color = Palette.Outline)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { chooseIcon = true }, modifier = Modifier.semantics { contentDescription = "Значок точки $id" }) {
                            Text(goal.icon.glyph, style = MaterialTheme.typography.titleLarge, color = if (active) Palette.Geo else Palette.TextDim)
                        }
                        DropdownMenu(expanded = chooseIcon, onDismissRequest = { chooseIcon = false }) {
                            GoalIcon.entries.forEach { icon ->
                                DropdownMenuItem(text = { Text(icon.title) }, onClick = { chooseIcon = false; onChangeIcon(id, icon) })
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        if (goal.name.isNotEmpty()) Text(goal.name, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                        Text(when {
                            goal.reached -> "Точка $id · пройдена"
                            active -> "Точка $id · активная"
                            else -> "Точка $id"
                        }, style = MaterialTheme.typography.labelLarge, color = if (active) Palette.Geo else Palette.TextDim)
                        Text(Fmt.coord(goal.lat, goal.lon), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        fix?.directionTo(goal)?.let {
                            Text(it.description(), style = MaterialTheme.typography.labelMedium, color = if (active) Palette.Geo else Palette.Text)
                        }
                    }
                    if (inlineArrows && plan.goals.size > 1) ReorderButtons()
                    Box {
                        IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "Действия с точкой $id") }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            if (actions != null) {
                                if (!active) DropdownMenuItem(
                                    text = { Text(if (goal.reached) "Пройти ещё раз" else "Сделать следующей") },
                                    onClick = { more = false; actions.navigate(id) })
                                DropdownMenuItem(text = { Text("Показать на карте") }, onClick = { more = false; actions.locate(goal) })
                                if (actions.send != null) DropdownMenuItem(text = { Text("Отправить на прибор") },
                                    onClick = { more = false; actions.send.invoke(goal) })
                                DropdownMenuItem(text = { Text("Переименовать") }, onClick = { more = false; editing = id })
                            }
                            DropdownMenuItem(text = { Text("Скопировать координаты") }, onClick = {
                                more = false
                                copyPrivateCoordinates(context, "${goal.lat.goalText()}, ${goal.lon.goalText()}")
                            })
                            DropdownMenuItem(text = { Text("Убрать точку $id", color = Palette.Bad) },
                                onClick = { more = false; pendingRemoval = id })
                        }
                    }
                }
                if (!inlineArrows && plan.goals.size > 1) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { ReorderButtons() }
                }
            } }
            HorizontalDivider(color = Palette.Outline)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GoalIcon.entries.forEach { icon ->
                    FilterChip(
                        selected = newIcon == icon, onClick = { onNewIcon(icon) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Palette.Geo.copy(alpha = 0.18f),
                            selectedLabelColor = Palette.Geo),
                        label = { Text("${icon.glyph}  ${icon.title}") },
                    )
                }
            }
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Добавить на карте") }
            if (actions != null) {
                OutlinedButton(onClick = actions.coordinates, modifier = Modifier.fillMaxWidth()) { Text("Ввести координаты") }
                actions.send?.let { send -> TextButton(onClick = { send(null) }) { Text("Цель на приборе") } }
                actions.toStart?.let { TextButton(onClick = it) { Text("К первой точке GPS") } }
            }
            Text("Прибытие засчитывается по двум замерам GPS в радиусе 25 м во время записи.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text(if (actions?.send != null) "Для стрелки прибора выберите точку в меню ⋮ и подтвердите отправку. Автосмены на приборе нет."
                else "Точки хранятся на телефоне. Стрелка прибора не меняется.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
}

internal const val GOAL_ICON_DP = 24

internal fun goalIconName(icon: GoalIcon, active: Boolean) = "hike-goal-${icon.name}-$active"

internal fun goalIconBitmap(icon: GoalIcon, active: Boolean): Bitmap {
    val scale = 4
    val pixels = GOAL_ICON_DP * scale
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).apply { density = 160 * scale }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (active) Palette.Geo.toArgb() else android.graphics.Color.argb(120, 157, 167, 180)
        style = Paint.Style.FILL
    }
    Canvas(bitmap).apply {
        scale(scale.toFloat(), scale.toFloat())
        when (icon) {
            GoalIcon.CIRCLE -> drawCircle(12f, 12f, 7f, paint)
            GoalIcon.DIAMOND -> drawPath(Path().apply {
                moveTo(12f, 3f)
                lineTo(21f, 12f)
                lineTo(12f, 21f)
                lineTo(3f, 12f)
                close()
            }, paint)
        }
    }
    return bitmap
}
