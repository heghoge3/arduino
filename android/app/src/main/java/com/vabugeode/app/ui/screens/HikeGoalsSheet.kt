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
import androidx.compose.material.icons.filled.DeleteOutline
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.GoalIcon
import com.vabugeode.app.data.HikeGoalPlan
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette

@OptIn(ExperimentalMaterial3Api::class)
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
                Text("Начните поход, чтобы отмечать точки на телефоне.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                return@Column
            }
            if (addedGoal != null && plan.goals.any { it.id == addedGoal }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Точка $addedGoal сохранена на телефоне", Modifier.weight(1f), color = Palette.Good)
                    TextButton(onClick = { onUndo(addedGoal) }) { Text("Отменить") }
                }
            } else {
                Text("Хранятся на телефоне. Стрелка прибора не меняется.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
            var pendingRemoval by remember(plan.key) { mutableStateOf<Int?>(null) }
            plan.goals.firstOrNull { it.id == pendingRemoval }?.let { point ->
                AlertDialog(
                    onDismissRequest = { pendingRemoval = null },
                    title = { Text("Убрать точку ${point.id}?") },
                    text = { Text(Fmt.coord(point.lat, point.lon)) },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingRemoval = null
                            onRemove(point.id)
                        }) { Text("Убрать точку", color = Palette.Bad) }
                    },
                    dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Отмена") } },
                )
            }
            if (plan.goals.isEmpty()) {
                Text("Выберите значок и укажите точку на карте.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
            plan.goals.forEachIndexed { index, goal ->
                val active = goal.id == plan.activeId
                var chooseIcon by remember(goal.id) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { chooseIcon = true }, modifier = Modifier.semantics { contentDescription = "Значок точки ${goal.id}" }) {
                            Text(goal.icon.glyph, style = MaterialTheme.typography.titleLarge,
                                color = if (active) Palette.Geo else Palette.TextDim,
                                modifier = Modifier.sizeIn(minWidth = 28.dp))
                        }
                        DropdownMenu(expanded = chooseIcon, onDismissRequest = { chooseIcon = false }) {
                            GoalIcon.entries.forEach { icon ->
                                DropdownMenuItem(
                                    text = { Text(icon.title) },
                                    onClick = { chooseIcon = false; onChangeIcon(goal.id, icon) },
                                )
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                goal.reached -> "Точка ${goal.id} · пройдена"
                                active -> "Точка ${goal.id} · активная"
                                else -> "Точка ${goal.id}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) Palette.Geo else Palette.Text,
                        )
                        Text(Fmt.coord(goal.lat, goal.lon), style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                    }
                    IconButton(enabled = index > 0, onClick = { onMove(goal.id, -1) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Поднять точку ${goal.id}")
                    }
                    IconButton(enabled = index < plan.goals.lastIndex, onClick = { onMove(goal.id, 1) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Опустить точку ${goal.id}")
                    }
                    IconButton(onClick = { pendingRemoval = goal.id }) {
                        Icon(Icons.Filled.DeleteOutline, "Убрать точку ${goal.id}", tint = Palette.TextDim)
                    }
                }
                HorizontalDivider(color = Palette.Outline)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GoalIcon.entries.forEach { icon ->
                    FilterChip(
                        selected = newIcon == icon, onClick = { onNewIcon(icon) },
                        label = { Text("${icon.glyph}  ${icon.title}") },
                    )
                }
            }
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Добавить на карте") }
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
