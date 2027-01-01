package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.KilometerPace
import com.vabugeode.app.data.KilometerReview
import com.vabugeode.app.data.METERS_PER_KILOMETER
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

// Both the chart and its single list must use the same boundaries and gap rules.
// Legacy archives only contain hourly averages. Keep those original intervals intact.
internal fun HikeReview.paceIntervals(report: KilometerReview?): List<KilometerPace> {
    if (paceSummarySamples.isNotEmpty()) {
        var meters = 0.0
        return paceSummarySamples.filter { it.meters > 0.0 }.map { sample ->
            val from = meters
            meters += sample.meters
            val pace = ((sample.endMs - sample.startMs) / sample.meters).roundToInt().takeIf { it > 0 }
            KilometerPace(from, meters, pace)
        }
    }
    return List(kilometerCount) { index ->
        val split = report?.interval(index)
        // The live page has no comparison report. Use the same interruption rule
        // as its best kilometre, also for the last, still incomplete interval.
        val interrupted = split?.interrupted ?: (index in interruptedKilometers)
        if (split == null && !interrupted) kilometer(index)
        else KilometerPace(index * METERS_PER_KILOMETER,
            minOf((index + 1) * METERS_PER_KILOMETER, activity.meters), split?.seconds, interrupted)
    }
}

internal fun KilometerPace.intervalLabel(index: Int, legacy: Boolean): String {
    if (!legacy && toMeters - fromMeters >= METERS_PER_KILOMETER) return "Км ${index + 1}"
    fun boundary(meters: Double) = Fmt.num(meters / METERS_PER_KILOMETER, 3)
        .let { if (',' in it) it.trimEnd('0').trimEnd(',') else it }
    val start = boundary(fromMeters)
    val end = boundary(toMeters)
    return if (start == end) "< 1 м" else "$start–$end км"
}

internal fun paceTicks(values: List<Int>, fontScale: Float): List<Int> {
    val low = values.minOrNull() ?: return emptyList()
    val high = values.max()
    val span = high - low
    val padding = maxOf(12.0, span * .07)
    val desired = maxOf(3.0, 5.5 / fontScale.coerceAtLeast(1f))
    val target = span / desired
    val step = listOf(10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 300, 600, 900, 1800, 3600)
        .firstOrNull { it >= target } ?: (ceil(target / 3600) * 3600).toInt()
    val first = floor((low - padding) / step).coerceAtLeast(0.0).toLong() * step
    val last = ceil((high + padding) / step).toLong() * step
    return (first..last step step.toLong()).map { it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }.distinct()
}

// Draw only across adjacent measured splits, including a recorded partial finish.
// A gap at an exact kilometre boundary still breaks the line.
internal fun KilometerReview.connectedSplits(): List<IntRange> = buildList {
    var first = 0
    val size = splits.size + if (partial == null) 0 else 1
    for (i in 0 until size) {
        val split = checkNotNull(interval(i))
        if (split.seconds == null || split.breakBefore) {
            if (i - first > 1) add(first until i)
            first = if (split.seconds == null) i + 1 else i
        }
    }
    if (size - first > 1) add(first until size)
}

