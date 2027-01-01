package com.vabugeode.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import com.vabugeode.app.astro.SunSchedule
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

/** Ряд данных для графика: (время UTC мс, значение). */
data class ChartSeries(
    val points: List<Pair<Long, Double>>,
    val color: Color,
    val label: String,
)

/** Long overviews keep light/dark shading. Zooming back in restores individual sun events. */
internal fun chartSunMarkers(sun: SunSchedule?, start: Long, end: Long): List<SunSchedule.Event> {
    if (sun == null || end - start > 48 * 3_600_000L) return emptyList()
    return sun.events.filter {
        it.timeMs in start..end && (it.kind == SunSchedule.Kind.SUNRISE || it.kind == SunSchedule.Kind.SUNSET)
    }.sortedBy { it.timeMs }
}

/** Сумерки заканчиваются только соседним событием. В белые ночи следующий
 * конец сумерек может наступить через недели, уже после множества восходов. */
internal fun chartTwilightEnd(sun: SunSchedule, index: Int): SunSchedule.Event? {
    val event = sun.events[index]
    val next = sun.events.getOrNull(index + 1) ?: return null
    if (next.timeMs <= event.timeMs) return null
    return when (event.kind) {
        SunSchedule.Kind.SUNSET -> next.takeIf { it.kind == SunSchedule.Kind.DUSK }
        SunSchedule.Kind.DAWN -> next.takeIf { it.kind == SunSchedule.Kind.SUNRISE }
        else -> null
    }
}

internal data class RecentChartScale(val startMs: Long, val endMs: Long, val endLabel: String)

/**
 * Линейный график по времени. Умеет: восходы и закаты (солнышки), затенение ночей,
 * отрезки событий (привал, пропуск записи, подмена), разрывы при пропусках данных,
 * «ползунок» пальцем с подсказкой значения.
 */
