package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

@Composable
internal fun SightSheet(leg: GoalLeg, fix: GoalFix?, back: () -> Unit) {
    var reverse by remember(leg) { mutableStateOf(false) }
    val from = if (reverse) leg.to else leg.from
    val to = if (reverse) leg.from else leg.to
    val angle = fix?.let { leg.sightAngle(it) }?.let { if (reverse) -it else it }
    val large = LocalDensity.current.fontScale > 1.4f
    HikeConfirmationSheet(onDismiss = back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "К сверке с GPS", tint = Palette.Geo)
            }
            Text("По ориентиру", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
        }
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun Point(label: String, goal: HikeGoal, first: Boolean) {
                val color = if (first) Palette.SunsetSun else Palette.Geo
                Column {
                    Text(label, color = color, style = MaterialTheme.typography.labelLarge)
                    val name = goal.name.ifEmpty { "Точка маршрута" }
                    Text("${goal.id} · $name", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                }
            }
            Point("Лицом к ориентиру", from, true)
            HorizontalDivider(color = Palette.Outline)
            Point("Направление на точку", to, false)
        }
        if (angle == null) {
            Text(if (fix == null || !fix.valid || fix.lat == 0.0 && fix.lon == 0.0)
                "Направление недоступно. Нужны активная запись и свежий GPS."
            else "Угол недоступен. Проверьте координаты. От вас до каждой точки должно быть хотя бы 100 м.",
                color = Palette.Warn, style = MaterialTheme.typography.bodyMedium)
        } else {
            // Neither the device orientation nor the active navigation target changes.
            key(from.id, to.id) {
                Column(Modifier.fillMaxWidth().recessedDisplay().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SightDial(angle, Modifier.size(if (large) 122.dp else 164.dp))
                    Text(when {
                        abs(angle) >= 177 -> "Почти за спиной"
                        abs(angle) <= 3 -> "Почти прямо"
                        angle > 0 -> "Правее"
                        else -> "Левее"
                    }, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                    BigValue("${abs(angle)}°", "", Palette.Geo, 34.sp)
                }
            }
        }
        CompactHikeButton("Поменять местами", Icons.Filled.SwapVert, Palette.Geo, true, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { reverse = !reverse }
        Text("Встаньте лицом к первому ориентиру. Он отмечен оранжевым. Голубая стрелка показывает второе направление. Схема не вращается вместе с телефоном.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SightDial(angle: Int, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2
        val stroke = 3.dp.toPx()
        for (i in 0 until 24) rotate(15f * i) {
            val quarter = i % 6 == 0
            drawLine(if (quarter) Palette.Text else Palette.TextDim,
                Offset(center.x, 0f), Offset(center.x, r * if (quarter) .12f else .06f),
                if (quarter) 2.dp.toPx() else 1.dp.toPx())
        }
        drawLine(Palette.SunsetSun, center, Offset(center.x, r * .17f), 2.dp.toPx())
        drawCircle(Palette.SunsetSun, 5.dp.toPx(), Offset(center.x, r * .1f))
        drawArc(Palette.Geo, -90f, angle.toFloat(), false, Offset(.59f*r, .59f*r), Size(.82f*r, .82f*r),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
        rotate(angle.toFloat()) {
            val tip = Offset(center.x, r * .24f)
            drawLine(Palette.Geo, center, tip, stroke, StrokeCap.Round)
            for (i in listOf(-1, 1)) {
                drawLine(Palette.Geo, tip, tip + Offset(i * r * .12f, r * .19f), stroke, StrokeCap.Round)
            }
            drawCircle(Palette.Geo, 4.dp.toPx())
        }
    }
}
