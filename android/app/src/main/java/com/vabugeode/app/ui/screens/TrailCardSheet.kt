package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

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
        } else key(leg, next) {
            val angle = leg.turnAtEnd(next)
            Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Поворот · ${leg.to.label}")
                if (angle == null) {
                    Text("Угол не определён. Проверьте длину участков и координаты.",
                        color = Palette.Warn, style = MaterialTheme.typography.bodyMedium)
                } else {
                    TurnReading(angle)
                }
                HorizontalDivider(color = Palette.Outline)
                Text("Дальше · ${next.to.label}", style = MaterialTheme.typography.titleMedium)
                Text(next.direction.description(), style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
            }
        }
        if (walkingPairs(leg.direction.metres, rate) != null) {
            CompactHikeButton("Пары шагов", Icons.AutoMirrored.Filled.DirectionsWalk, Palette.Geo, true, false,
                Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pairs = true }
        }
        Text(if (next == null) "Расстояние по прямой. Азимут от истинного севера."
            else "Азимут от истинного севера. Поворот между прямыми участками плана может отличаться от изгиба тропы.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TurnReading(angle: Int) {
    val turn = when {
        angle == 0 -> "Прямо"
        abs(angle) == 180 -> "Разворот"
        angle > 0 -> "Направо"
        else -> "Налево"
    }
    @Composable fun Reading() {
        Column {
            Text(turn, style = MaterialTheme.typography.titleMedium)
            BigValue("${abs(angle)}°", "", Palette.Geo, 38.sp)
        }
    }
    if (LocalDensity.current.fontScale > 1.3f) {
        TurnArrow(angle)
        Reading()
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        TurnArrow(angle)
        Reading()
    }
}

@Composable
private fun TurnArrow(angle: Int) {
    Canvas(Modifier.size(108.dp)) {
        val r = size.minDimension / 2
        val width = 3.dp.toPx()
        val start = Offset(center.x, r * 1.84f)
        drawCircle(Palette.Outline, r * .97f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        drawLine(Palette.SunsetSun, start, center, width, StrokeCap.Round)
        drawCircle(Palette.SunsetSun, 4.dp.toPx(), start)
        // Offset the exit line on a U-turn to keep both directions visible.
        val offset = when {
            abs(angle) < 160 -> 0f
            angle > 0 -> -r * .25f
            else -> r * .25f
        }
        rotate(angle.toFloat()) {
            val tip = Offset(center.x + offset, r * .23f)
            val root = center + Offset(offset, 0f)
            if (offset != 0f) drawLine(Palette.Geo, center, root, width, StrokeCap.Round)
            drawLine(Palette.Geo, root, tip, width, StrokeCap.Round)
            for (i in listOf(-1, 1)) drawLine(Palette.Geo, tip, tip + Offset(i * r * .14f, r * .22f), width, StrokeCap.Round)
        }
        drawCircle(Palette.Geo, 4.dp.toPx())
    }
}