@Composable
internal fun LineChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    unit: String = "",
    digits: Int = 1,
    sun: SunSchedule? = null,
    showAxes: Boolean = true,
    interactive: Boolean = true,
    bands: List<ChartBand> = emptyList(),
    readingTimeMs: Long? = null,
    showBackground: Boolean = true,
    recentScale: RecentChartScale? = null,
    compactHeader: (@Composable (controls: @Composable () -> Unit) -> Unit)? = null,
    timeBounds: LongRange? = null,
    sampleBreaks: List<Long> = emptyList(),
    paceScale: Boolean = false,
    holdLevel: Boolean = false,
    cursorTime: (() -> Long?)? = null,
    onTimeTap: ((Long) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val restarts = remember(bands, sampleBreaks) { (bands.filter { it.restart }.map { it.endMs } + sampleBreaks).sorted() }
    var touchX by remember { mutableStateOf<Float?>(null) }
    // Линия прорисовывается слева направо один раз — при первом показе графика
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }

    val pointCount = series.sumOf { it.points.size }
    val readingTimeLabel = readingTimeMs?.let { "Замер · ${Fmt.dayMonth(it)}, ${Fmt.time(it)}" }
    if (pointCount < 2 && recentScale == null) {
        if (readingTimeLabel != null) Text(readingTimeLabel, color = Palette.TextDim, fontSize = 11.sp)
        else Canvas(modifier) {}
        return
    }
    val fullStart = recentScale?.startMs ?: timeBounds?.first ?: remember(series) {
        series.asSequence().flatMap { it.points }.minOf { it.first }
    }
    val minimumDuration = if (timeBounds == null) 60_000L else 1L
    val end = recentScale?.endMs ?: timeBounds?.last ?: remember(series) {
        series.asSequence().flatMap { it.points }.maxOf { it.first }
    }
    val latestEnd = max(end, fullStart + minimumDuration)
    // Keep an inspected window stable when new telemetry extends the right edge.
    val inspectable = readingTimeMs != null
    var viewport by if (inspectable) {
        rememberSaveable(fullStart, stateSaver = listSaver(
            save = { view: ChartViewport -> listOf(view.start, view.span) },
            restore = { ChartViewport(it[0], it[1]) },
        )) { mutableStateOf(ChartViewport()) }
    } else remember(fullStart) { mutableStateOf(ChartViewport()) }
    var frozenEnd by if (inspectable) rememberSaveable(fullStart) { mutableStateOf<Long?>(null) }
        else remember { mutableStateOf<Long?>(null) }
    val selectedTime = if (inspectable) cursorTime?.invoke() else null
    val fullEnd = frozenEnd?.coerceIn(selectedTime?.coerceIn(fullStart, latestEnd) ?: fullStart, latestEnd) ?: latestEnd
    val fullSpan = fullEnd - fullStart
    if (inspectable) {
        var wasPinned by remember { mutableStateOf(false) }
        LaunchedEffect(viewport.zoomed, viewport.start + viewport.span < 0.999999, selectedTime, fullStart) {
            if (wasPinned && selectedTime == null) {
                frozenEnd = null
                viewport = viewport.copy(start = 1.0 - viewport.span)
            }
            wasPinned = selectedTime != null
            frozenEnd = if (selectedTime != null || viewport.zoomed && viewport.start + viewport.span < 0.999999) fullEnd else null
            val focus = selectedTime ?: return@LaunchedEffect
            val fraction = (focus - fullStart).toDouble() / fullSpan
            if (fraction !in viewport.start..(viewport.start + viewport.span)) {
                viewport = viewport.copy(start = (fraction - viewport.span / 2).coerceIn(0.0, 1.0 - viewport.span))
            }
        }
    }
    val minimumSpan = max(1.0 / 64, min(60_000.0 / fullSpan, 1.0))
    val currentMinimum by rememberUpdatedState(minimumSpan)
    val t0 = recentScale?.startMs ?: (fullStart + (viewport.start * fullSpan).toLong())
    val t1 = recentScale?.endMs ?: max(t0 + 1, fullStart + ((viewport.start + viewport.span) * fullSpan).toLong())
    val zone = ZoneId.systemDefault()
    val timeTicks = remember(t0, t1, zone, showAxes) {
        if (showAxes) chartTimeTicks(t0, t1, zone) else emptyList()
    }
    val window = remember(series, t0, t1, restarts, holdLevel) {
        val curves = series.map { it.copy(points = chartWindowPoints(it.points, t0, t1)) }
        ChartWindow(curves, restarts, holdLevel, t0..t1)
    }
    var vMin = window.minimum
    var vMax = window.maximum
    if (vMax - vMin < 1e-6) { vMin -= 1; vMax += 1 }
    val padV = (vMax - vMin) * 0.12
    vMin -= padV; vMax += padV

    val axisStyle = TextStyle(color = Palette.TextDim, fontSize = 10.sp)
    val density = LocalDensity.current
    fun formatValue(value: Double, precision: Int) =
        if (paceScale) Fmt.pace(value.roundToInt()) else Fmt.num(value, precision)
    if (paceScale) vMin = vMin.coerceAtLeast(0.0)
    val axisWidth = if (!showAxes) 0f else with(density) {
        val decimals = ceil(-log10(niceStep((vMax - vMin) / 4))).toInt().coerceIn(0, 6)
        val labelWidth = max(
            measurer.measure(formatValue(vMin, decimals), axisStyle).size.width,
            measurer.measure(formatValue(vMax, decimals), axisStyle).size.width,
        )
        max(40.dp.toPx(), labelWidth + 7.dp.toPx())
    }
    val currentAxisWidth by rememberUpdatedState(axisWidth)
    val recentSpan = (t1 - t0).takeIf { recentScale != null }
    val recentLabelStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, fontSize = 10.sp, letterSpacing = 0.sp)
    val tap by rememberUpdatedState(onTimeTap)
    val range by rememberUpdatedState(t0..t1)
    val gestureMod = if (interactive) Modifier.pointerInput(fullStart, showAxes) {
        awaitEachGesture {
            val down = awaitFirstDown()
            touchX = down.position.x
            var travel = Offset.Zero
            var horizontal = false
            var vertical = false
            var multiple = false
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    if (!multiple && !horizontal && !vertical && !ev.changes.any { it.isConsumed }) {
                        val fraction = (down.position.x - currentAxisWidth) /
                            (size.width - currentAxisWidth - 6.dp.toPx()).coerceAtLeast(1f)
                        if (fraction in 0f..1f) tap?.invoke(range.first + ((range.last - range.first) * fraction.toDouble()).toLong())
                    }
                    break
                }
                if (!multiple && !horizontal && ev.changes.any { it.isConsumed }) break
                val left = currentAxisWidth
                val width = (size.width - left - 6.dp.toPx()).coerceAtLeast(1f)
                if (pressed.size >= 2) {
                    multiple = true
                    touchX = null
                    val centroid = ev.calculateCentroid(useCurrent = false)
                    val pan = ev.calculatePan().x / width
                    val anchor = ((centroid.x - left) / width).toDouble()
                    viewport = viewport.transform(ev.calculateZoom().toDouble(), anchor, pan.toDouble(), currentMinimum)
                    ev.changes.forEach { it.consume() }
                } else if (multiple) {
                    // После отпускания второго пальца не превращаем масштабирование в рывок ползунка.
                    ev.changes.forEach { it.consume() }
                } else {
                    val c = pressed.first()
                    val delta = c.position - c.previousPosition
                    travel += delta
                    if (!horizontal && !vertical && travel.getDistance() > viewConfiguration.touchSlop) {
                        horizontal = abs(travel.x) > abs(travel.y)
                        vertical = !horizontal
                    }
                    if (horizontal) {
                        if (viewport.zoomed) {
                            viewport = viewport.transform(1.0, 0.5, (delta.x / width).toDouble(), currentMinimum)
                            touchX = null
                        } else touchX = c.position.x
                        c.consume()
                    } else if (vertical) touchX = null // вертикальный жест остаётся прокрутке страницы
                    else touchX = c.position.x
                }
            }
            touchX = null
        }
    } else Modifier

    val controls: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val buttonSize = if (compactHeader != null) Modifier.width(32.dp) else Modifier
            IconButton(onClick = { viewport = viewport.transform(0.5, 0.5, 0.0, minimumSpan) },
                modifier = buttonSize, enabled = viewport.zoomed) {
                Icon(Icons.Default.Remove, contentDescription = "Отдалить график", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = { viewport = viewport.transform(2.0, 0.5, 0.0, minimumSpan) },
                modifier = buttonSize, enabled = viewport.span > minimumSpan + 0.000001) {
                Icon(Icons.Default.Add, contentDescription = "Приблизить график", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = { viewport = ChartViewport(); touchX = null }, modifier = buttonSize, enabled = viewport.zoomed) {
                Icon(Icons.Default.Restore, contentDescription = "Показать весь период", modifier = Modifier.size(19.dp))
            }
        }
    }
    val solarMarkers = remember(sun, t0, t1, showAxes, recentScale) {
        if (showAxes || recentScale != null) chartSunMarkers(sun, t0, t1) else emptyList()
    }
    Column(modifier) {
        if (interactive && showAxes) {
            if (compactHeader != null) compactHeader(controls)
            else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (readingTimeLabel != null) Text(readingTimeLabel, color = Palette.TextDim, fontSize = 11.sp)
                    if (readingTimeLabel == null || viewport.zoomed) {
                        Text("${Fmt.num(viewport.zoom, 1)}×", color = Palette.TextDim, fontSize = 11.sp)
                    }
                }
                controls()
            }
        }
    // В архиве при переносе подписей растёт шапка. Графику оставляем
    // те же 174 dp, что и при одной строке и панели управления в 48 dp.
    val plot = if (interactive && showAxes && compactHeader != null) Modifier.height(174.dp)
        else Modifier.weight(1f)
    Canvas(plot.fillMaxWidth().then(gestureMod).semantics {
        contentDescription = if (recentSpan != null) "График температуры за ${recentTimeLabel(recentSpan)}" else "График"
        val zoomLabel = "Масштаб ${Fmt.num(viewport.zoom, 1)}"
        stateDescription = when {
            recentScale != null -> recentScale.endLabel
            readingTimeMs != null -> {
                val sample = chartPointAt(series.first().points, readingTimeMs, restarts)
                val value = sample?.let { formatValue(it.second, digits) }.orEmpty()
                "${series.first().label}, $value $unit, ${Fmt.dateTime(readingTimeMs)}. " +
                    "Период с ${Fmt.dateTime(t0)} по ${Fmt.dateTime(t1)}. $zoomLabel"
            }
            else -> zoomLabel
        }
    }) {

        val left = if (showAxes) axisWidth else if (recentScale != null) 3.dp.toPx() else 0f
        val bottom = if (showAxes || recentScale != null) max(20.dp.toPx(), 14.sp.toPx() + 5.dp.toPx()) else 0f
        val top = when {
            showAxes && solarMarkers.isNotEmpty() -> max(32.dp.toPx(), 16.dp.toPx() + 14.sp.toPx())
            showAxes -> 8.dp.toPx()
            else -> 4.dp.toPx()
        }
        val right = if (recentScale != null) left else 6.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        if (w <= 0f || h <= 0f) return@Canvas

        fun x(t: Long) = left + ((t - t0).toFloat() / (t1 - t0).toFloat()) * w
        fun y(v: Double) = top + ((vMax - v) / (vMax - vMin)).toFloat() * h

        if (showBackground && w > 0 && h > 0) drawOscilloscopeBackground(left, top, w, h)

        // Ночь: от конца вечерних сумерек до начала утренних; сумерки — плавным переходом
        if (sun != null) {
            for ((n0, n1) in sun.nights(t0, t1)) {
                drawRect(NIGHT, topLeft = Offset(x(n0), top), size = Size(x(n1) - x(n0), h))
            }
            for ((i, e) in sun.events.withIndex()) {
                if (e.timeMs >= t1) break
                val other = chartTwilightEnd(sun, i) ?: continue
                val a0 = max(e.timeMs, t0)
                val a1 = min(other.timeMs, t1)
                if (a1 <= a0) continue
                val evening = e.kind == SunSchedule.Kind.SUNSET
                drawRect(
                    brush = Brush.horizontalGradient(
                        if (evening) listOf(NIGHT.copy(alpha = 0f), NIGHT) else listOf(NIGHT, NIGHT.copy(alpha = 0f)),
                        startX = x(e.timeMs), endX = x(other.timeMs),
                    ),
                    topLeft = Offset(x(a0), top), size = Size(x(a1) - x(a0), h),
                )
            }
        }

        // Отрезки событий: заливка и подпись сверху, если помещается
        val bandStyle = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Medium)
        for (b in bands) {
            val a0 = max(b.startMs, t0)
            val a1 = min(b.endMs, t1)
            if (a1 <= a0) continue
            val bx = x(a0)
            val bw = max(x(a1) - bx, 1.dp.toPx())
            drawRect(b.color.copy(alpha = 0.10f), topLeft = Offset(bx, top), size = Size(bw, h))
            drawLine(b.color.copy(alpha = 0.5f), Offset(bx, top), Offset(bx + bw, top), strokeWidth = 2.dp.toPx())
            if (showAxes) {
                val tl = measurer.measure(b.label, bandStyle.copy(color = b.color))
                if (tl.size.width + 4.dp.toPx() <= bw) drawText(tl, topLeft = Offset(bx + 2.dp.toPx(), top + 3.dp.toPx()))
            }
        }

        // Сетка и подписи по Y
        if (recentScale != null) {
            val grid = Palette.Geo.copy(alpha = 0.12f)
            for (division in 0..12) {
                val xx = left + w * division / 12
                drawLine(grid, Offset(xx, top), Offset(xx, top + h))
            }
            for (division in 0..5) {
                val yy = top + h * division / 5
                drawLine(grid, Offset(left, yy), Offset(left + w, yy))
            }
            val baseline = top + h
            drawLine(Palette.Geo.copy(alpha = 0.28f), Offset(left, baseline), Offset(left + w, baseline))
            val labelTop = baseline + 5.dp.toPx()
            val span = t1 - t0
            val first = measurer.measure(if (span < 1_000) "0 с" else "−${recentTimeLabel(span)}", recentLabelStyle)
            val last = measurer.measure(recentScale.endLabel, recentLabelStyle)
            val rightX = left + w - last.size.width
            if (first.size.width <= w) drawText(first, topLeft = Offset(left, labelTop))
            if (rightX >= left + first.size.width + 6.dp.toPx()) {
                drawText(last, topLeft = Offset(rightX, labelTop))
            }
        }
        if (showAxes) {
            val step = niceStep((vMax - vMin) / 4).coerceAtLeast(if (paceScale) 1.0 else 0.0)
            val grid = Color(0xFF9CBDB5)
            val minor = step / 5
            val first = ceil(vMin / minor).toInt()
            val last = floor(vMax / minor).toInt()
            for (division in first..last) {
                if (division % 5 == 0) continue
                val yy = y(division * minor)
                drawLine(grid.copy(alpha = 0.08f), Offset(left, yy), Offset(left + w, yy))
            }
            var previousLabelTop = Float.POSITIVE_INFINITY
            var v = ceil(vMin / step) * step
            while (v <= vMax) {
                val yy = y(v)
                drawLine(
                    grid.copy(alpha = 0.22f), Offset(left, yy), Offset(left + w, yy), strokeWidth = 1f,
                )
                val decimals = ceil(-log10(step)).toInt().coerceIn(0, 6)
                val label = formatValue(v, decimals)
                val tl = measurer.measure(label, axisStyle)
                val labelTop = yy - tl.size.height / 2f
                if (labelTop + tl.size.height + 2.dp.toPx() <= previousLabelTop) {
                    drawText(tl, topLeft = Offset(left - tl.size.width - 6.dp.toPx(), labelTop))
                    previousLabelTop = labelTop
                }
                v += step
            }
            // Подпись, которая налезла бы на предыдущую, пропускаем (узкий экран, длинный поход)
            var lastRight = Float.NEGATIVE_INFINITY
            var endLabelX = left + w
            var shownEndDate: String? = null
            if (timeBounds != null) {
                val first = Instant.ofEpochMilli(t0).atZone(zone)
                val last = Instant.ofEpochMilli(t1).atZone(zone)
                val datesOnly = t1 - t0 >= 172_800_000L
                val labelFormat = when {
                    first.year != last.year -> dateWithYearAxis
                    datesOnly -> dateAxis
                    first.toLocalDate() != last.toLocalDate() -> dateTimeAxis
                    t1 - t0 < 60_000L -> secondsAxis
                    else -> timeAxis
                }
                val startLabel = measurer.measure(labelFormat.format(first), axisStyle)
                val endText = labelFormat.format(last)
                val endLabel = measurer.measure(endText, axisStyle)
                val labelY = top + h + 4.dp.toPx()
                drawText(startLabel, topLeft = Offset(left, labelY))
                lastRight = left + startLabel.size.width
                if (left + w - endLabel.size.width > lastRight + 6.dp.toPx()) {
                    endLabelX = left + w - endLabel.size.width
                    drawText(endLabel, topLeft = Offset(endLabelX, labelY))
                    if (datesOnly) shownEndDate = endText
                }
            }
            for (tick in timeTicks) {
                val xx = x(tick.timeMs)
                if (xx > left && xx < left + w) {
                    drawLine(grid.copy(alpha = 0.18f), Offset(xx, top), Offset(xx, top + h))
                }
                // Keep the midnight grid line. A visible end label already names that day.
                if (tick.label == shownEndDate) continue
                val tl = measurer.measure(tick.label, axisStyle)
                val l = xx - tl.size.width / 2
                if (l > left && xx + tl.size.width / 2 + 6.dp.toPx() < endLabelX && l > lastRight + 6.dp.toPx()) {
                    drawText(tl, topLeft = Offset(l, top + h + 4.dp.toPx()))
                    lastRight = l + tl.size.width
                }
            }
        }

        // Закаты и восходы: пунктир и солнышко (закат — оранжевое садится, восход — жёлтое встаёт)
        if (solarMarkers.isNotEmpty()) {
            var sunLabelRight = Float.NEGATIVE_INFINITY
            var sunIconRight = Float.NEGATIVE_INFINITY
            for ((i, e) in solarMarkers.withIndex()) {
                val rising = e.kind == SunSchedule.Kind.SUNRISE
                val c = if (rising) Palette.Sunrise else Palette.SunsetSun
                val xs = x(e.timeMs)
                val r = (if (showAxes) 4.5f else 3.5f).dp.toPx()
                // Пунктир относится к реальному времени даже при тесной паре значков.
                drawLine(
                    c.copy(alpha = 0.48f), Offset(xs, top), Offset(xs, top + h), strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
                val prev = solarMarkers.getOrNull(i - 1)?.let { x(it.timeMs) }
                val next = solarMarkers.getOrNull(i + 1)?.let { x(it.timeMs) }
                val icon = solarMarkerCenter(xs, prev, next, size.width, 5f * r, left)
                if (icon - 2.2f * r < sunIconRight) continue
                sunIconRight = icon + 2.2f * r
                val horizon = if (showAxes) top - 3.dp.toPx() else top + r * 2.4f
                drawSun(icon, horizon, r, c, rising)
                if (showAxes) {
                    // Время — над солнышком, по центру; налезает на соседнее — пропускаем
                    val tl = measurer.measure(Fmt.time(e.timeMs), TextStyle(color = c, fontSize = 10.sp, fontWeight = FontWeight.SemiBold))
                    if (tl.size.width > size.width) continue
                    val label = solarMarkerCenter(xs, prev, next, size.width, tl.size.width + 6.dp.toPx(), left)
                    val tx = (label - tl.size.width / 2).coerceIn(0f, size.width - tl.size.width)
                    if (tx > sunLabelRight + 4.dp.toPx()) {
                        drawText(tl, topLeft = Offset(tx, horizon - r * 2.2f - tl.size.height))
                        sunLabelRight = tx + tl.size.width
                    }
                }
            }
        }

        // Ряды
        val maxPts = max(60, (w / 2.5f).toInt())
        val stepped = recentScale != null
        val edge = if (stepped) 2.dp.toPx() else 0f
        val threshold = if (showAxes && !stepped && !holdLevel)
            (vMax - vMin) * 4.dp.toPx() / h else Double.POSITIVE_INFINITY
        val samples = window.samples(maxPts, threshold)
        clipRect(left = left - edge, top = top, right = left + (w + edge) * reveal.value, bottom = top + h) {
            samples.forEach { (s, pts) ->
                drawSeries(s, pts, ::x, ::y, top + h, compact = !showAxes,
                    stepped = stepped || holdLevel, holdLevel = holdLevel)
            }
        }
        // Точка на первой или последней секунде должна быть видна целиком.
        if (threshold.isFinite() && samples.size == 1) {
            val (s, pts) = samples.single()
            for (p in pts) if (p.peak && x(p.t) <= left + w * reveal.value) {
                val center = Offset(x(p.t), y(p.v))
                drawCircle(lerp(s.color, Color.White, .22f), 3.dp.toPx(), center)
                drawCircle(Palette.Bg, 1.6.dp.toPx(), center)
            }
        }

        // Ползунок
        cursorTime?.invoke()?.takeIf { it in t0..t1 }?.let {
            drawLine(Palette.Geo, Offset(x(it), top), Offset(x(it), top + h), 1.dp.toPx())
            if (inspectable) chartPointAt(series.first().points, it, restarts)?.let { sample ->
                val center = Offset(x(sample.first), y(sample.second))
                drawCircle(Palette.Bg, 6.dp.toPx(), center)
                drawCircle(series.first().color, 4.dp.toPx(), center)
            }
        }
        val tx = touchX
        if (tx != null && tx in left..(left + w)) {
            val t = t0 + ((tx - left) / w * (t1 - t0)).toLong()
            drawLine(Palette.TextDim, Offset(tx, top), Offset(tx, top + h), strokeWidth = 1.dp.toPx())
            val lines = mutableListOf(Fmt.dateTime(t))
            series.forEach { s ->
                val p = chartPointAt(s.points, t, restarts) ?: return@forEach
                if (p.first in t0..t1) {
                    val center = Offset(x(p.first), y(p.second))
                    drawCircle(Palette.Bg, 6.dp.toPx(), center)
                    drawCircle(s.color, 4.dp.toPx(), center)
                }
                lines += "${s.label}: ${formatValue(p.second, digits)} $unit"
            }
            if (lines.size == 1) lines += "Нет данных"
            val text = lines.joinToString("\n")
            val tl = measurer.measure(text, TextStyle(color = Palette.Text, fontSize = 11.sp))
            val pad = 6.dp.toPx()
            val bw = tl.size.width + pad * 2
            val gap = 8.dp.toPx()
            val preferredX = if (tx + bw + gap < left + w) tx + gap else tx - bw - gap
            val bx = preferredX.coerceIn(left, (left + w - bw).coerceAtLeast(left))
            drawRoundRect(Palette.SurfaceHigh, Offset(bx, top + 4.dp.toPx()), Size(bw, tl.size.height + pad * 2), CornerRadius(8.dp.toPx()))
            drawText(tl, topLeft = Offset(bx + pad, top + 4.dp.toPx() + pad))
        }
    }
    }
}

