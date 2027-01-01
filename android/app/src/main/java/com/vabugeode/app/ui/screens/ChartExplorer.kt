package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.PACE_MINUTES
import com.vabugeode.app.data.PaceTrace
import com.vabugeode.app.data.chartInsight
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

private val Metric.shortName get() = when (this) {
    Metric.ALTITUDE -> "Высота"
    else -> title
}

private class PlotChannel(
    val metric: Metric, val points: ChartSamples, track: List<TrackPoint>, breaks: List<Long>,
) {
    val low = points.minByOrNull { it.second }
    val high = points.maxByOrNull { it.second }
    val normalized = points.relativeScale()
    val vertices = plotVertices(track, normalized, breaks, metric == Metric.ALTITUDE)
    val starts = vertices.mapNotNull { if (it.move) it.time else null }
    fun baseline(time: Long): Pair<Long, Double>? {
        val i = starts.binarySearch(time).let { if (it >= 0) it else -it - 2 }
        val start = starts.getOrNull(i) ?: return null
        return start to (points.exactAt(start) ?: return null)
    }
    fun label(value: Double?): String = if (value == null) "—" else metric.reading(value) + " " + metric.unit
    fun scaleLabel(value: Double?) = metric.reading(value)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartExplorer(
    track: List<TrackPoint>,
    start: Long?,
    sun: SunSchedule?,
    bands: List<ChartBand>,
    series: Map<Metric, ChartSamples>,
    pace: PaceTrace,
    selected: Metric,
    startPressure: Double?,
    onSelect: (Metric) -> Unit,
) {
    val first = track.first().tsUtcMs
    val end = track.last().tsUtcMs
    val hike = start ?: first
    var minutes by rememberSaveable(hike) { mutableIntStateOf(0) }
    var frozenEnd by rememberSaveable(hike) { mutableStateOf<Long?>(null) }
    var pin by rememberSaveable(hike) { mutableStateOf<Long?>(null) }
    var showRoute by rememberSaveable { mutableStateOf(false) }
    var extra by rememberSaveable { mutableStateOf<Metric?>(null) }
    val secondary = extra?.takeUnless { it == selected }
    val options = chartIntervals(end - first, minutes)
    val span = minutes.takeIf { it in options } ?: 0
    val width = span * 60_000L
    val until = if (span == 0) end else frozenEnd?.coerceIn(first + width, end) ?: end
    val from = if (span == 0) first else until - width
    val charts = rememberSaveableStateHolder()
    val window = remember(track, from, until) {
        if (from == first && until == end) track else track.filter { it.tsUtcMs in from..until }
    }
    val visibleBands = remember(bands, from, until) { bands.filter { it.startMs <= until && it.endMs >= from } }
    val breaks = remember(visibleBands) { visibleBands.filter { it.restart }.map { it.endMs }.sorted() }

    fun channel(m: Metric) = PlotChannel(m, series.getValue(m).inWindow(from, until), window, breaks)
    val primary = remember(series, selected, window, breaks, from, until) { channel(selected) }
    val pair = remember(series, secondary, window, breaks, from, until) { secondary?.let(::channel) }

    fun move(time: Long?) {
        pin = time
        frozenEnd = if (time == null || span == 0) null else until
    }
    fun setInterval(value: Int) {
        val focus = pin
        val duration = value * 60_000L
        minutes = value
        frozenEnd = if (focus == null || value == 0) null else (focus + duration / 2).coerceIn(first + duration, end)
    }
    fun page(direction: Int) {
        pin = null
        frozenEnd = (until + width * direction).coerceIn(first + width, end).takeIf { it < end }
    }
    fun selectMetric(metric: Metric) {
        if (metric == selected) return
        if (metric == secondary) extra = selected
        onSelect(metric)
    }

    // A pin belongs to an exact sample, including after switching sensors. If that
    // sensor missed the measurement, neither the value nor the location moves.
    val points = primary.points
    val at = pin?.takeIf { it in from..until && window.binarySearchBy(it) { p -> p.tsUtcMs } >= 0 }
    val time = at ?: listOfNotNull(points.lastOrNull()?.first, pair?.points?.lastOrNull()?.first).maxOrNull()
    val index = if (time == null) -1 else points.binarySearchBy(time) { it.first }
    val prev = if (index >= 0) index - 1 else -index - 2
    val next = if (index >= 0) index + 1 else -index - 1

    Column(Modifier.fillMaxWidth().readingPanelSurface(selected.color).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MetricMenu(selected, Metric.entries.toList(), selected.color, Modifier.weight(1f)) { it?.let(::selectMetric) }
            if (secondary != null) {
                IconButton(onClick = { selectMetric(secondary) }, modifier = Modifier.width(44.dp).testTag("chart-swap")) {
                    Icon(Icons.Default.SwapHoriz, "Поменять показатели местами", tint = Palette.TextDim)
                }
            } else Spacer(Modifier.width(10.dp))
            MetricMenu(secondary, Metric.entries.filterNot { it == selected } + listOf(null),
                secondary?.color ?: Palette.TextDim, Modifier.weight(1f), comparison = true) { extra = it }
        }
        if (options.size > 1) {
            PeriodSelector(options.map { when (it) {
                0 -> "Весь"
                1, 5, 15 -> "$it мин"
                else -> "${it / 60} ч"
            } }, options.indexOf(span), accent = selected.color) { setInterval(options[it]) }
        }
        if (span > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.testTag("chart-prev-window"), enabled = from > first, onClick = { page(-1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий интервал")
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val day = if (end - first >= 86_400_000L) Fmt.dayMonth(from) + " · " else ""
                    HeaderLabel(day + Fmt.time(from) + " — " + Fmt.time(until), MaterialTheme.typography.labelLarge, Palette.TextDim)
                }
                IconButton(modifier = Modifier.testTag("chart-next-window"), enabled = until < end, onClick = { page(1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий интервал")
                }
            }
        }

        if (time == null || points.isEmpty() && pair?.points.isNullOrEmpty()) {
            val message = when {
                selected != Metric.PACE -> "Нет замеров за этот период"
                span != 0 -> "За этот период нет замеров темпа"
                else -> "Для расчёта темпа нужно пройти хотя бы 15 м и двигаться не меньше 30 с подряд."
            }
            Text(message, color = Palette.TextDim, modifier = Modifier.padding(vertical = 12.dp))
            if (span != 0) TextButton(onClick = { move(null); setInterval(0) }) { Text("Показать весь поход") }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelValue(primary, time, pace, Modifier.weight(1f))
            if (pair != null) {
                Spacer(Modifier.width(6.dp))
                ChannelValue(pair, time, pace, Modifier.weight(1f))
            } else {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(if (span == 0) "За поход" else "За интервал", style = MaterialTheme.typography.labelSmall, color = Palette.Text)
                    HeaderLabel(if (selected == Metric.PACE) "Быстрее " + primary.scaleLabel(primary.low?.second)
                        else "Мин. " + primary.label(primary.low?.second), MaterialTheme.typography.labelMedium, Palette.TextDim)
                    HeaderLabel(if (selected == Metric.PACE) "Медленнее " + primary.scaleLabel(primary.high?.second)
                        else "Макс. " + primary.label(primary.high?.second), MaterialTheme.typography.labelMedium, Palette.TextDim)
                }
            }
        }
        if ((pair != null || showRoute) && until > from) {
            SensorPlot(primary, pair, time, from, until, sun, visibleBands) { target ->
                val sample = chartPointAt(points, target, primary.starts)
                    ?: pair?.let { chartPointAt(it.points, target, it.starts) }
                if (sample != null) move(sample.first)
            }
        } else {
            // Keep pinch zoom and each sensor's saved viewport in the single-sensor view.
            charts.SaveableStateProvider(selected.name) {
                LineChart(
                    series = listOf(ChartSeries(points, selected.color, selected.title.lowercase())),
                    modifier = Modifier.fillMaxWidth().height(242.dp),
                    readingTimeMs = time,
                    cursorTime = { at },
                    onTimeTap = { target ->
                        chartPointAt(points, target, primary.starts)?.let { move(it.first.takeUnless { t -> t == pin }) }
                    },
                    unit = selected.unit, digits = selected.digits,
                    paceScale = selected == Metric.PACE,
                    sun = sun, bands = visibleBands, timeBounds = from..until, sampleBreaks = primary.starts,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = prev in points.indices, onClick = { move(points[prev].first) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий замер")
            }
            val live = pin == null && frozenEnd == null
            TextButton(onClick = { move(null) }, enabled = !live,
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val label = if (end - first >= 86_400_000L) Fmt.dayMonth(time) + " · " else ""
                    Text(label + Fmt.timeSec(time), color = Palette.Text, style = MaterialTheme.typography.labelLarge)
                    Text(if (live) "Последний замер" else "К последнему", color = if (live) Palette.TextFaint else Palette.Geo,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            IconButton(enabled = next in points.indices, onClick = { move(points[next].first) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий замер")
            }
        }

        PanelDisclosure("Где это было", showRoute, { showRoute = !showRoute })
        if (showRoute) ChartPosition(track, from, until, time, ::move)
        val notes = buildList {
            if (selected == Metric.PACE || secondary == Metric.PACE) add("Темп за $PACE_MINUTES мин · Выше — медленнее")
            if (pair != null) add("Разные шкалы")
            if (secondary == Metric.ALTITUDE) add("Высота от старта")
            if (secondary == Metric.BATTERY) add("Заряд сглажен")
            if (pair != null && pair.points.isEmpty()) add("Нет замеров второго датчика")
        }
        if (notes.isNotEmpty()) Text(notes.joinToString(" · "), modifier = Modifier.padding(vertical = 5.dp),
            color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
        if (visibleBands.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (band in visibleBands.distinctBy { it.label }) {
                    Text("▮ " + band.label, style = MaterialTheme.typography.labelMedium, color = band.color)
                }
            }
        }
        if (selected == Metric.ALTITUDE) {
            val corrected = remember(window) { window.any { it.relativeAltitudeM != null } }
            Text(
                if (corrected) "Высота от старта по барометру с поправкой по GPS и на стоянках."
                else "Высота от старта по давлению. Погода может сдвигать показания.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
            )
        }
        val insight = remember(selected, window, startPressure) {
            if (selected == Metric.PACE) null
            else if (selected == Metric.BATTERY) "Колебания оценки заряда сглажены."
            else chartInsight(selected.name, window) { Metric.ALTITUDE.value(it, startPressure) }
        }
        if (insight != null) {
            Text(insight, modifier = Modifier.padding(vertical = 5.dp), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MetricMenu(
    metric: Metric?, options: List<Metric?>, color: Color, modifier: Modifier,
    comparison: Boolean = false, change: (Metric?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().testTag(if (comparison) "chart-secondary" else "chart-primary").clip(RoundedCornerShape(6.dp))
            .clickable(onClickLabel = if (comparison) "Сравнить с другим показателем" else "Основной показатель") { open = true }
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            HeaderLabel(metric?.shortName ?: "Сравнить", MaterialTheme.typography.titleSmall, color, Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, null, tint = color, modifier = Modifier.size(19.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = {
                    Text(option?.title ?: "Без сравнения", color = option?.color ?: Palette.TextDim)
                }, onClick = { open = false; change(option) })
            }
        }
    }
}

@Composable
private fun ChannelValue(channel: PlotChannel, time: Long, pace: PaceTrace, modifier: Modifier) {
    val value = channel.points.exactAt(time)
    val m = channel.metric
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeaderLabel(channel.scaleLabel(value), MaterialTheme.typography.displayLarge.copy(
                fontFamily = Fonts.Pixel, fontSize = 39.sp, lineHeight = 41.sp,
            ), m.color, Modifier.weight(1f, fill = false))
            Text(m.unit, color = Palette.TextDim, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 4.dp, top = 7.dp))
        }
        val origin = channel.baseline(time)
        val subtitle = when {
            value == null || origin == null -> "Нет замера"
            m == Metric.PACE -> pace.changeAt(time) ?: "Темп движения"
            time == origin.first -> "Начало серии"
            else -> {
                val unit = if (m.unit == "%") "п.п." else m.unit
                val delta = Fmt.signed(value - origin.second, m.digits)
                "Δ $delta $unit с " + Fmt.time(origin.first)
            }
        }
        HeaderLabel(subtitle, MaterialTheme.typography.labelMedium, Palette.TextDim)
    }
}

@Composable
private fun SensorPlot(
    left: PlotChannel, right: PlotChannel?, cursor: Long,
    from: Long, until: Long, sun: SunSchedule?, bands: List<ChartBand>, select: (Long) -> Unit,
) {
    val channels = remember(left, right) { listOfNotNull(left, right) }
    val span = (until - from).coerceAtLeast(1L)
    val ratio = (cursor - from).toFloat() / span
    fun seek(fraction: Float) = select(from + (fraction.coerceIn(0f, 1f).toDouble() * span).toLong())
    Column(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        ScaleRow(left, right, top = true)
        Box(
            Modifier.fillMaxWidth().height(166.dp).testTag("chart-cursor").clip(RoundedCornerShape(4.dp)).background(Palette.SurfaceHigh)
                .scrubSensorPlot { p, s -> seek(p.x / s.width.coerceAtLeast(1)) }
                .semantics {
                    contentDescription = if (right == null) left.metric.title else "Сравнение ${left.metric.title.lowercase()} и ${right.metric.title.lowercase()}"
                    progressBarRangeInfo = ProgressBarRangeInfo(ratio.coerceIn(0f, 1f), 0f..1f)
                    setProgress { f -> seek(f); true }
                },
        ) {
            val night = remember(sun, from, until) { sun?.nights(from, until).orEmpty() }
            val events = remember(sun, from, until) { chartSunMarkers(sun, from, until) }
            val curves = remember(channels) { channels.map { it.vertices } }
            Spacer(Modifier.matchParentSize().drawWithCache {
                fun x(time: Long) = (time - from).toFloat() / span * size.width
                val lines = curves.map { curve ->
                    Path().apply {
                        for (node in curve) {
                            val xx = x(node.time)
                            val yy = size.height * (.935f - .87f * node.value)
                            if (node.move) moveTo(xx, yy) else lineTo(xx, yy)
                        }
                    }
                }
                val glow = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val trace = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val sunDash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx()))
                onDrawBehind {
                    for ((a, b) in night) {
                        drawRect(Palette.Bg.copy(.6f), topLeft = Offset(x(a), 0f), size = Size(x(b) - x(a), size.height))
                    }
                    for (n in 1..7) {
                        val xx = size.width * n / 8
                        drawLine(Palette.TextDim.copy(.12f), Offset(xx, 0f), Offset(xx, size.height))
                    }
                    for (n in 1..3) {
                        val yy = size.height * n / 4
                        drawLine(Palette.TextDim.copy(.15f), Offset(0f, yy), Offset(size.width, yy))
                    }
                    for (band in bands) {
                        val a = x(band.startMs.coerceAtLeast(from))
                        val b = x(band.endMs.coerceAtMost(until))
                        drawRect(band.color.copy(if (band.restart) .27f else .14f), topLeft = Offset(a, 0f),
                            size = Size((b - a).coerceAtLeast(1.dp.toPx()), size.height))
                        drawLine(band.color, Offset(a, size.height), Offset(b, size.height), 4.dp.toPx())
                    }
                    for (event in events) {
                        val xx = x(event.timeMs)
                        val ink = if (event.kind == SunSchedule.Kind.SUNRISE) Palette.Sunrise else Palette.Sunset
                        drawLine(ink.copy(.75f), Offset(xx, 0f), Offset(xx, size.height), pathEffect = sunDash)
                        drawCircle(ink, 3.dp.toPx(), Offset(xx, 5.dp.toPx()))
                    }
                    for (index in channels.indices.reversed()) {
                        val ink = channels[index].metric.color
                        drawPath(lines[index], ink.copy(.12f), style = glow)
                        drawPath(lines[index], ink, style = trace)
                        val curve = curves[index]
                        // A single valid sample between gaps has no stroke of its own.
                        curve.forEachIndexed { i, node ->
                            if (node.move && curve.getOrNull(i + 1)?.move != false) {
                                drawCircle(ink, 2.dp.toPx(), Offset(x(node.time), size.height * (.935f - .87f * node.value)))
                            }
                        }
                    }
                }
            })
            Canvas(Modifier.matchParentSize()) {
                val x = size.width * ratio
                drawLine(Palette.Text, Offset(x, 0f), Offset(x, size.height), 1.2.dp.toPx())
                for (channel in channels) {
                    val y = channel.normalized.exactAt(cursor)?.toFloat() ?: continue
                    val point = Offset(x, size.height * (.935f - .87f * y))
                    drawCircle(Palette.Bg, 6.dp.toPx(), point)
                    drawCircle(channel.metric.color, 4.dp.toPx(), point)
                }
            }
        }
        ScaleRow(left, right, top = false)
        val timeLabels = remember(from, until) {
            val times = listOf(from, from + span / 2, until)
            when {
                span >= 2 * 86_400_000L -> times.map { Fmt.dayMonth(it) }
                span >= 86_400_000L -> times.map { Fmt.dayMonth(it) + " " + Fmt.time(it) }
                span < 120_000L -> times.map { Fmt.timeSec(it) }
                else -> times.map { Fmt.time(it) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            timeLabels.forEach { value -> HeaderLabel(value, MaterialTheme.typography.labelMedium, Palette.TextDim,
                Modifier.weight(1f, fill = false)) }
        }
    }
}

@Composable
private fun ScaleRow(left: PlotChannel, right: PlotChannel?, top: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (c in listOfNotNull(left, right)) {
            val value = if (top) c.high else c.low
            Text(c.scaleLabel(value?.second), style = MaterialTheme.typography.labelMedium, color = c.metric.color)
        }
    }
}

@Composable
private fun PeriodSelector(
    options: List<String>,
    active: Int,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Geo,
    select: (Int) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, text ->
            val selected = index == active
            Box(Modifier.weight(1f).testTag("chart-period-$index").clip(RoundedCornerShape(6.dp))
                .selectable(selected, role = Role.Tab) { select(index) }
                .heightIn(min = 48.dp).padding(vertical = 5.dp)
                .background(if (selected) accent.copy(alpha = .14f) else Palette.SurfaceHigh, RoundedCornerShape(5.dp))
                .heightIn(min = 36.dp).padding(2.dp), contentAlignment = Alignment.Center) {
                Text(text, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    color = if (selected) accent else Palette.TextDim)
            }
        }
    }
}

/** Ignore vertical scrolling. Resolve against the latest snapshot during live recording. */
@Composable
private fun Modifier.scrubSensorPlot(onPick: (Offset, IntSize) -> Unit): Modifier {
    val pick by rememberUpdatedState(onPick)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var moving = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull() ?: break
                if (change.isConsumed) break
                val delta = change.position - down.position
                if (!moving && delta.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(delta.y) > abs(delta.x)) break
                    moving = true
                }
                if (moving || !change.pressed) {
                    pick(change.position, size)
                    change.consume()
                }
                if (!change.pressed) break
            }
        }
    }
}
