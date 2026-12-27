package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.HikePace
import com.vabugeode.app.data.daylightPlan
import com.vabugeode.app.data.usableDaylightPace
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun DaylightSheet(
    nowMs: Long,
    schedule: SunSchedule?,
    pace: HikePace?,
    trustworthy: Boolean,
    position: GoalFix? = null,
    onClose: () -> Unit,
) {
    var pause by rememberSaveable { mutableIntStateOf(15) }
    var reserve by rememberSaveable { mutableIntStateOf(60) }
    val observed = pace.usableDaylightPace()
    var speed by rememberSaveable { mutableIntStateOf(if (observed != null) 0 else 4) }
    // Never switch from an observed pace to a preset without telling the walker.
    val seconds = if (speed == 0) observed else 3600 / speed
    val plan = if (trustworthy) daylightPlan(nowMs, schedule, seconds ?: 900, pause, reserve) else null
    var showShadow by rememberSaveable { mutableStateOf(false) }
    val shadow = remember(nowMs, position, plan != null) {
        if (plan != null && position != null) shadowAt(nowMs, position) else null
    }
    if (showShadow) {
        ShadowSheet(shadow) { showShadow = false }
        return
    }
    val nextRise = schedule?.next(SunSchedule.Kind.SUNRISE, nowMs)?.timeMs
    val nextSet = schedule?.next(SunSchedule.Kind.SUNSET, nowMs)?.timeMs
    fun whenAt(time: Long) = if (Fmt.dayMonth(time) == Fmt.dayMonth(nowMs)) Fmt.time(time)
        else "${Fmt.dayMonth(time)} · ${Fmt.time(time)}"
    HikeConfirmationSheet(onDismiss = onClose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.WbTwilight, null, tint = Palette.SunsetSun)
            Text("Световой день", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть расчёт") }
        }
        if (plan == null) {
            val label = when {
                !trustworthy -> "Нужны свежая позиция GPS и верное время на приборе."
                nextRise != null && (nextSet == null || nextRise < nextSet) && nextRise - nowMs in 1..86_400_000L ->
                    "Ближайший восход · ${whenAt(nextRise)}"
                else -> "Нет пары восхода и заката для текущего дня."
            }
            Text(label, color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            Text("Дальность рассчитывается только в светлое время. Сумерки в расчёт не входят.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            return@HikeConfirmationSheet
        }

        Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Закат · ${whenAt(plan.sunsetMs)}", color = Palette.SunsetSun,
                style = MaterialTheme.typography.titleMedium)
            Text("До заката · ${Fmt.duration(plan.remainingMinutes * 60_000L)}", color = Palette.Text)
            Meter(plan.walkingMinutes / plan.remainingMinutes.coerceAtLeast(1).toFloat(), Palette.Geo)
            Text("На ходьбу · ${Fmt.duration(plan.walkingMinutes * 60_000L)}",
                color = if (plan.walkingMinutes > 0) Palette.Geo else Palette.Warn,
                style = MaterialTheme.typography.titleMedium)
        }

        if (plan.walkingMinutes == 0 || seconds == null) {
            Text(if (seconds == null) "Текущий темп недоступен. Выберите скорость ниже."
                else "Привал и запас занимают всё оставшееся время.",
                color = Palette.Warn, style = MaterialTheme.typography.bodyMedium)
        } else {
            Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable fun Reading(label: String, tenths: Int) {
                    Column {
                        SectionLabel(label)
                        BigValue(Fmt.num(tenths / 10.0), "км", Palette.Geo, 32.sp)
                    }
                }
                if (LocalDensity.current.fontScale > 1.25f) {
                    Reading("В одну сторону", plan.oneWayTenthsKm)
                    Reading("До разворота", plan.outAndBackTenthsKm)
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { Reading("В одну сторону", plan.oneWayTenthsKm) }
                    Box(Modifier.weight(1f)) { Reading("До разворота", plan.outAndBackTenthsKm) }
                }
                plan.turnAtMs?.let {
                    Text("Если идти обратно · разворот в ${whenAt(it)}", color = Palette.Text,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (shadow != null) {
            HikeActionButton("Север по тени", Icons.Filled.Explore, Palette.Geo, true, Modifier.fillMaxWidth()) {
                showShadow = true
            }
        }

        Text(if (speed == 0 && seconds != null) "По треку · ${Fmt.pace(seconds)} мин/км" else "Скорость · км/ч",
            color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        DaylightOptions("speed", if (observed != null || speed == 0) listOf(0, 3, 4, 5) else listOf(3, 4, 5),
            speed, { if (it == 0) "Темп" else it.toString() }) { speed = it }
        Text("Привал · мин", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        DaylightOptions("pause", listOf(0, 15, 30, 60), pause, Int::toString) { pause = it }
        Text("Запас до заката · мин", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        DaylightOptions("reserve", listOf(30, 60, 90), reserve, Int::toString) { reserve = it }

        Text("Оценка от текущего места. Обратный путь той же длины и в том же темпе, привал после разворота. Рельеф, погода и препятствия не учтены.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DaylightOptions(
    name: String, values: List<Int>, selected: Int, label: (Int) -> String, onSelect: (Int) -> Unit,
) {
    val split = LocalDensity.current.fontScale > 1.4f && values.size > 3
    Column(Modifier.fillMaxWidth().selectableGroup().readingPanelSurface()) {
        for (row in values.chunked(if (split) 2 else values.size)) {
            Row {
                for (value in row) {
                    ConsoleKey(Palette.Geo, { onSelect(value) },
                        Modifier.weight(1f).testTag("daylight-$name-$value"), selected = selected == value) {
                        Text(label(value), style = MaterialTheme.typography.titleMedium,
                            color = if (selected == value) Palette.Geo else Palette.TextDim)
                    }
                }
            }
        }
    }
}