private fun recentTimeLabel(ms: Long): String = when {
    ms < 60_000 -> "${ms / 1_000} с"
    ms % 3_600_000 < 60_000 -> "${ms / 3_600_000} ч"
    else -> Fmt.duration(ms)
}

private val NIGHT = Color(0x4A2A2F66)

/** Короткий день или ночь. Раздвигаем только тесную пару по сторонам от её середины.
 * Если сразу три события слишком близки, остаётся обычная защита от наложения. */
internal fun solarMarkerCenter(
    x: Float, prev: Float?, next: Float?, width: Float, slot: Float, axis: Float = 0f,
): Float {
    // Значок не должен попадать на верхнюю подпись вертикальной оси.
    val start = maxOf(0f, axis - slot / 2)
    if (width - start < 2 * slot) return x
    val left = prev?.takeIf { x - it < slot }
    val right = next?.takeIf { it - x < slot }
    return when {
        left != null && right == null -> ((left + x) / 2).coerceIn(start + slot, width - slot) + slot / 2
        right != null && left == null -> ((x + right) / 2).coerceIn(start + slot, width - slot) - slot / 2
        else -> x
    }
}

/** Солнышко на линии горизонта: половина диска, лучи и стрелка вверх (восход) или вниз (закат) */
private fun DrawScope.drawSun(cx: Float, horizon: Float, r: Float, c: Color, rising: Boolean) {
    drawArc(c, startAngle = 180f, sweepAngle = 180f, useCenter = true, topLeft = Offset(cx - r, horizon - r), size = Size(r * 2, r * 2))
    for (deg in listOf(200.0, 235.0, 270.0, 305.0, 340.0)) {
        val a = Math.toRadians(deg)
        val ca = kotlin.math.cos(a).toFloat()
        val sa = kotlin.math.sin(a).toFloat()
        drawLine(c, Offset(cx + ca * r * 1.45f, horizon + sa * r * 1.45f), Offset(cx + ca * r * 2.0f, horizon + sa * r * 2.0f), strokeWidth = r * 0.28f)
    }
    drawLine(c, Offset(cx - r * 2.2f, horizon), Offset(cx + r * 2.2f, horizon), strokeWidth = r * 0.3f)
    // Стрелка под горизонтом
    val ay = horizon + r * 0.9f
    val p = Path().apply {
        if (rising) { moveTo(cx - r * 0.7f, ay + r * 0.6f); lineTo(cx + r * 0.7f, ay + r * 0.6f); lineTo(cx, ay - r * 0.1f) }
        else { moveTo(cx - r * 0.7f, ay); lineTo(cx + r * 0.7f, ay); lineTo(cx, ay + r * 0.7f) }
        close()
    }
    drawPath(p, c)
}
private fun DrawScope.drawOscilloscopeBackground(left: Float, top: Float, width: Float, height: Float) {
    val origin = Offset(left, top)
    val bounds = Size(width, height)
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFF223839), 0.65f to Color(0xFF15282C), 1f to Color(0xFF0C171D),
            center = Offset(left + width * 0.5f, top + height * 0.44f),
            radius = maxOf(width, height) * 0.66f,
        ), origin, bounds,
    )
    val shade = Color.Black.copy(alpha = 0.42f)
    drawRect(
        Brush.verticalGradient(0f to shade, 0.07f to Color.Transparent, 0.92f to Color.Transparent, 1f to shade,
            startY = top, endY = top + height), origin, bounds,
    )
    drawRect(
        Brush.horizontalGradient(0f to shade, 0.06f to Color.Transparent, 0.94f to Color.Transparent, 1f to shade,
            startX = left, endX = left + width), origin, bounds,
    )
    drawRect(Color(0xFF6A8B87).copy(alpha = 0.26f), origin, bounds, style = Stroke(width = 1.dp.toPx()))
}

