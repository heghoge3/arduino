package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

@Composable
internal fun ChartPosition(
    track: List<TrackPoint>, from: Long, until: Long, time: Long, onPick: (Long) -> Unit,
) {
    // PDR correction must not block a drag. A replacement track (including
    // blacklisted fixes) invalidates the old geometry before the next frame.
    val state = remember(track, from, until) { mutableStateOf<ChartRoute?>(null) }
    LaunchedEffect(state) {
        state.value = withContext(Dispatchers.Default) { chartRoute(track, from, until) }
    }
    var zoom by remember { mutableStateOf(false) }
    val route = state.value
    if (route == null) {
        Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
            Text("Строим маршрут…", color = Palette.TextDim)
        }
        return
    }
    if (route.fixes.isEmpty()) {
        Text("За это время надёжных координат нет.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        return
    }
    val selected = route.at(time)
    RoutePanel(route, selected, zoom, { zoom = !zoom }, onPick)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val label = when {
            selected == null -> "Без позиции"
            selected.bySteps -> "По шагам"
            else -> "GPS"
        }
        Text(label, Modifier.weight(1f).padding(vertical = 6.dp),
            color = if (selected?.bySteps == true) Palette.Pdr else Palette.TextDim,
            style = MaterialTheme.typography.labelMedium)
        if (selected == null) {
            TextButton(onClick = { onPick(route.fixes.last().time) }) { Text("К последней точке") }
        } else {
            Text("Коснись точки пути", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private class TrailPlot(
    private val route: ChartRoute, private val size: Size, pad: Float, focus: ChartFix?,
) {
    val pxPerM = min(
        (size.width - 2 * pad).coerceAtLeast(1f) / (route.east - route.west).coerceAtLeast(20f),
        (size.height - 2 * pad).coerceAtLeast(1f) / (route.north - route.south).coerceAtLeast(20f),
    ) * if (focus == null) 1f else 3f
    private val x = focus?.east ?: (route.east + route.west) / 2
    private val y = focus?.north ?: (route.north + route.south) / 2
    fun xy(p: ChartFix) = Offset(size.width / 2 + (p.east - x) * pxPerM, size.height / 2 - (p.north - y) * pxPerM)
    fun closest(position: Offset, threshold: Float): ChartFix? = route.fixes.asSequence().filter {
        val p = xy(it)
        p.x in 0f..size.width && p.y in 0f..size.height
    }.minByOrNull { (xy(it) - position).getDistanceSquared() }
        ?.takeIf { (xy(it) - position).getDistance() <= threshold }
}

private fun formatMetres(value: Double) = when {
    value >= 1000 -> Fmt.num(value / 1000, 2) + " км"
    value in .01..0.99 -> Fmt.num(value, 1) + " м"
    else -> Fmt.num(value, 0) + " м"
}

@Composable
private fun RoutePanel(
    route: ChartRoute, selected: ChartFix?, zoom: Boolean, onZoom: () -> Unit, onPick: (Long) -> Unit,
) {
    val focus = selected.takeIf { zoom }
    val tap by rememberUpdatedState(onPick)
    val d = LocalDensity.current
    val pad = with(d) { 30.dp.toPx() }
    val markers = androidx.compose.ui.text.rememberTextMeasurer()
    val label = MaterialTheme.typography.labelMedium.copy(color = Palette.TextDim)
    Box(Modifier.fillMaxWidth().height(190.dp).testTag("chart-trace").clip(RoundedCornerShape(8.dp)).readingPanelSurface()
        .semantics { contentDescription = "Схема трека. Выберите точку касанием" }
        .pointerInput(route, focus, pad) {
            detectTapGestures { point ->
                val plot = TrailPlot(route, Size(size.width.toFloat(), size.height.toFloat()), pad, focus)
                plot.closest(point, 26.dp.toPx())?.let { tap(it.time) }
            }
        },
    ) {
        Spacer(Modifier.matchParentSize().drawWithCache {
            val plot = TrailPlot(route, size, pad, focus)
            val gps = Path()
            val steps = Path()
            val isolated = mutableListOf<Offset>()
            val first = plot.xy(route.fixes.first())
            var previous = first
            var lastSteps: Boolean? = null
            route.fixes.forEachIndexed { index, fix ->
                val p = plot.xy(fix)
                if (fix.beginsSection) {
                    if (route.fixes.getOrNull(index + 1)?.beginsSection != false) isolated += p
                    lastSteps = null
                } else {
                    val path = if (fix.bySteps) steps else gps
                    if (lastSteps != fix.bySteps) path.moveTo(previous.x, previous.y)
                    path.lineTo(p.x, p.y)
                    lastSteps = fix.bySteps
                }
                previous = p
            }
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glow = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val stepStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
            val tick = 24.dp.toPx()
            val maxBarM = 52.dp.toPx() / plot.pxPerM
            val order = 10.0.pow(floor(log10(maxBarM.toDouble())))
            val scaleM = when {
                maxBarM >= order * 5 -> order * 5
                maxBarM >= order * 2 -> order * 2
                else -> order
            }
            val scaleText = markers.measure(formatMetres(scaleM), label)
            val left = 10.dp.toPx()
            val right = left + scaleM.toFloat() * plot.pxPerM
            val bottom = size.height - left
            val bearing = markers.measure("С", label)
            onDrawBehind {
                // Screen grid, with an independent physical distance marker.
                var x = center.x % tick
                while (x <= size.width) {
                    drawLine(Palette.Outline.copy(.55f), Offset(x, 0f), Offset(x, size.height))
                    x += tick
                }
                var y = center.y % tick
                while (y <= size.height) {
                    drawLine(Palette.Outline.copy(.55f), Offset(0f, y), Offset(size.width, y))
                    y += tick
                }
                drawPath(gps, Palette.Geo.copy(alpha = .10f), style = glow)
                drawPath(gps, Palette.Geo, style = stroke)
                for (p in isolated) drawCircle(Palette.TextDim, 2.dp.toPx(), p)
                drawPath(steps, Palette.Pdr, style = stepStroke)
                drawCircle(Palette.Bg, 6.dp.toPx(), first)
                drawCircle(Palette.Good, 3.5.dp.toPx(), first)
                drawCircle(Palette.Bg, 6.dp.toPx(), previous)
                drawCircle(Palette.Temp, 3.5.dp.toPx(), previous)
                val centerX = 20.dp.toPx()
                val top = bearing.size.height + 6.dp.toPx()
                if (focus != null) {
                    // In close-up the line may pass behind either annotation.
                    val shade = Palette.Bg.copy(alpha = .85f)
                    val radius = CornerRadius(5.dp.toPx())
                    drawRoundRect(shade, Offset(6.dp.toPx(), 2.dp.toPx()),
                        Size(28.dp.toPx(), top + 19.dp.toPx()), radius)
                    drawRoundRect(shade, Offset(left - 5.dp.toPx(), bottom - scaleText.size.height - 8.dp.toPx()),
                        Size(max(right - left, scaleText.size.width.toFloat()) + 10.dp.toPx(),
                            scaleText.size.height + 14.dp.toPx()), radius)
                }
                drawText(bearing, topLeft = Offset(centerX - bearing.size.width / 2f, 4.dp.toPx()))
                drawLine(Palette.TextDim, Offset(centerX, top), Offset(centerX, top + 16.dp.toPx()), 1.5.dp.toPx())
                for (dx in listOf(-1, 1)) {
                    drawLine(Palette.TextDim, Offset(centerX, top), Offset(centerX + dx * 4.dp.toPx(), top + 7.dp.toPx()), 1.5.dp.toPx())
                }
                drawText(scaleText, topLeft = Offset(left, bottom - scaleText.size.height - 4.dp.toPx()))
                drawLine(Palette.TextDim, Offset(left, bottom), Offset(right, bottom), 1.5.dp.toPx())
                for (axis in listOf(left, right)) {
                    drawLine(Palette.TextDim, Offset(axis, bottom), Offset(axis, bottom - 4.dp.toPx()), 1.5.dp.toPx())
                }
            }
        })

        if (selected != null) {
            Canvas(Modifier.matchParentSize()) {
                val p = TrailPlot(route, size, pad, focus).xy(selected)
                val color = if (selected.bySteps) Palette.Pdr else Palette.Text
                drawCircle(color.copy(.18f), 18.dp.toPx(), p)
                drawCircle(color, 14.dp.toPx(), p, style = Stroke(1.dp.toPx()))
                drawCircle(Palette.Bg, 10.dp.toPx(), p)
                drawCircle(color, 7.dp.toPx(), p)
                drawCircle(Palette.Bg, 3.dp.toPx(), p)
            }
            TextButton(onClick = onZoom, modifier = Modifier.align(Alignment.TopEnd).testTag("chart-trace-zoom")
                .semantics { contentDescription = if (zoom) "Показать весь маршрут" else "Увеличить в три раза" }) {
                Text(if (zoom) "Весь" else "×3", color = Palette.Geo,
                    modifier = if (zoom) Modifier.background(Palette.Bg.copy(.85f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 3.dp) else Modifier)
            }
        }
    }
}
