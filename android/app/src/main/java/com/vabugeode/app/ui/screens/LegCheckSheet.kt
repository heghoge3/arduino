package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.roundToInt

private fun lengthText(m: Double): String =
    if (m < 999.5) "${m.roundToInt()} м" else "${Fmt.num(m / 1000, 2)} км"

@Composable
internal fun LegCheckSheet(legs: List<GoalLeg>, fix: GoalFix?, back: () -> Unit) {
    var index by remember(legs) { mutableIntStateOf(0) }
    val leg = legs[index]
    var sight by remember(leg) { mutableStateOf(false) }
    if (sight) {
        SightSheet(leg, fix) { sight = false }
        return
    }
    val position = fix?.let { leg.positionOf(it) }
    HikeConfirmationSheet(onDismiss = back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "К отрезкам", tint = Palette.Geo)
            }
            Text("Сверка с GPS", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
        }
        Row(Modifier.fillMaxWidth().readingPanelSurface(), verticalAlignment = Alignment.CenterVertically) {
            if (legs.size > 1) IconButton(onClick = { if (index > 0) index-- }, enabled = index > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий отрезок")
            }
            Column(Modifier.weight(1f).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val ids = "${leg.from.id} → ${leg.to.id}"
                Text(if (LocalDensity.current.fontScale > 1.3f) ids else "Отрезок $ids", style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
                val from = leg.from.name.ifEmpty { "Точка ${leg.from.id}" }
                val to = leg.to.name.ifEmpty { "Точка ${leg.to.id}" }
                Text("$from → $to", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
            }
            if (legs.size > 1) IconButton(onClick = { if (index < legs.lastIndex) index++ }, enabled = index < legs.lastIndex) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий отрезок")
            }
        }
        if (position == null) {
            Text(when {
                fix == null || !fix.valid || fix.lat == 0.0 && fix.lon == 0.0 ->
                    "Нужны запись похода и свежая позиция GPS. Проверьте связь с прибором."
                leg.direction.metres <= GOAL_RADIUS_M * 2 -> "Точки слишком близко. Выберите отрезок длиннее 50 м."
                else -> "Для этих координат сравнение недоступно."
            }, style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
            return@HikeConfirmationSheet
        }
        key(leg.from.id, leg.to.id, position.zone) { OffsetReading(position) }
        CompactHikeButton("По ориентиру", Icons.Outlined.Visibility, Palette.Geo, true, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { sight = true }
        Text("Сторона указана от точки ${leg.from.id} к точке ${leg.to.id}. Тропа может отклоняться от прямой.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
    }
}

@Composable
private fun OffsetReading(p: LegPosition) {
    val distance = when (p.zone) {
        LegZone.BEFORE -> p.startMetres
        LegZone.AFTER -> p.endMetres
        LegZone.ALONG -> abs(p.rightMetres)
    }
    val label = when {
        p.zone == LegZone.BEFORE -> "До начала отрезка"
        p.zone == LegZone.AFTER -> "За концом отрезка"
        distance <= GOAL_RADIUS_M -> "Рядом с линией"
        p.rightMetres > 0 -> "Справа от линии"
        else -> "Слева от линии"
    }
    Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        val km = distance >= 999.5
        BigValue(if (km) Fmt.num(distance / 1000, if (distance < 100_000) 2 else 0)
            else distance.roundToInt().toString(), if (km) "км" else "м", Palette.Geo, 36.sp)
        if (p.zone == LegZone.ALONG) {
            Meter(p.fraction.toFloat(), Palette.Geo)
            Text("По линии · ${(p.fraction * 100).roundToInt()} %", color = Palette.Text,
                style = MaterialTheme.typography.labelLarge)
            Text("До конца · ${lengthText(p.endMetres)}", color = Palette.TextDim,
                style = MaterialTheme.typography.labelLarge)
        } else {
            Text(if (p.zone == LegZone.BEFORE) "По прямой до первой точки" else "По прямой до второй точки",
                color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
        }
    }
}
