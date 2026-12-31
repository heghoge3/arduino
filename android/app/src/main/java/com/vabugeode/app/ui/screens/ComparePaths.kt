package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.RoutePreviewPoint
import com.vabugeode.app.data.TrackPair
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlin.math.*

private enum class Layer(val label: String, val tint: Color) {
    THEN("Тогда", Palette.Warn), BOTH("Оба", Palette.Text), NOW("Сейчас", Palette.Geo),
}

@Composable
internal fun ComparePaths(load: suspend () -> TrackPair?) {
    var open by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider(color = Palette.Outline)
    PanelDisclosure("Сравнить треки", open, { open = !open })
    if (!open) return
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var pair by remember { mutableStateOf<TrackPair?>(null) }
    LaunchedEffect(Unit) {
        try {
            pair = load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
        loading = false
    }
    val chart = pair
    if (chart != null) {
        PathsChart(chart)
    } else {
        Text(when {
            loading -> "Читаем треки…"
            error -> "Не удалось открыть трек"
            else -> "Недостаточно точек GPS"
        }, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PathsChart(pair: TrackPair) {
    var layer by rememberSaveable { mutableStateOf(Layer.BOTH) }
    val cell = remember(pair) {
        val min = max(pair.width / 5.4f, pair.height / 3.4f)
        val power = 10f.pow(floor(log10(min)))
        listOf(1f, 1.5f, 2f, 2.5f, 3f, 4f, 5f, 6f, 8f, 10f).first { it * power >= min } * power
    }
    val unit = when {
        cell >= 1000 -> "${Fmt.num(cell.toDouble() / 1000, 2).trimEnd('0').trimEnd(',')} км"
        else -> "${Fmt.num(cell.toDouble(), 1).trimEnd('0').trimEnd(',')} м"
    }
    val position = if (pair.aligned) "Первые точки совмещены" else "По координатам GPS"
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(6.dp))
            .background(Palette.Bg).testTag("paths-map")
            .semantics { contentDescription = "Треки. ${layer.label}. $position. Клетка $unit" }
            .paths(pair, cell, layer))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(position, Modifier.padding(end = 4.dp), style = MaterialTheme.typography.labelMedium,
                color = if (pair.aligned) Palette.Warn else Palette.TextDim)
            Text("Клетка $unit", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        @Composable fun Choice(option: Layer, modifier: Modifier) {
            val selected = option == layer
            ConsoleKey(option.tint, { layer = option }, modifier
                .heightIn(min = 48.dp)
                .readingPanelSurface(if (selected) option.tint else Palette.Outline)
                .clip(RoundedCornerShape(7.dp)), selected = selected) {
                Text(option.label, Modifier.padding(vertical = 6.dp),
                    color = option.tint, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (LocalDensity.current.fontScale > 1.35f) {
            Layer.entries.forEach { Choice(it, Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Layer.entries.forEach { Choice(it, Modifier.weight(if (it == Layer.BOTH) .7f else 1f)) }
            }
        }
    }
}

private fun Modifier.paths(pair: TrackPair, cell: Float, layer: Layer) = drawWithCache {
    val step = min(size.width / 6f, size.height / 4f)
    val scale = step / cell
    val centerX = pair.left + pair.width * .5f
    val centerY = pair.top + pair.height * .5f
    fun project(p: RoutePreviewPoint) = Offset(
        size.width * .5f + (p.x - centerX) * scale, size.height * .5f + (p.y - centerY) * scale,
    )
    fun outline(trace: TrackPair.Outline) = Path().apply {
        trace.lines.forEach { segment ->
            var last = project(segment.first())
            moveTo(last.x, last.y)
            for (i in 1..segment.lastIndex) {
                val point = project(segment[i])
                if (i == segment.lastIndex || (point - last).getDistanceSquared() >= .5f) {
                    lineTo(point.x, point.y)
                    last = point
                }
            }
        }
    }
    val before = outline(pair.before)
    val now = outline(pair.now)
    val solid = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val dashed = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
    val start1 = project(pair.before.lines.first().first())
    val start2 = project(pair.now.lines.first().first())
    onDrawBehind {
        for (i in 0..6) drawLine(Palette.Outline, Offset(step * i, 0f), Offset(step * i, size.height))
        for (i in 0..4) drawLine(Palette.Outline, Offset(0f, step * i), Offset(size.width, step * i))
        if (layer != Layer.THEN) drawPath(now, Layer.NOW.tint, style = solid)
        if (layer != Layer.NOW) drawPath(before, Layer.THEN.tint, style = if (layer == Layer.BOTH) dashed else solid)
        if (layer != Layer.NOW) {
            drawCircle(Palette.Bg, 6.dp.toPx(), start1)
            drawCircle(Layer.THEN.tint, 5.dp.toPx(), start1, style = Stroke(2.dp.toPx()))
        }
        if (layer != Layer.THEN) drawCircle(Layer.NOW.tint, 3.dp.toPx(), start2)
    }
}