// The cursor and reveal change every frame, but the samples depend only on
// the visible data, recording breaks, step mode and plot size.
internal class ChartWindow(
    private val curves: List<ChartSeries>,
    private val restarts: List<Long>,
    private val holdLevel: Boolean,
    visible: LongRange,
) {
    private val low = curves.asSequence().flatMap { it.points }.minByOrNull { it.second }
    private val high = curves.asSequence().flatMap { it.points }.maxByOrNull { it.second }
    val minimum = low?.second ?: 0.0
    val maximum = high?.second ?: 1.0
    // За пределами окна хранится по одной соседней точке для отрисовки краёв.
    private val extremes = if (curves.size == 1 && minimum < maximum)
        listOfNotNull(low, high).filter { it.first in visible }.sortedBy { it.first }
    else emptyList()
    private var peakThreshold = Double.POSITIVE_INFINITY
    private var limit = -1
    private var cached = emptyList<Pair<ChartSeries, List<ChartPt>>>()

    fun samples(maxPts: Int, threshold: Double): List<Pair<ChartSeries, List<ChartPt>>> {
        if (limit == maxPts && threshold == peakThreshold) return cached
        val samples = curves.map { it to downsample(it.points, maxPts, restarts, holdLevel, extremes, threshold) }
        // Every discontinuity must survive sampling. Draw extreme fragmentation
        // intact without retaining a second copy of the recording.
        if (samples.sumOf { it.second.size } <= 4096) {
            limit = maxPts
            peakThreshold = threshold
            cached = samples
        }
        return samples
    }
}

