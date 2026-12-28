package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

private val HikeGoal.stopTitle get() = name.ifBlank { "Точка $id" }

private fun displayedMinutes(seconds: Long) = (seconds + 30) / 60

private fun walkingTime(seconds: Long): String =
    if (seconds < 60) "меньше минуты" else Fmt.duration(displayedMinutes(seconds) * 60_000)
        .replace(" мин", "\u00a0мин").replace(" ч", "\u00a0ч").replace(" д", "\u00a0д")

// Subtract the same minute readings shown in both rows. Independently rounding
// three durations used to show a 23 min wait between 37 and 61 minutes.
internal fun MeetingStop.displayedWait(): String {
    val minutes = kotlin.math.abs(displayedMinutes(firstSeconds) - displayedMinutes(secondSeconds))
    return when {
        waitSeconds < 60 -> "Почти одновременно"
        firstSeconds < secondSeconds -> "А ждёт · ${walkingTime(minutes * 60)}"
        else -> "Б ждёт · ${walkingTime(minutes * 60)}"
    }
}

@Composable
internal fun MeetingSheet(legs: List<GoalLeg>, locate: ((HikeGoal) -> Unit)?, back: () -> Unit) {
    var speedA by remember(legs) { mutableIntStateOf(4) }
    var speedB by remember(legs) { mutableIntStateOf(4) }
    val plan = remember(legs, speedA, speedB) { legs.meetingPlan(speedA, speedB) }
    HikeConfirmationSheet(onDismiss = back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Вернуться к плану", tint = Palette.Geo)
            }
            Text("Встреча групп", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        }
        if (plan == null) {
            Text("Нужна промежуточная точка дальше 25 м от обоих концов пути.", color = Palette.Warn)
            return@HikeConfirmationSheet
        }
        var index by remember(plan, speedA, speedB) { mutableIntStateOf(plan.best) }
        val stop = plan.options[index]
        val time = walkingTime(stop.meetingSeconds)
        val waiting = stop.displayedWait()
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val hint = when {
                plan.options.size == 1 -> "Ориентир"
                index == plan.best -> "Меньше ждать"
                else -> "Другой вариант"
            }
            SectionLabel("$hint · №${stop.point.id}")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (plan.options.size > 1) IconButton(onClick = { if (index > 0) index-- }, enabled = index > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущее место")
                }
                Text(stop.point.stopTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Geo)
                if (plan.options.size > 1) IconButton(onClick = { if (index < plan.options.lastIndex) index++ },
                    enabled = index < plan.options.lastIndex) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующее место")
                }
            }
            HorizontalDivider(color = Palette.Outline)
            Text(if (stop.meetingSeconds < 60) "В пути меньше минуты" else "До встречи · $time",
                style = MaterialTheme.typography.titleMedium)
            Text(waiting, color = if (stop.waitSeconds < 60) Palette.Good else Palette.Warn,
                style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            GroupSpeed("А", legs.first().from, stop.fromStartM, stop.firstSeconds, speedA) { speedA = it }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Palette.Outline)
            GroupSpeed("Б", legs.last().to, stop.fromEndM, stop.secondSeconds, speedB) { speedB = it }
        }
        if (locate != null) CompactHikeButton("Место на карте", Icons.Outlined.Place, Palette.Geo, true, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { locate(stop.point) }
        Text("Старт одновременно с разных концов плана. Меняйте скорость, чтобы найти точку с меньшим ожиданием. Расчёт по прямым участкам без привалов и рельефа.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
    }
}

@Composable
private fun GroupSpeed(group: String, start: HikeGoal, metres: Double, seconds: Long, speed: Int, set: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("$group · ${start.stopTitle}", style = MaterialTheme.typography.titleMedium)
        Text("${Fmt.num(metres / 1000, 2)} км · ${walkingTime(seconds)}",
            style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (speed > 2) set(speed - 1) }, enabled = speed > 2) {
                Icon(Icons.Filled.Remove, "Медленнее · группа $group")
            }
            Text("$speed км/ч", style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
            IconButton(onClick = { if (speed < 6) set(speed + 1) }, enabled = speed < 6) {
                Icon(Icons.Filled.Add, "Быстрее · группа $group")
            }
        }
    }
}
