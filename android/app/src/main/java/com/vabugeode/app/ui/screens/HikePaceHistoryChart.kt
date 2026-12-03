package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeHour
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.METERS_PER_KILOMETER
import com.vabugeode.app.data.PaceStopInterval
import com.vabugeode.app.data.PaceTracePoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.drawPixelTrace
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun paceHourLabel(hour: HikeHour, showDate: Boolean, zone: ZoneId): String =
    paceTimeRange(hour.startMs, hour.endMs, showDate, zone)

private fun paceTimeRange(startMs: Long, endMs: Long, showDate: Boolean, zone: ZoneId): String {
    val prefix = if (showDate) "${Fmt.dayMonth(startMs, zone)}, " else ""
    val nextDate = if (showDate && Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate() !=
        Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate()
    ) " ${Fmt.dayMonth(endMs, zone)}" else ""
    return "$prefix${Fmt.time(startMs, zone)}–${Fmt.time(endMs, zone)}$nextDate"
}

private data class PaceBar(val from: Double, val to: Double, val seconds: Int)

@Composable
internal fun HikePaceHistoryChart(review: HikeReview, hourly: Boolean, zone: ZoneId, chartLabel: String) {
    val trace = review.paceTrace
    val runs = trace?.runs.orEmpty()
    val stops = remember(review, hourly) {
        trace?.stops ?: if (hourly) {
            review.recordedHours.filter { it.isFullStop }.map { PaceStopInterval(it.startMs, it.endMs, 0.0) }
        } else emptyList()
    }
    val start = if (hourly) review.startMs.toDouble() else 0.0
    val end = if (hourly) review.endMs.toDouble() else review.activity.meters
    val bars = remember(review, hourly) {
        var distance = 0.0
        review.paceSummarySamples.mapNotNull { sample ->
            val startMeters = distance
            distance += sample.meters
            val milliseconds = sample.endMs - sample.startMs
            if (sample.meters <= 0.0 || milliseconds <= 0) null else {
                val pace = (milliseconds / sample.meters).roundToInt().coerceAtLeast(1)
                val from = if (hourly) sample.startMs.toDouble() else startMeters
                val to = if (hourly) sample.endMs.toDouble() else distance
                PaceBar(from, to, pace)
            }
        }
    }
    if (end <= start || (runs.isEmpty() && bars.isEmpty() && stops.isEmpty())) {
        Text("Нет замеров темпа", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        return
    }

    var selected by remember(review, hourly, zone) { mutableStateOf<Double?>(null) }
    fun PaceTracePoint.axisValue() = if (hourly) timeMs.toDouble() else meters
    val startDate = Instant.ofEpochMilli(review.startMs).atZone(zone).toLocalDate()
    val endDate = Instant.ofEpochMilli(review.endMs).atZone(zone).toLocalDate()
    val dayCount = if (hourly) endDate.toEpochDay() - startDate.toEpochDay() else 0L
    val paceTicks = remember(review, bars) {
        val values = runs.asSequence().flatten().map { it.secondsPerKm } + bars.asSequence().map { it.seconds }
        val fastest = values.minOrNull() ?: 0
        val slowest = values.maxOrNull() ?: 0
        val step = (ceil((slowest.toDouble() - fastest + 30.0) / 180.0) * 60).coerceAtLeast(60.0)
        val top = (floor((fastest - 15.0) / step) * step).coerceAtLeast(0.0)
        val divisions = ceil((slowest - top) / step).toInt().coerceAtLeast(3)
        (0..divisions).map { (top + step * it).roundToInt() }
    }
    val fastestPace = paceTicks.first().toDouble()
    val slowestPace = paceTicks.last().toDouble()
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, letterSpacing = 0.sp)
    val dateStyle = axisStyle.copy(color = Palette.Geo)
    val axisValues = remember(measurer, axisStyle, paceTicks) {
        paceTicks.map { measurer.measure(Fmt.pace(it), axisStyle) }
    }
    val timeLabels = remember(measurer, axisStyle) { measurer.measure("00:00", axisStyle).size }
    val density = LocalDensity.current
    val left = with(density) { axisValues.maxOf { it.size.width } + 7.dp.toPx() }
    val rightMargin = with(density) { 2.dp.toPx() }
    val top = with(density) { timeLabels.height / 2f + 4.dp.toPx() }
    val footer = with(density) { timeLabels.height * (if (dayCount > 0) 2 else 1) + 6.dp.toPx() }
    val selectedStop = if (hourly) selected?.let { time ->
        stops.firstOrNull { time >= it.startMs && time < it.endMs }
    } else null
    val selectedBar = selected?.let { point ->
        bars.firstOrNull { point >= it.from && (point < it.to || point == end && it.to == end) }
    }
    val selectedPace = selected?.let { point ->
        val runIndex = runs.binarySearchBy(point) { it.last().axisValue() }
        val run = runs.getOrNull(if (runIndex >= 0) runIndex else -runIndex - 1)
        if (run == null || point < run.first().axisValue()) null else {
            val match = run.binarySearchBy(point) { it.axisValue() }
            if (match >= 0) run[match].secondsPerKm else {
                val next = -match - 1
                val from = run[next - 1]
                val to = run[next]
                val fraction = (point - from.axisValue()) / (to.axisValue() - from.axisValue())
                (from.secondsPerKm + (to.secondsPerKm - from.secondsPerKm) * fraction).roundToInt()
            }
        }
    }

    Column {
        Canvas(
            Modifier.fillMaxWidth().height(if (dayCount > 0) 153.dp else 135.dp)
                .semantics { contentDescription = chartLabel }
                .pointerInput(review, hourly, left, rightMargin, top, footer) {
                    detectTapGestures { point ->
                        val plotWidth = size.width - rightMargin - left
                        if (plotWidth > 0 && point.x in left..(size.width - rightMargin) &&
                            point.y in top..(size.height - footer)
                        ) {
                            val fraction = (point.x - left).toDouble() / plotWidth
                            selected = start + fraction * (end - start)
                        }
                    }
                },
        ) {
            val right = size.width - rightMargin
            val bottom = size.height - footer
            val width = right - left
            if (width <= 0 || bottom <= top) return@Canvas
            fun x(value: Double) = left + width * ((value - start) / (end - start)).toFloat()
            fun y(seconds: Int) = top + (bottom - top) * ((seconds - fastestPace) / (slowestPace - fastestPace)).toFloat()
            fun xLabel(value: Double) = if (hourly) Fmt.time(value.roundToLong(), zone) else distanceLabel(value)
            val grid = Palette.Geo.copy(alpha = 0.17f)
            val gap = 6.dp.toPx()
            drawRect(Palette.SurfaceHigh, Offset(left, top), Size(width, bottom - top))

            val endLabel = measurer.measure(xLabel(end), axisStyle)
            val endLabelX = right - endLabel.size.width
            val timeY = bottom + 4.dp.toPx()
            val labelCapacity = (width / (maxOf(timeLabels.width, endLabel.size.width) + gap)).toInt().coerceAtLeast(1)
            val ticks = buildList {
                add(start)
                if (hourly && review.durationMs >= 3_600_000L) {
                    val stride = ceil(review.hourCount.toDouble() / labelCapacity).toInt().coerceAtLeast(1)
                    for (index in stride until review.hourCount step stride) add(review.hour(index).startMs.toDouble())
                } else {
                    val step = if (hourly) {
                        val minutes = review.durationMs / (60_000.0 * labelCapacity)
                        listOf(1, 2, 5, 10, 15, 30, 60).first { it >= minutes } * 60_000.0
                    } else distanceTickStep(end, labelCapacity)
                    var tick = (floor(start / step) + 1) * step
                    while (tick < end) {
                        add(tick)
                        tick += step
                    }
                }
                add(end)
            }
            var tickLabelRight = left - gap
            ticks.forEach { value ->
                val xx = x(value)
                drawLine(grid, Offset(xx, top), Offset(xx, bottom))
                val label = measurer.measure(xLabel(value), axisStyle)
                val labelX = when (value) {
                    start -> left
                    end -> endLabelX
                    else -> xx - label.size.width / 2f
                }
                if (labelX >= tickLabelRight + gap &&
                    (value == end || labelX + label.size.width + gap <= endLabelX)
                ) {
                    drawText(label, topLeft = Offset(labelX, timeY))
                    tickLabelRight = labelX + label.size.width
                }
            }

            if (dayCount > 0) {
                val dateWidth = measurer.measure(Fmt.dayMonth(review.startMs, zone), dateStyle).size.width
                val dateCapacity = (width / (dateWidth + gap)).toInt().coerceAtLeast(1)
                val dayStride = ceil(dayCount.toDouble() / dateCapacity).toLong().coerceAtLeast(1)
                var dateLabelRight = left - gap
                val dates = buildList {
                    add(startDate)
                    for (day in 1L..dayCount step dayStride) add(startDate.plusDays(day))
                    if (lastOrNull() != endDate) add(endDate)
                }
                dates.forEach { day ->
                    val midnight = day.startMillis(zone)
                    val xx = x(maxOf(review.startMs, midnight).toDouble())
                    if (day != startDate) {
                        drawLine(Palette.Geo.copy(alpha = 0.45f), Offset(xx, top), Offset(xx, bottom))
                    }
                    val label = measurer.measure(Fmt.dayMonth(midnight, zone), dateStyle)
                    val dayEnd = minOf(day.plusDays(1).startMillis(zone), review.endMs).toDouble()
                    val dayCenter = (xx + x(dayEnd)) / 2f
                    val labelX = (dayCenter - label.size.width / 2f)
                        .coerceIn(left, (right - label.size.width).coerceAtLeast(left))
                    if (labelX >= dateLabelRight + gap) {
                        drawText(label, topLeft = Offset(labelX, timeY + timeLabels.height))
                        dateLabelRight = labelX + label.size.width
                    }
                }
            }

            axisValues.forEachIndexed { index, label ->
                val yy = top + (bottom - top) * index / axisValues.lastIndex
                drawLine(grid, Offset(left, yy), Offset(right, yy))
                if (runs.isNotEmpty() || bars.isNotEmpty()) {
                    drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
                }
            }

            for (stop in stops) {
                if (!hourly) {
                    val xx = x(stop.meters).coerceIn(left, right)
                    drawLine(Palette.Warn, Offset(xx, bottom - 6.dp.toPx()), Offset(xx, bottom), 2.dp.toPx())
                    continue
                }
                val from = x(stop.startMs.toDouble())
                val to = x(stop.endMs.toDouble())
                val bandWidth = maxOf(1f, to - from).coerceAtMost(right - from)
                drawRect(Palette.Warn.copy(alpha = 0.15f), Offset(from, top), Size(bandWidth, bottom - top))
                drawRect(Palette.Warn.copy(alpha = 0.7f), Offset(from, bottom - 2.dp.toPx()), Size(bandWidth, 2.dp.toPx()))
                if (bandWidth >= 16.dp.toPx()) {
                    val center = (from + to) / 2f
                    val middle = (top + bottom) / 2f
                    for (offset in listOf(-4.dp.toPx(), 1.dp.toPx())) {
                        drawRect(Palette.Warn, Offset(center + offset, middle - 5.dp.toPx()), Size(3.dp.toPx(), 10.dp.toPx()))
                    }
                }
            }

            for (bar in bars) {
                val from = x(bar.from)
                val to = x(bar.to)
                val inset = minOf(2.dp.toPx(), (to - from) / 4f)
                val yy = y(bar.seconds).coerceAtMost(bottom - 2.dp.toPx())
                drawRect(Palette.Geo.copy(alpha = 0.28f), Offset(from + inset, yy), Size(to - from - 2 * inset, bottom - yy))
                drawLine(Palette.Geo, Offset(from + inset, yy), Offset(to - inset, yy), 1.dp.toPx())
            }

            clipRect(left, top - 1.dp.toPx(), right, bottom + 1.dp.toPx()) {
                runs.forEachIndexed { index, run ->
                    val runStart = x(run.first().axisValue())
                    val runEnd = x(run.last().axisValue())
                    val path = Path().apply {
                        moveTo(runStart, y(run.first().secondsPerKm))
                        for (i in 1 until run.size) lineTo(x(run[i].axisValue()), y(run[i].secondsPerKm))
                    }
                    // Without a known distance, both sides of a break land at the same kilometer.
                    val inset = minOf(2.dp.toPx(), (runEnd - runStart) / 4f)
                    val trimStart = !hourly && index > 0
                    val trimEnd = !hourly && index < runs.lastIndex
                    clipRect(
                        left = if (trimStart) runStart + inset else left,
                        right = if (trimEnd) runEnd - inset else right,
                    ) {
                        drawPixelTrace(path, Palette.Geo, width = 2.dp)
                    }
                }
                selected?.let {
                    val xx = x(it)
                    drawLine(Palette.Geo.copy(alpha = 0.55f), Offset(xx, top), Offset(xx, bottom))
                    selectedPace?.takeIf { selectedStop == null }?.let { seconds ->
                        drawCircle(Palette.Geo, 3.dp.toPx(), Offset(xx, y(seconds)))
                    }
                }
            }
        }

        selected?.let { point ->
            val time = point.roundToLong()
            val position = if (hourly) {
                val date = if (dayCount > 0) "${Fmt.dayMonth(time, zone)}, " else ""
                date + Fmt.time(time, zone)
            } else distanceLabel(point)
            val detail = when {
                hourly && selectedBar != null -> {
                    val interval = paceTimeRange(selectedBar.from.roundToLong(), selectedBar.to.roundToLong(), dayCount > 0, zone)
                    "$interval · ${Fmt.pace(selectedBar.seconds)} мин/км"
                }
                hourly && trace == null -> {
                    val hour = review.hour(review.hourIndex(time.coerceAtMost(review.endMs - 1)))
                    val pace = hour.activity.paceSeconds?.let { "${Fmt.pace(it)} мин/км" }
                        ?: if (hour.isFullStop) "Стоянка" else "Нет данных"
                    "${paceHourLabel(hour, dayCount > 0, zone)} · $pace"
                }
                selectedStop != null -> {
                    val interval = paceTimeRange(selectedStop.startMs, selectedStop.endMs, dayCount > 0, zone)
                    val elapsed = selectedStop.endMs - selectedStop.startMs
                    val duration = if (elapsed < 60_000L) "${(elapsed / 1000).coerceAtLeast(1)} с" else Fmt.duration(elapsed)
                    "$interval · Стоянка · $duration"
                }
                selectedPace != null -> "$position · ${Fmt.pace(selectedPace)} мин/км"
                else -> {
                    val pace = selectedBar?.let { "${Fmt.pace(it.seconds)} мин/км" } ?: "Нет данных"
                    "$position · $pace"
                }
            }
            Text(
                detail, Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (selectedStop != null) Palette.Warn else Palette.Text,
            )
        }
    }
}

private fun distanceLabel(meters: Double): String {
    val km = meters / METERS_PER_KILOMETER
    val digits = when {
        km % 1.0 == 0.0 -> 0
        km < 0.1 -> 3
        km < 1.0 -> 2
        else -> 1
    }
    return "${Fmt.num(km, digits)} км"
}

private fun distanceTickStep(meters: Double, capacity: Int): Double {
    val target = meters / capacity
    val magnitude = 10.0.pow(floor(log10(target))).coerceAtLeast(10.0)
    return listOf(1, 2, 5, 10).first { it * magnitude >= target } * magnitude
}

private fun LocalDate.startMillis(zone: ZoneId): Long = atStartOfDay(zone).toInstant().toEpochMilli()
