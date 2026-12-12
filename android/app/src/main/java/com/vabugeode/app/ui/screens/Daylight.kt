package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.data.HikePace
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette

internal fun lightDistanceKm(remainingMs: Long, reserveMin: Int, pace: HikePace?): Double? {
    if (pace == null || !pace.distanceMeters.isFinite() || pace.distanceMeters < 300 ||
        pace.secondsPerKm !in 180..3600 || remainingMs !in 1..86_400_000L || reserveMin !in 0..1440) return null
    return (remainingMs - reserveMin * 60_000L).coerceAtLeast(0) / (1000.0 * pace.secondsPerKm)
}

@Composable
internal fun DaylightReadout(
    sun: SunSchedule?, now: Long, next: SunSchedule.Event, pace: HikePace?, walking: Boolean,
    reliable: Boolean = true,
) {
    val rising = next.kind == Kind.SUNRISE
    val accent = if (rising) Palette.Sunrise else Palette.SunsetSun
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Световой день") { open = true }
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (rising) Icons.Filled.WbSunny else Icons.Filled.WbTwilight, null, Modifier.size(14.dp), tint = accent)
        Text("${if (rising) "Восход" else "Закат"} ${Fmt.time(next.timeMs)}",
            style = MaterialTheme.typography.labelMedium, color = accent)
        Text("›", color = accent)
    }
    if (!open) return
    val prefs = LocalContext.current.getSharedPreferences("daylight", 0)
    val choices = listOf(15, 30, 60)
    var reserve by remember(prefs) {
        mutableIntStateOf(prefs.getInt("reserve", 30).takeIf { it in choices } ?: 30)
    }
    val left = next.timeMs - now
    val previous = sun?.last(if (rising) Kind.SUNSET else Kind.SUNRISE, now)
    val distance = if (!rising && walking && reliable) lightDistanceKm(left, reserve, pace) else null
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Световой день") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!reliable) {
                    Text("По последним данным прибора. Текущее положение или связь не подтверждены.", color = Palette.Warn)
                }
                Text(if (rising) "До восхода" else "До заката", color = Palette.TextDim)
                Text(if (left < 60_000) "Меньше минуты" else Fmt.duration(left),
                    style = MaterialTheme.typography.headlineMedium, color = accent)
                if (previous != null && next.timeMs - previous.timeMs in 1..86_400_000L) {
                    val progress = (now - previous.timeMs).toFloat() / (next.timeMs - previous.timeMs)
                    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                        val r = 5.dp.toPx()
                        val a = Offset(r, size.height / 2)
                        val b = Offset(size.width - r, a.y)
                        val dot = Offset(a.x + (b.x - a.x) * progress, a.y)
                        drawLine(Palette.Outline, a, b, 3.dp.toPx(), StrokeCap.Round)
                        drawLine(accent, a, dot, 3.dp.toPx(), StrokeCap.Round)
                        drawCircle(accent, r, dot)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(Fmt.time(previous.timeMs))
                        Text(Fmt.time(next.timeMs))
                    }
                }
                sun?.events?.asSequence()?.filter { it.timeMs >= next.timeMs }?.take(3)?.forEach { event ->
                    val label = when (event.kind) {
                        Kind.DAWN -> "Рассвет"
                        Kind.SUNRISE -> "Восход"
                        Kind.SUNSET -> "Закат"
                        Kind.DUSK -> "Конец сумерек"
                    }
                    Text("$label · ${Fmt.dateTime(event.timeMs)}", style = MaterialTheme.typography.labelMedium)
                }
                if (distance != null && pace != null) {
                    HorizontalDivider(color = Palette.Outline)
                    Text("Запас до заката, мин")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        choices.forEach { m ->
                            FilterChip(reserve == m, {
                                reserve = m
                                prefs.edit().putInt("reserve", m).apply()
                            }, label = { Text("$m") }, colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent, selectedLabelColor = Palette.Bg,
                                labelColor = Palette.TextDim,
                            ))
                        }
                    }
                    Text(if (distance == 0.0) "До заката осталось не больше выбранного запаса."
                        else if (distance < 0.1) "До начала запаса меньше 100 м хода."
                        else "≈ ${Fmt.num(distance)} км без остановок", color = Palette.Geo)
                    Text("По темпу ${Fmt.pace(pace.secondsPerKm)} мин/км. Расчёт в одну сторону, без учёта рельефа и погоды.",
                        style = MaterialTheme.typography.bodyMedium)
                } else if (walking && reliable && !rising) {
                    Text("Для оценки пути нужен устойчивый темп хотя бы за 300 м.")
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } },
    )
}
