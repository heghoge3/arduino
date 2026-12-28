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
import androidx.compose.ui.graphics.PathEffect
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
        if (split == null) kilometer(index)
        else KilometerPace(index * METERS_PER_KILOMETER,
            minOf((index + 1) * METERS_PER_KILOMETER, activity.meters), split.seconds)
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

@Composable
internal fun HikePaceHistoryChart(review: HikeReview, intervals: List<KilometerPace>, fastestIndex: Int?) {
    val distance = review.activity.meters
    val average = review.activity.paceSeconds
    val summaries = review.paceSummarySamples
    val fastest = fastestIndex?.let(intervals::getOrNull)
    val scales = remember(intervals, average) {
        val values = intervals.mapNotNull { it.seconds } + listOfNotNull(average)
        val fastest = values.minOrNull() ?: 0
        val slowest = values.maxOrNull() ?: 0
        val step = (ceil((slowest.toDouble() - fastest + 30.0) / 180.0) * 60).coerceAtLeast(60.0)
        val top = (floor((fastest - 15.0) / step) * step).coerceAtLeast(0.0)
        val divisions = ceil((slowest - top) / step).toInt().coerceAtLeast(3)
        (0..divisions).map { (top + step * it).roundToInt() }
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
    val averageStyle = axisStyle.copy(color = Palette.Text)
    val labels = remember(measurer, axisStyle, scales) { scales.map { measurer.measure(Fmt.pace(it), axisStyle) } }
    val averageLabel = average?.let { measurer.measure(Fmt.pace(it), averageStyle) }
    val endLabel = measurer.measure("${kilometers(distance)} км", axisStyle)
    val density = LocalDensity.current
    val left = with(density) { maxOf(labels.maxOf { it.size.width }, averageLabel?.size?.width ?: 0) + 7.dp.toPx() }
    val rightMargin = with(density) { 2.dp.toPx() }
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
        val grid = Palette.Geo.copy(alpha = 0.17f)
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

        val averageY = average?.let(::y)
        scales.zip(labels).forEach { (seconds, label) ->
            val yy = y(seconds)
            drawLine(grid, Offset(left, yy), Offset(right, yy))
            if (averageY == null || abs(yy - averageY) >= label.size.height) {
                drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
            }
        }
        if (averageY != null && averageLabel != null) {
            drawLine(
                Palette.Geo.copy(alpha = 0.6f), Offset(left, averageY), Offset(right, averageY),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
            )
            drawText(averageLabel, topLeft = Offset(left - averageLabel.size.width - 5.dp.toPx(), averageY - averageLabel.size.height / 2f))
        }

        for (interval in intervals) {
            val seconds = interval.seconds ?: continue
            if (summaries.isEmpty()) {
                if (interval != fastest) drawCircle(Palette.Geo, 3.dp.toPx(), marker(interval, seconds))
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
            val outlineRadius = if (selectedInterval == fastest) fastestRadius + 1.dp.toPx() else 4.dp.toPx()
            drawCircle(Palette.Text, outlineRadius, selectedPoint, style = Stroke(1.dp.toPx()))
        }
        fastest?.seconds?.let { drawCircle(Palette.Good, fastestRadius, marker(fastest, it)) }
        val stopY = tickLabelY + endLabel.size.height + 5.dp.toPx()
        for (stop in review.paceStops) {
            val xx = x(stop.meters.coerceIn(0.0, distance))
            drawLine(Palette.Warn, Offset(xx, stopY), Offset(xx, stopY + 6.dp.toPx()), strokeWidth = 2.dp.toPx())
        }

        if (annotation != null && selectedPoint != null) {
            val inset = 5.dp.toPx()
            val label = measurer.measure(annotation, averageStyle)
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
