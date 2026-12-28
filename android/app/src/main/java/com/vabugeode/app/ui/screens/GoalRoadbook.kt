package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.GpsFixed
import com.vabugeode.app.data.GoalFix
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeGoal
import com.vabugeode.app.data.HikeGoalPlan
import com.vabugeode.app.data.legs
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

@Composable
internal fun GoalRoadbook(
    plan: HikeGoalPlan, locate: ((HikeGoal) -> Unit)?, fix: GoalFix?, backToList: () -> Unit,
) {
    var reverse by remember(plan.key) { mutableStateOf(false) }
    val legs = remember(plan.goals, reverse) { plan.legs(reverse) }
    // Leave the reading if the remaining route changes, never switch legs silently.
    var checking by remember(legs) { mutableStateOf(false) }
    if (checking && !legs.isNullOrEmpty()) {
        LegCheckSheet(legs, fix) { checking = false }
        return
    }
    var cards by remember(legs) { mutableStateOf(false) }
    if (cards && !legs.isNullOrEmpty()) {
        TrailCardSheet(legs) { cards = false }
        return
    }
    var meeting by remember(legs) { mutableStateOf(false) }
    if (meeting && legs != null && legs.size > 1) {
        MeetingSheet(legs, locate) { meeting = false }
        return
    }
    HikeConfirmationSheet(onDismiss = backToList) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = backToList) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "К списку точек", tint = Palette.Geo)
            }
            Text("Между точками", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
        }
        if (legs.isNullOrEmpty()) {
            Text("Проверьте координаты оставшихся точек.", color = Palette.Warn)
            return@HikeConfirmationSheet
        }
        val metres = legs.sumOf { it.direction.metres }
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Длина отрезков")
            if (metres < 1000) BigValue(metres.roundToInt().toString(), "м", Palette.Geo, 34.sp)
            else BigValue(Fmt.num(metres / 1000, 2), "км", Palette.Geo,
                if (metres > 999999 && LocalDensity.current.fontScale > 1.3f) 22.sp else 34.sp)
            Text("От точки ${legs.first().from.id} до точки ${legs.last().to.id}", color = Palette.Text,
                style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.fillMaxWidth().selectableGroup().readingPanelSurface()) {
            for (back in listOf(false, true)) {
                ConsoleKey(Palette.Geo, { reverse = back }, Modifier.weight(1f), selected = reverse == back) {
                    Text(if (back) "Обратно" else "По плану", color = if (reverse == back) Palette.Geo else Palette.TextDim,
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Text("Азимут от истинного севера", style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            legs.forEachIndexed { index, leg ->
                if (index > 0) HorizontalDivider(color = Palette.Outline)
                val destination = leg.to
                val click = if (locate == null) Modifier else Modifier.quietClick("Показать точку ${destination.id} на карте") {
                    locate(destination)
                }
                Row(Modifier.fillMaxWidth().then(click).heightIn(min = 62.dp).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val name = destination.name.ifBlank { "Точка ${destination.id}" }
                        Text("${leg.from.id} → ${destination.id} · $name", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                        Text(leg.direction.description(), color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
                    }
                    if (locate != null) Icon(Icons.Outlined.Place, null, Modifier.size(19.dp), tint = Palette.Geo)
                }
            }
        }
        CompactHikeButton("Сверить с GPS", Icons.Outlined.GpsFixed, Palette.Geo, true, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { checking = true }
        CompactHikeButton("По участкам", Icons.Outlined.Route, Palette.Geo, true, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { cards = true }
        if (legs.size > 1) {
            CompactHikeButton("Встреча групп", Icons.Outlined.Groups, Palette.Geo, true, false,
                Modifier.fillMaxWidth().heightIn(min = 48.dp)) { meeting = true }
        }
        Text("Только непройденные точки. Показаны прямые отрезки без подхода к первой точке. Тропы и рельеф не учтены. Порядок целей не меняется.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}
