package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

internal class ReturnOption(val start: Mark, val confirm: () -> Unit)

@Composable
internal fun ReturnPathPreview(
    plan: HikeGoalPlan, option: ReturnOption, direct: () -> Unit, back: () -> Unit,
) {
    val home = remember(option.start) {
        HikeGoal(0, option.start.lat!!, option.start.lon!!, GoalIcon.CIRCLE, name = "Старт")
    }
    val points = remember(plan.goals, home) { plan.goals.asReversed() + home }
    val screen = LocalConfiguration.current
    val large = LocalDensity.current.fontScale > 1.3f
    // Keep both choices in view, allowing the list to scroll independently of the controls.
    val maxListHeight = (screen.screenHeightDp - if (large) 356 else 298).coerceIn(144, 310).dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к целям", tint = Palette.Geo)
        }
        Text("Возврат", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
    Text("Между целями по прямой", color = Palette.TextDim,
        style = MaterialTheme.typography.labelMedium)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxListHeight).readingPanelSurface().testTag("back-path")) {
        items(points.size) { i ->
            val goal = points[i]
            val color = when (i) {
                0 -> Palette.TextDim
                points.lastIndex -> Palette.Good
                else -> Palette.Geo
            }
            if (i > 0) LegDistance(points[i - 1], goal)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (large) 5.dp else 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(when (i) {
                    0 -> Icons.Filled.GpsFixed
                    points.lastIndex -> Icons.Filled.Flag
                    else -> Icons.Filled.LocationOn
                }, null, Modifier.size(19.dp), tint = color)
                Text(goal.name.ifBlank { "Цель ${plan.goals.size - i}" },
                    style = MaterialTheme.typography.titleSmall, color = color)
            }
        }
    }
    CompactHikeButton("Через цели", Icons.Filled.Route, Palette.Good, true, true,
        Modifier.fillMaxWidth().heightIn(min = 48.dp), option.confirm)
    CompactHikeButton("Сразу к старту", Icons.Filled.GpsFixed, Palette.Geo, true, true,
        Modifier.fillMaxWidth().heightIn(min = 48.dp), direct)
}
