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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.vector.ImageVector
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.quietClick
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
    val toStart: (() -> Unit)?,
    val rename: (Int, String) -> Unit,
    val navigate: (Int) -> Unit,
    val locate: (HikeGoal) -> Unit,
    val send: ((HikeGoal?) -> Unit)?,
    val project: ((Double, Double) -> Unit)? = null,
)

internal fun GoalDirection.description(): String {
    val distance = if (metres < 1000) "${metres.roundToInt()} м" else "${Fmt.num(metres / 1000.0, 2)} км"
    return when {
        metres <= GOAL_RADIUS_M -> "Рядом · $distance"
        trueBearing != null -> "$distance · $trueBearing° ${Fmt.compass(trueBearing.toDouble())}"
        else -> distance
    }
}

@Composable
internal fun HikeGoalsSheet(
    plan: HikeGoalPlan,
    onMove: (Int, Int) -> Unit,
    onChangeIcon: (Int, GoalIcon) -> Unit,
    onRemove: (Int) -> Unit,
    addedGoal: Int?,
    onUndo: (Int) -> Unit,
    onClose: () -> Unit,
    fix: GoalFix? = null,
    actions: GoalActions? = null,
    picker: MarkSelection? = null,
    browse: Boolean = false,
    onBrowse: (Boolean) -> Unit = {},
) {
    var origin by remember(plan.key) { mutableStateOf<HikeGoal?>(null) }
    val anchor = origin?.takeIf { point -> plan.goals.any { it == point } }
    if (anchor != null && actions?.project != null) {
        BearingPointSheet(anchor, { origin = null }, actions.project)
        return
    }
    androidx.compose.runtime.LaunchedEffect(anchor) { if (anchor == null) origin = null }
    var roadbook by remember(plan.key) { mutableStateOf(false) }
    val hasLegs = plan.key != null && plan.goals.count { !it.reached } > 1
    if (roadbook && hasLegs) {
        GoalRoadbook(plan, actions?.locate) { roadbook = false }
        return
    }
    androidx.compose.runtime.LaunchedEffect(hasLegs) { if (!hasLegs) roadbook = false }
    HikeConfirmationSheet(onDismiss = onClose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Точки маршрута", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть точки") }
        }
        if (plan.key == null) {
            Text("Начните поход, чтобы отмечать точки на телефоне.", color = Palette.TextDim)
            return@HikeConfirmationSheet
        }
        if (plan.recovered) {
            Text("Часть данных точек не удалось прочитать. Проверьте маршрут. Исходная копия сохранена на телефоне.",
                style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
        }
        if (picker != null) {
            val small = LocalDensity.current.fontScale > 1.25f || LocalConfiguration.current.screenWidthDp < 350
            Row(Modifier.fillMaxWidth().selectableGroup().readingPanelSurface()) {
                for (pins in listOf(false, true)) {
                    val current = pins == browse
                    ConsoleKey(Palette.Geo, { onBrowse(pins) }, Modifier.weight(1f), selected = current) {
                        val title = if (pins) "Метки" else "Маршрут"
                        val count = if (pins) picker.entries.size else plan.goals.size
                        Text(if (small) title else "$title · $count",
                            style = MaterialTheme.typography.titleMedium, color = if (current) Palette.Geo else Palette.TextDim)
                    }
                }
            }
            if (browse) {
                GoalMarkList(plan, picker, fix)
                return@HikeConfirmationSheet
            }
        }
        if (addedGoal != null && plan.goals.any { it.id == addedGoal }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Точка $addedGoal добавлена в маршрут", Modifier.weight(1f), color = Palette.Good)
                TextButton(onClick = { onUndo(addedGoal) }) { Text("Отменить") }
            }
        }
        if (plan.goals.isEmpty()) {
            Text("Выберите одну или несколько меток для маршрута.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        } else {
            val count = plan.goals.count { it.reached }
            Text(if (count == plan.goals.size) "Все точки пройдены" else "Пройдено $count из ${plan.goals.size}",
                style = MaterialTheme.typography.titleMedium, color = if (count == plan.goals.size) Palette.Good else Palette.Text)
            if (fix == null) Text("Для расстояния и азимута ждём GPS.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        val home = actions?.toStart
        if (hasLegs || home != null) {
            val stacked = LocalConfiguration.current.screenWidthDp < 350 || LocalDensity.current.fontScale > 1.15f
            @Composable fun Commands(button: Modifier) {
                if (hasLegs) CompactHikeButton("Между точками", Icons.Filled.Route, Palette.Geo, true, true,
                    button.heightIn(min = 48.dp)) { roadbook = true }
                if (home != null) CompactHikeButton("К старту", Icons.Filled.GpsFixed, Palette.Geo, true, true,
                    button.heightIn(min = 48.dp), home)
            }
            if (stacked) Commands(Modifier.fillMaxWidth()) else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Commands(Modifier.weight(1f))
                }
            }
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
        val sideArrows = LocalConfiguration.current.screenWidthDp >= 180 + 156 * LocalDensity.current.fontScale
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
            Row(Modifier.fillMaxWidth().readingPanelSurface(if (active) Palette.Geo else Palette.TextDim)
                .padding(vertical = if (sideArrows && plan.goals.size > 1) 3.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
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
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                if (sideArrows && plan.goals.size > 1) Column { ReorderButtons() }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "Действия с точкой $id") }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        if (actions != null) {
                            if (!active) DropdownMenuItem(
                                text = { Text(if (goal.reached) "Пройти ещё раз" else "Сделать следующей") },
                                onClick = { more = false; actions.navigate(id) })
                            DropdownMenuItem(text = { Text("Показать на карте") }, onClick = { more = false; actions.locate(goal) })
                            if (actions.project != null) DropdownMenuItem(text = { Text("Точка по азимуту") },
                                onClick = { more = false; origin = goal })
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
            if (!sideArrows && plan.goals.size > 1) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Порядок", Modifier.weight(1f), color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                    ReorderButtons()
                }
            }
        } }
        if (picker != null && plan.goals.isEmpty()) {
            HikeActionButton("Выбрать метки", Icons.Filled.Route, Palette.Geo, true,
                Modifier.fillMaxWidth()) { onBrowse(true) }
        }
        actions?.send?.let { send ->
            Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
                GoalLink("Цель на приборе", Icons.Filled.Memory) { send(null) }
            }
        }
        var help by remember { mutableStateOf(false) }
        PanelDisclosure("Как работают цели", help, { help = !help })
        if (help) {
            Text("Расстояние по прямой от GPS. Азимут от истинного севера.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            Text("Прибытие засчитывается по двум замерам GPS в радиусе 25 м во время записи.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            Text(if (actions?.send != null) "Для стрелки прибора выберите точку в меню ⋮ и подтвердите отправку. Автосмены на приборе нет."
                else "Точки хранятся на телефоне. Стрелка прибора не меняется.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
    }
}

@Composable
internal fun GoalLink(label: String, icon: ImageVector, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().quietClick(onClick = action).heightIn(min = 50.dp).padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = Palette.Geo)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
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