private fun DrawScope.drawSeries(
    s: ChartSeries,
    pts: List<ChartPt>,
    x: (Long) -> Float,
    y: (Double) -> Float,
    baseY: Float,
    compact: Boolean,
    stepped: Boolean,
    holdLevel: Boolean,
) {
    if (pts.isEmpty()) return
    pts.forEachIndexed { index, point ->
        if ((index == 0 || point.breakBefore) && (index == pts.lastIndex || pts[index + 1].breakBefore)) {
            drawCircle(s.color, 1.8.dp.toPx(), Offset(x(point.t), y(point.v)))
        }
    }
    if (!stepped && pts.size < 2) return
    val line = Path()
    val fill = Path()
    var started = false
    var segStartX = 0f
    var lastX = 0f
    var lastY = 0f
    val pixel = pixelTraceStep.toPx()
    fun snap(value: Float) = round(value / pixel) * pixel
    for (p in pts) {
        val xx = x(p.t)
        val yy = if (stepped && !holdLevel) snap(y(p.v)) else y(p.v)
        if (!started || p.breakBefore) {
            if (started) {
                fill.lineTo(lastX, baseY)
                fill.lineTo(segStartX, baseY)
                fill.close()
            }
            line.moveTo(xx, yy)
            fill.moveTo(xx, yy)
            segStartX = xx
            started = true
        } else if (stepped) {
            val stepX = if (holdLevel) xx else snap((lastX + xx) / 2).coerceIn(lastX, xx)
            line.lineTo(stepX, lastY)
            line.lineTo(stepX, yy)
            line.lineTo(xx, yy)
        } else {
            line.lineTo(xx, yy)
            fill.lineTo(xx, yy)
        }
        lastX = xx
        lastY = yy
    }
    if (stepped) {
        drawPixelTrace(line, s.color)
        drawCircle(s.color, 1.8.dp.toPx(), Offset(lastX, lastY))
        return
    }
    fill.lineTo(lastX, baseY)
    fill.lineTo(segStartX, baseY)
    fill.close()
    drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.12f), s.color.copy(alpha = 0f))))

    val glowScale = if (compact) 0.72f else 1f
    drawPath(line, s.color.copy(alpha = 0.08f), style = Stroke((9 * glowScale).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(line, s.color.copy(alpha = 0.15f), style = Stroke((6 * glowScale).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(line, s.color.copy(alpha = 0.23f), style = Stroke((3.8f * glowScale).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(
        line, lerp(s.color, Color.White, 0.22f),
        style = Stroke(2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private val dateWithYearAxis = DateTimeFormatter.ofPattern("dd.MM.yy")
private val dateAxis = DateTimeFormatter.ofPattern("dd.MM")
private val dateTimeAxis = DateTimeFormatter.ofPattern("dd.MM HH:mm")
private val secondsAxis = DateTimeFormatter.ofPattern("HH:mm:ss")
private val timeAxis = DateTimeFormatter.ofPattern("HH:mm")

internal val pixelTraceStep = 1.5.dp

internal fun DrawScope.drawPixelTrace(path: Path, color: Color, width: Dp = 1.dp) {
    drawPath(path, color.copy(alpha = 0.15f), style = Stroke((width + 2.5.dp).toPx()))
    drawPath(path, lerp(color, Color.White, 0.18f), style = Stroke(width.toPx()))
}

/** Точка после прореживания; breakBefore — перед ней в исходных данных был пропуск. */
internal class ChartPt(val t: Long, val v: Double, val breakBefore: Boolean, val peak: Boolean = false)

/**
 * Прореживание по времени: среднее в корзинах одинаковой длительности.
 * На развёрнутом графике сохраняем крайние точки, если среднее прячет их минимум на 4 dp.
 * Разрыв рисуем только там, где он был в исходных данных (а не из-за редкой записи на стоянке).
 */
private fun downsample(
    points: List<Pair<Long, Double>>, maxPts: Int, restarts: List<Long>, holdLevel: Boolean,
    extremes: List<Pair<Long, Double>>, threshold: Double,
): List<ChartPt> {
    if (points.isEmpty()) return emptyList()
    val t0 = points.first().first
    val span = max(1L, points.last().first - t0)
    val bucketMs = if (points.size <= maxPts) 0L else span / maxPts
    val out = ArrayList<ChartPt>(min(points.size, maxPts + 8))
    var i = 0
    while (i < points.size) {
        val brk = i > 0 && chartHasGap(points[i - 1].first, points[i].first, restarts)
        val bucketEnd = points[i].first + bucketMs
        var sumV = 0.0
        var sumT = 0L
        var n = 0
        var j = i
        while (j < points.size && (j == i || (points[j].first <= bucketEnd && !chartHasGap(points[j - 1].first, points[j].first, restarts)))) {
            sumV += points[j].second; sumT += points[j].first; n++; j++
        }
        if (holdLevel) {
            val (time, value) = points[j - 1]
            out.add(ChartPt(time, value, brk))
        } else {
            // Если среднее заметно скрывает минимум или максимум, оставляем
            // точное время и значение. В одной корзине могут быть обе точки.
            val mean = sumV / n
            val before = out.size
            if (n > 1 && threshold.isFinite() && extremes.isNotEmpty()) {
                val start = points[i].first
                val end = points[j - 1].first
                if (extremes.any { (t, v) -> t in start..end && abs(v - mean) >= threshold }) {
                    for ((time, value) in extremes) if (time in start..end) {
                        out.add(ChartPt(time, value, brk && out.size == before, peak = true))
                    }
                }
            }
            if (out.size == before) out.add(ChartPt(sumT / n, mean, brk))
        }
        i = j
    }
    return out
}

private fun niceStep(raw: Double): Double {
    if (raw <= 0) return 1.0
    val exp = floor(kotlin.math.log10(raw))
    val base = Math.pow(10.0, exp)
    val f = raw / base
    val nice = when {
        f < 1.5 -> 1.0
        f < 3.5 -> 2.0
        f < 7.5 -> 5.0
        else -> 10.0
    }
    return nice * base
}