@Composable
internal fun HikePaceHistoryChart(
    review: HikeReview, intervals: List<KilometerPace>, fastestIndex: Int?, report: KilometerReview?,
) {
    val distance = review.activity.meters
    val average = review.activity.paceSeconds
    val summaries = review.paceSummarySamples
    val fastest = fastestIndex?.let(intervals::getOrNull)
    val fontScale = LocalDensity.current.fontScale
    val runs = remember(report) { report?.connectedSplits().orEmpty() }
    val scales = remember(intervals, average, fontScale) {
        paceTicks(intervals.mapNotNull { it.seconds } + listOfNotNull(average), fontScale)
    }
    if (distance <= 0.0 || intervals.none { it.seconds != null }) {
        Text("Нет замеров темпа", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        return
    }

    var selected by remember(review, intervals) { mutableStateOf<Int?>(null) }
    val annotation = selected?.let { index ->
        val interval = intervals[index]
        val label = interval.intervalLabel(index, summaries.isNotEmpty())
        "$label · ${Fmt.pace(checkNotNull(interval.seconds))} мин/км"
    }
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, letterSpacing = 0.sp)
    val averageStyle = axisStyle.copy(color = Palette.Geo)
    val labels = remember(measurer, axisStyle, scales) { scales.map { measurer.measure(Fmt.pace(it), axisStyle) } }
    val averageLabel = average?.let { measurer.measure(Fmt.pace(it), averageStyle) }
    val endLabel = measurer.measure("${kilometers(distance)} км", axisStyle)
    val density = LocalDensity.current
    val left = with(density) { maxOf(labels.maxOf { it.size.width }, averageLabel?.size?.width ?: 0) + 7.dp.toPx() }
    val rightMargin = with(density) { 5.dp.toPx() }
    val top = with(density) { labels.first().size.height / 2f + 3.dp.toPx() }
    val footer = with(density) { endLabel.size.height + if (review.paceStops.isEmpty()) 6.dp.toPx() else 22.dp.toPx() }

    Canvas(
        Modifier.fillMaxWidth().height(if (review.paceStops.isEmpty()) 135.dp else 151.dp)
            .semantics {
                contentDescription = "График темпа по километрам"
                annotation?.let { stateDescription = it }
            }
            .pointerInput(review, intervals, left, rightMargin, top, footer) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val right = size.width - rightMargin
                    val bottom = size.height - footer
                    val width = right - left
                    if (width <= 0 || bottom <= top || down.position.x !in left..right || down.position.y !in top..bottom) {
                        return@awaitEachGesture
                    }

                    fun selectAt(x: Float) {
                        val meters = (x.coerceIn(left, right) - left).toDouble() / width * distance
                        val result = intervals.binarySearchBy(meters) { it.toMeters }
                        val index = if (result >= 0) result else -result - 1
                        selected = index.takeIf { intervals.getOrNull(it)?.seconds != null }
                    }

                    var scrubbing = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break

                        val travel = change.position - down.position
                        if (!scrubbing && travel.getDistance() > viewConfiguration.touchSlop) {
                            if (abs(travel.y) >= abs(travel.x)) break
                            scrubbing = true
                        }
                        if (scrubbing || !change.pressed) {
                            selectAt(change.position.x)
                            change.consume()
                        }
                        if (!change.pressed) break
                    }
                }
            },
    ) {
        val right = size.width - rightMargin
        val bottom = size.height - footer
        val width = right - left
        if (width <= 0 || bottom <= top) return@Canvas
        fun x(meters: Double) = left + width * (meters / distance).toFloat()
        fun y(seconds: Int) = top + (bottom - top) * ((seconds - scales.first()).toFloat() / (scales.last() - scales.first()))
        fun marker(interval: KilometerPace, seconds: Int) =
            Offset(x((interval.fromMeters + interval.toMeters) / 2), y(seconds))
        val fastestRadius = 5.dp.toPx()
        val grid = Palette.Geo.copy(alpha = 0.12f)
        val gap = 6.dp.toPx()
        drawRect(Palette.SurfaceHigh, Offset(left, top), Size(width, bottom - top))

        val tickCapacity = (width / (endLabel.size.width + gap)).toInt().coerceAtLeast(1)
        val step = distanceTickStep(distance, tickCapacity)
        val endLabelX = right - endLabel.size.width
        val tickLabelY = bottom + 4.dp.toPx()
        val zeroLabel = measurer.measure("0 км", axisStyle)
        drawText(zeroLabel, topLeft = Offset(left, tickLabelY))
        var previousLabelRight = left + zeroLabel.size.width
        var tick = step
        while (tick < distance) {
            val xx = x(tick)
            drawLine(grid, Offset(xx, top), Offset(xx, bottom))
            val label = measurer.measure("${kilometers(tick)} км", axisStyle)
            val labelX = xx - label.size.width / 2f
            if (labelX >= previousLabelRight + gap && labelX + label.size.width + gap <= endLabelX) {
                drawText(label, topLeft = Offset(labelX, tickLabelY))
                previousLabelRight = labelX + label.size.width
            }
            tick += step
        }
        if (endLabelX >= previousLabelRight + gap) drawText(endLabel, topLeft = Offset(endLabelX, tickLabelY))
        drawLine(grid, Offset(left, top), Offset(left, bottom))
        drawLine(grid, Offset(right, top), Offset(right, bottom))

        val lineColor = Palette.Geo
        val wash = Brush.verticalGradient(
            listOf(lineColor.copy(alpha = .20f), lineColor.copy(alpha = .015f)), top, bottom,
        )
        for (run in runs) {
            val path = Path()
            for (index in run) {
                val item = intervals[index]
                val p = marker(item, checkNotNull(item.seconds))
                if (index == run.first) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, lineColor.copy(alpha = .78f),
                style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round))
            val first = intervals[run.first]
            val last = intervals[run.last]
            path.lineTo(x((last.fromMeters + last.toMeters) / 2), bottom)
            path.lineTo(x((first.fromMeters + first.toMeters) / 2), bottom)
            path.close()
            drawPath(path, wash)
        }
        val pointRadius = (width / intervals.size * .20f).coerceIn(1.dp.toPx(), 3.dp.toPx())
        val averageY = average?.let(::y)
        var lastLabelY = Float.NEGATIVE_INFINITY
        scales.zip(labels).forEach { (seconds, label) ->
            val yy = y(seconds)
            if (averageY == null || abs(yy - averageY) > 4.dp.toPx()) {
                drawLine(grid, Offset(left, yy), Offset(right, yy))
            }
            if (yy - lastLabelY >= label.size.height &&
                (averageY == null || abs(yy - averageY) >= label.size.height)) {
                drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
                lastLabelY = yy
            }
        }
        if (averageY != null && averageLabel != null) {
            drawLine(
                Palette.Geo.copy(alpha = .64f), Offset(left, averageY), Offset(right, averageY), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
            )
            drawText(averageLabel, topLeft = Offset(left - averageLabel.size.width - 5.dp.toPx(), averageY - averageLabel.size.height / 2f))
        }

        for (interval in intervals) {
            val seconds = interval.seconds ?: continue
            if (summaries.isEmpty()) {
                if (interval != fastest) {
                    val point = marker(interval, seconds)
                    if (pointRadius >= 2.dp.toPx()) drawCircle(Palette.SurfaceHigh, pointRadius + 1.dp.toPx(), point)
                    drawCircle(Palette.Geo, pointRadius, point)
                }
            } else {
                val yy = y(seconds)
                val from = x(interval.fromMeters)
                val to = x(interval.toMeters)
                val inset = minOf(2.dp.toPx(), (to - from) / 4f)
                drawRect(Palette.Geo.copy(alpha = 0.28f), Offset(from + inset, yy), Size(to - from - 2 * inset, bottom - yy))
                drawLine(Palette.Geo, Offset(from + inset, yy), Offset(to - inset, yy), 1.dp.toPx())
            }
        }
        val selectedInterval = selected?.let(intervals::get)
        val selectedPoint = selectedInterval?.let { marker(it, checkNotNull(it.seconds)) }
        if (selectedPoint != null) {
            drawLine(Palette.Text.copy(alpha = .48f), Offset(selectedPoint.x, top),
                Offset(selectedPoint.x, bottom), 1.dp.toPx())
            val outlineRadius = if (selectedInterval == fastest) fastestRadius + 1.dp.toPx() else 4.dp.toPx()
            drawCircle(Palette.Text, outlineRadius, selectedPoint, style = Stroke(1.dp.toPx()))
        }
        fastest?.seconds?.let {
            val point = marker(fastest, it)
            drawCircle(Palette.Good.copy(alpha = .18f), fastestRadius + 3.dp.toPx(), point)
            drawCircle(Palette.Good, fastestRadius, point)
        }
        val stopY = tickLabelY + endLabel.size.height + 5.dp.toPx()
        for (stop in review.paceStops) {
            val xx = x(stop.meters.coerceIn(0.0, distance))
            drawLine(Palette.Warn, Offset(xx, stopY), Offset(xx, stopY + 6.dp.toPx()), strokeWidth = 2.dp.toPx())
        }

        if (annotation != null && selectedPoint != null) {
            val inset = 5.dp.toPx()
            val label = measurer.measure(annotation, averageStyle.copy(color = Palette.Text),
                constraints = Constraints(maxWidth = (size.width - 2 * inset).toInt().coerceAtLeast(1)))
            val labelSize = Size(label.size.width + 2 * inset, label.size.height + 2 * inset)
            val px = (selectedPoint.x + inset).coerceIn(0f, (size.width - labelSize.width).coerceAtLeast(0f))
            val py = if (selectedPoint.y + inset + labelSize.height <= bottom) selectedPoint.y + inset
                else (selectedPoint.y - inset - labelSize.height).coerceAtLeast(0f)
            val position = Offset(px, py)
            val corners = CornerRadius(5.dp.toPx())
            drawRoundRect(Palette.Surface, position, labelSize, corners)
            drawRoundRect(Palette.Geo.copy(alpha = 0.55f), position, labelSize, corners, style = Stroke(1.dp.toPx()))
            drawText(label, topLeft = position + Offset(inset, inset))
        }
    }
}

private fun kilometers(meters: Double): String {
    val km = meters / METERS_PER_KILOMETER
    val digits = when {
        km % 1.0 == 0.0 -> 0
        km < 0.1 -> 3
        km < 1.0 -> 2
        else -> 1
    }
    return Fmt.num(km, digits)
}

private fun distanceTickStep(meters: Double, capacity: Int): Double {
    val target = meters / capacity
    val magnitude = 10.0.pow(floor(log10(target))).coerceAtLeast(10.0)
    return listOf(1, 2, 5, 10).first { it * magnitude >= target } * magnitude
}
