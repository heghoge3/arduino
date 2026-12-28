package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

internal val HikeGoal.label get() = name.ifEmpty { "Точка $id" }

@Composable
internal fun TrailCardSheet(legs: List<GoalLeg>, back: () -> Unit) {
    var index by remember(legs) { mutableIntStateOf(0) }
    val leg = legs[index]
    val next = legs.getOrNull(index + 1)
    var rate by remember(legs) { mutableIntStateOf(65) }
    var pairs by remember(leg) { mutableStateOf(false) }
    val counts = remember(legs) { mutableStateMapOf<GoalLeg, Int>() }
    if (pairs) {
        PairStepSheet(leg, rate, { rate = it }, counts) { pairs = false }
        return
    }
    HikeConfirmationSheet(onDismiss = back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Вернуться к отрезкам", tint = Palette.Geo)
            }
            Text("По участкам", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Text("${index + 1} / ${legs.size}", color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.fillMaxWidth().readingPanelSurface(), verticalAlignment = Alignment.CenterVertically) {
            if (legs.size > 1) IconButton(enabled = index > 0, onClick = { if (index > 0) index-- }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий участок")
            }
            Column(Modifier.weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${leg.from.label} → ${leg.to.label}", style = MaterialTheme.typography.titleMedium)
                Text(leg.direction.description(), style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
            }
            if (legs.size > 1) IconButton(enabled = next != null, onClick = { if (index < legs.lastIndex) index++ }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий участок")
            }
        }
        if (next == null) {
            Text("Конец плана · ${leg.to.label}", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
        } else {
            Text("Дальше · ${next.to.label}", style = MaterialTheme.typography.titleMedium)
            Text(next.direction.description(), style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
        }
        if (walkingPairs(leg.direction.metres, rate) != null) {
            CompactHikeButton("Пары шагов", Icons.AutoMirrored.Filled.DirectionsWalk, Palette.Geo, true, false,
                Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pairs = true }
        }
        Text("Расстояние по прямой. Азимут от истинного севера.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}
