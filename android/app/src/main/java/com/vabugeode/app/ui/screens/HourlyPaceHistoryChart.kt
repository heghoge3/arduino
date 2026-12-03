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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

internal fun paceHourLabel(hour: HikeHour, showDate: Boolean, zone: ZoneId): String {
    val prefix = if (showDate) "${Fmt.dayMonth(hour.startMs, zone)}, " else ""
    val nextDate = if (showDate && Instant.ofEpochMilli(hour.startMs).atZone(zone).toLocalDate() !=
        Instant.ofEpochMilli(hour.endMs).atZone(zone).toLocalDate()
    ) " ${Fmt.dayMonth(hour.endMs, zone)}" else ""
    return "$prefix${Fmt.time(hour.startMs, zone)}–${Fmt.time(hour.endMs, zone)}$nextDate"
}

@Composable
internal fun HourlyPaceHistoryChart(review: HikeReview, zone: ZoneId) {
    var selected by remember(review, zone) { mutableStateOf<HikeHour?>(null) }
    val startDate = Instant.ofEpochMilli(review.startMs).atZone(zone).toLocalDate()
    val endDate = Instant.ofEpochMilli(review.endMs).atZone(zone).toLocalDate()
    val dayCount = endDate.toEpochDay() - startDate.toEpochDay()
    val paceRange = remember(review) {
        review.recordedHours.mapNotNull { it.activity.paceSeconds?.takeIf { seconds -> seconds > 0 } }
    }
    val minSeconds = paceRange.minOrNull() ?: 0
    val maxSeconds = paceRange.maxOrNull() ?: 0
    val step = (ceil((maxSeconds.toDouble() - minSeconds + 30.0) / 180.0) * 60).coerceAtLeast(60.0)
    val minPace = (floor((minSeconds - 15.0) / step) * step).coerceAtLeast(0.0)
    val divisions = ceil((maxSeconds - minPace) / step).toInt().coerceAtLeast(3)
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, letterSpacing = 0.sp)
    val paceStyle = axisStyle.copy(color = Palette.Geo)
    val dateStyle = axisStyle.copy(color = Palette.Geo)
    val axisValues = remember(measurer, axisStyle, minPace, step, divisions) {
        (0..divisions).map { measurer.measure(Fmt.pace((minPace + step * it).toInt()), axisStyle) }
    }
    val timeLabels = remember(measurer, axisStyle) { measurer.measure("00:00", axisStyle).size }
    val density = LocalDensity.current
    val left = with(density) { axisValues.maxOf { it.size.width } + 7.dp.toPx() }
    val rightMargin = with(density) { 2.dp.toPx() }
    val top = with(density) { timeLabels.height + 5.dp.toPx() }
    val footer = with(density) { timeLabels.height * (if (dayCount > 0) 2 else 1) + 6.dp.toPx() }

    Column {
        Canvas(
            Modifier.fillMaxWidth().height(if (dayCount > 0) 153.dp else 135.dp)
                .semantics { contentDescription = "График темпа по часам" }
                .pointerInput(review, left, rightMargin, top, footer) {
                    detectTapGestures { point ->
                        val plotWidth = size.width - rightMargin - left
                        if (plotWidth > 0 && point.x in left..(size.width - rightMargin) &&
                            point.y in top..(size.height - footer)
                        ) {
                            val fraction = (point.x - left) / plotWidth
                            val elapsed = (fraction.toDouble() * review.durationMs).roundToLong()
                                .coerceIn(0, review.durationMs - 1)
                            selected = review.hour(review.hourIndex(review.startMs + elapsed))
                        }
                    }
                },
        ) {
            val right = size.width - rightMargin
            val bottom = size.height - footer
            val width = right - left
            if (width <= 0 || bottom <= top) return@Canvas
            fun x(time: Long) = left + width * ((time - review.startMs).toDouble() / review.durationMs).toFloat()
            val grid = Palette.Geo.copy(alpha = 0.17f)
            val gap = 6.dp.toPx()
            val dotRadius = 3.dp.toPx()
            drawRect(Palette.SurfaceHigh, Offset(left, top), Size(width, bottom - top))

            val labelCapacity = (width / (timeLabels.width + gap)).toInt().coerceAtLeast(1)
            val hourStride = ceil(review.hourCount.toDouble() / labelCapacity).toInt().coerceAtLeast(1)
            val timeTicks = buildList {
                add(review.startMs)
                for (index in hourStride until review.hourCount step hourStride) add(review.hour(index).startMs)
                add(review.endMs)
            }
            val endLabel = measurer.measure(Fmt.time(review.endMs, zone), axisStyle)
            val endLabelX = right - endLabel.size.width
            val timeY = bottom + 4.dp.toPx()
            var timeLabelRight = left - gap
            timeTicks.forEach { time ->
                val xx = x(time)
                drawLine(grid, Offset(xx, top), Offset(xx, bottom))
                val label = measurer.measure(Fmt.time(time, zone), axisStyle)
                val labelX = when (time) {
                    review.startMs -> left
                    review.endMs -> endLabelX
                    else -> xx - label.size.width / 2f
                }
                if (labelX >= timeLabelRight + gap &&
                    (time == review.endMs || labelX + label.size.width + gap <= endLabelX)
                ) {
                    drawText(label, topLeft = Offset(labelX, timeY))
                    timeLabelRight = labelX + label.size.width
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
                    val xx = x(maxOf(review.startMs, midnight))
                    if (day != startDate) {
                        drawLine(Palette.Geo.copy(alpha = 0.45f), Offset(xx, top), Offset(xx, bottom))
                    }
                    val label = measurer.measure(Fmt.dayMonth(midnight, zone), dateStyle)
                    val dayEnd = minOf(day.plusDays(1).startMillis(zone), review.endMs)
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
                val yy = top + (bottom - top) * index / divisions
                drawLine(grid, Offset(left, yy), Offset(right, yy))
                if (paceRange.isNotEmpty()) {
                    drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
                }
            }

            val placedLabels = mutableListOf<Rect>()
            for (hour in review.recordedHours) {
                val from = x(hour.startMs)
                val to = x(hour.endMs)
                val centerX = (from + to) / 2f
                if (hour.isFullStop) {
                    drawRect(Palette.Warn.copy(alpha = 0.12f), Offset(from, top), Size(to - from, bottom - top))
                    val bar = minOf(3.dp.toPx(), (to - from) / 5f)
                    if (bar >= 1f) {
                        val middle = (top + bottom) / 2f
                        for (offset in listOf(-1.5f, 0.5f)) {
                            drawRect(Palette.Warn, Offset(centerX + bar * offset, middle - 6.dp.toPx()), Size(bar, 12.dp.toPx()))
                        }
                    }
                    continue
                }
                val seconds = hour.activity.paceSeconds?.takeIf { it > 0 } ?: continue
                val centerY = top + (bottom - top) * ((seconds - minPace) / (step * divisions)).toFloat()
                val center = Offset(centerX, centerY)
                drawCircle(Palette.Geo, dotRadius, center)
                if (selected?.startMs == hour.startMs) {
                    drawCircle(Palette.Geo, dotRadius + 3.dp.toPx(), center, style = Stroke(1.dp.toPx()))
                }
                val label = measurer.measure(Fmt.pace(seconds), paceStyle)
                val labelX = (centerX - label.size.width / 2f).coerceIn(left, (right - label.size.width).coerceAtLeast(left))
                val labelY = centerY - label.size.height - dotRadius - 2.dp.toPx()
                val area = Rect(Offset(labelX, labelY), Size(label.size.width.toFloat(), label.size.height.toFloat()))
                if (placedLabels.none { it.inflate(gap / 2).overlaps(area) }) {
                    drawText(label, topLeft = area.topLeft)
                    placedLabels += area
                }
            }
        }
        selected?.let { hour ->
            val pace = hour.activity.paceSeconds?.let { "${Fmt.pace(it)} мин/км" }
                ?: if (hour.isFullStop) "Стоянка" else "Нет данных"
            Text(
                "${paceHourLabel(hour, dayCount > 0, zone)} · $pace",
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (hour.isFullStop) Palette.Warn else Palette.Text,
            )
        }
    }
}

private fun LocalDate.startMillis(zone: ZoneId): Long = atStartOfDay(zone).toInstant().toEpochMilli()
