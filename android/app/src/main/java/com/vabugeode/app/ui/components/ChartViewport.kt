package com.vabugeode.app.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max

/** Видимая часть временного диапазона, от 0 до 1. */
internal data class ChartViewport(val start: Double = 0.0, val span: Double = 1.0) {
    val zoom get() = 1.0 / span
    val zoomed get() = span < 0.999999

    fun transform(scale: Double, anchor: Double, pan: Double, minimumSpan: Double): ChartViewport {
        if (!scale.isFinite() || scale <= 0 || !anchor.isFinite() || !pan.isFinite()) return this
        val nextSpan = (span / scale).coerceIn(minimumSpan.coerceIn(0.0, 1.0), 1.0)
        val focus = anchor.coerceIn(0.0, 1.0)
        val nextStart = start + focus * span - (focus + pan) * nextSpan
        return ChartViewport(nextStart.coerceIn(0.0, 1.0 - nextSpan), nextSpan)
    }
}

/** Для линии сохраняем по одной соседней точке за краями окна. Прореживаем уже этот участок. */
internal fun chartWindowPoints(points: List<Pair<Long, Double>>, start: Long, end: Long): List<Pair<Long, Double>> {
    if (points.isEmpty()) return points
    val from = max(0, pointIndex(points, start) - 1)
    val through = pointIndex(points, end, afterEqual = true)
    return points.subList(from, (through + 1).coerceAtMost(points.size))
}

private fun pointIndex(points: List<Pair<Long, Double>>, time: Long, afterEqual: Boolean = false): Int {
    var lo = 0
    var hi = points.size
    while (lo < hi) {
        val mid = (lo + hi) / 2
        val sampleTime = points[mid].first
        if (sampleTime < time || (afterEqual && sampleTime == time)) lo = mid + 1 else hi = mid
    }
    return lo
}

/** Готовая серия температур упорядочена по времени и не содержит пустых значений.
 * Обе границы входят в ночь. subList не копирует измерения и сохраняет первый минимум. */
internal fun nightMinimumTemperature(
    samples: List<Pair<Long, Double>>, sunset: Long, sunrise: Long?,
): Pair<Long, Double>? {
    val from = pointIndex(samples, sunset)
    val until = sunrise?.let { pointIndex(samples, it, afterEqual = true) } ?: samples.size
    return if (from >= until) null else samples.subList(from, until).minByOrNull { it.second }
}

internal fun chartHasGap(start: Long, end: Long, restarts: List<Long>): Boolean {
    if (end - start > CHART_GAP_MS) return true
    val index = restarts.binarySearch(start + 1).let { if (it >= 0) it else -it - 1 }
    return index < restarts.size && restarts[index] <= end
}

/** Убирает единичные скачки и рост оценки заряда внутри непрерывной записи. */
internal fun dischargeSeries(samples: List<Pair<Long, Double>>, restarts: List<Long>): List<Pair<Long, Double>> {
    val boundaries = buildList {
        add(0)
        for (i in 1 until samples.size) {
            if (chartHasGap(samples[i - 1].first, samples[i].first, restarts)) add(i)
        }
        add(samples.size)
    }
    return buildList(samples.size) {
        for ((start, end) in boundaries.zipWithNext()) {
            var level = Double.POSITIVE_INFINITY
            for (i in start until end) {
                val estimate = if (end - start < 3) samples[i].second else {
                    val from = (i - 1).coerceIn(start, end - 3)
                    val a = samples[from].second
                    val b = samples[from + 1].second
                    val c = samples[from + 2].second
                    maxOf(minOf(a, b), minOf(maxOf(a, b), c))
                }
                level = minOf(level, estimate)
                add(samples[i].first to level)
            }
        }
    }
}

internal fun chartPointAt(points: List<Pair<Long, Double>>, time: Long, restarts: List<Long> = emptyList()): Pair<Long, Double>? {
    val index = pointIndex(points, time)
    val next = points.getOrNull(index) ?: return null
    if (next.first == time) return next
    val previous = points.getOrNull(index - 1) ?: return null
    if (chartHasGap(previous.first, next.first, restarts)) return null
    return if (time - previous.first <= next.first - time) previous else next
}

private const val DAY_MS = 86_400_000L
private val dateLabel = DateTimeFormatter.ofPattern("dd.MM")
private val dateWithYearLabel = DateTimeFormatter.ofPattern("dd.MM.yy")
private val timeLabel = DateTimeFormatter.ofPattern("HH:mm")
private val timeWithSecondsLabel = DateTimeFormatter.ofPattern("HH:mm:ss")

internal fun chartTimeStep(spanMs: Long): Long =
    listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L, 900_000L,
        1_800_000L, 3_600_000L, 10_800_000L, 21_600_000L, 43_200_000L, DAY_MS)
        .firstOrNull { it >= spanMs / 4 } ?: ((spanMs / 4 / DAY_MS + 1) * DAY_MS)

internal data class ChartTimeTick(val timeMs: Long, val label: String)

internal fun chartTimeTicks(start: Long, end: Long, zone: ZoneId): List<ChartTimeTick> {
    val step = chartTimeStep(end - start)
    val first = Instant.ofEpochMilli(start).atZone(zone)
    val last = Instant.ofEpochMilli(end).atZone(zone)
    val formatDate = if (first.year == last.year) dateLabel else dateWithYearLabel
    if (end - start >= 2 * DAY_MS) {
        val dayStep = max(1L, step / DAY_MS)
        val nextDay = (Math.floorDiv(first.toLocalDate().toEpochDay(), dayStep) + 1) * dayStep
        return buildList {
            var date = LocalDate.ofEpochDay(nextDay)
            while (true) {
                val time = date.atStartOfDay(zone).toInstant().toEpochMilli()
                if (time >= end) break
                add(ChartTimeTick(time, formatDate.format(date)))
                date = date.plusDays(dayStep)
            }
        }
    }

    val showDate = first.toLocalDate() != last.toLocalDate()
    val formatTime = if (step < 60_000) timeWithSecondsLabel else timeLabel
    val offset = first.offset.totalSeconds * 1_000L
    return buildList {
        var time = (Math.floorDiv(start + offset, step) + 1) * step - offset
        while (time < end) {
            val local = Instant.ofEpochMilli(time).atZone(zone)
            val label = formatTime.format(local)
            add(ChartTimeTick(time, if (showDate) "${formatDate.format(local)} $label" else label))
            time += step
        }
    }
}
