package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.chartInsight
import com.vabugeode.app.data.restartSeparator
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LocalLabRequest
import com.vabugeode.app.ui.lab.labOn
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette

private val Metric.shortName get() = when (this) {
    Metric.ALTITUDE -> "Высота"
    else -> title
}

private class PlotChannel(
    val metric: Metric, val points: TerrainSeries, track: List<TrackPoint>, breaks: List<Long>,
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
    fun label(value: Double?): String = if (value == null) "—" else Fmt.num(value, metric.digits) + " " + metric.unit
    fun scaleLabel(value: Double?) = value?.let { Fmt.num(it, metric.digits) } ?: "—"
}

private val periods = listOf(0, 15, 60, 180)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TerrainChart(
    track: List<TrackPoint>,
    sun: SunSchedule?,
    bands: List<ChartBand>,
    series: Map<Metric, TerrainSeries>,
    selected: Metric,
    startPressure: Double?,
    onSelect: (Metric) -> Unit,
    baseChart: @Composable () -> Unit,
) {
    val overlay = labOn(LabFeature.CHART_OVERLAY)
    val intervals = labOn(LabFeature.CHART_RANGE)
    val peaks = labOn(LabFeature.CHART_PEAKS)
    if (!overlay && !intervals && !peaks) {
        baseChart()
        return
    }

    val request = LocalLabRequest.current
    val first = track.first().tsUtcMs
    val end = track.last().tsUtcMs
    val candidates = if (end - first <= 15 * 60_000L) listOf(0, 1, 5) else periods
    val options = candidates.filter { it == 0 || it * 60_000L < end - first }
    var minutes by rememberSaveable(first) { mutableIntStateOf(0) }
    var frozenEnd by rememberSaveable(first) { mutableStateOf<Long?>(null) }
    var pin by rememberSaveable(first) { mutableStateOf<Long?>(null) }
    val firstComparison = if (selected == Metric.ALTITUDE) Metric.TEMP else Metric.ALTITUDE
    var extra by rememberSaveable { mutableStateOf<Metric?>(firstComparison) }
    val secondary = extra?.takeIf { overlay && it != selected }
    val span = minutes.takeIf { intervals && it in options } ?: 0
    val until = if (span == 0) end else frozenEnd?.coerceIn(first, end) ?: end
    val from = if (span == 0) first else maxOf(first, until - span * 60_000L)
    val window = remember(track, from, until) {
        if (from == first && until == end) track else track.filter { it.tsUtcMs in from..until }
    }
    val visibleBands = remember(bands, from, until) { bands.filter { it.startMs <= until && it.endMs >= from } }
    val breaks = remember(visibleBands) { visibleBands.filter { it.restart }.map { it.endMs }.sorted() }
    val separators = remember(window) { window.filter { it.restartSeparator }.mapTo(mutableSetOf()) { it.tsUtcMs } }
    fun channel(m: Metric): PlotChannel {
        val data = series.getValue(m).inWindow(from, until)
        val valid = if (separators.isEmpty()) data else data.filterNot { it.first in separators }
        return PlotChannel(m, valid, window, breaks)
    }
    val primary = remember(series, selected, window, breaks, from, until) { channel(selected) }
    val pair = remember(series, secondary, window, breaks, from, until) { secondary?.let(::channel) }

    fun move(time: Long?) {
        pin = time
        frozenEnd = if (time == null || span == 0) null else until
    }
    fun setInterval(value: Int) {
        val focus = pin
        val width = value * 60_000L
        minutes = value
        frozenEnd = if (focus == null || value == 0) null else (focus + width / 2).coerceIn(first + width, end)
    }
    fun page(direction: Int) {
        val width = span * 60_000L
        pin = null
        frozenEnd = (until + width * direction).coerceIn(first + width, end).takeIf { it < end }
    }
    fun selectMetric(metric: Metric) {
        if (metric == selected) return
        if (metric == secondary) extra = selected
        onSelect(metric)
    }
    var handled by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(request) {
        if (request == null || handled == request.serial) return@LaunchedEffect
        handled = request.serial
        when (request.feature) {
            LabFeature.CHART_RANGE -> {
                pin = null
                setInterval(options.getOrElse(1) { 0 })
            }
            LabFeature.CHART_OVERLAY -> extra = firstComparison
            LabFeature.CHART_PEAKS -> move(primary.high?.first)
            else -> Unit
        }
    }

    // Pinning the chart freezes a rolling interval, so live input cannot push out the selected point.
    val points = primary.points
    val at = pin?.let { chartPointAt(points, it, primary.starts) }
    val index = at?.let { target -> points.binarySearchBy(target.first) { it.first } }
        ?.takeIf { it >= 0 } ?: points.lastIndex
    val reading = points.getOrNull(index)

    Column(Modifier.fillMaxWidth().readingPanelSurface(selected.color).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MetricMenu(selected, Metric.entries.toList(), selected.color, Modifier.weight(1f)) { it?.let(::selectMetric) }
            if (overlay) {
                if (secondary != null) {
                    IconButton(onClick = { selectMetric(secondary) }, modifier = Modifier.width(44.dp).testTag("lab-terrain-swap")) {
                        Icon(Icons.Default.SwapHoriz, "Поменять показатели местами", tint = Palette.TextDim)
                    }
                }
                MetricMenu(secondary, Metric.entries.filterNot { it == selected } + listOf(null),
                    secondary?.color ?: Palette.TextDim, Modifier.weight(1f), comparison = true) { extra = it }
            }
        }
        if (intervals && options.size > 1) {
            TerrainChoice(options.map { when (it) {
                0 -> "Весь"
                1, 5, 15 -> "$it мин"
                else -> "${it / 60} ч"
            } }, options.indexOf(span), accent = selected.color, tag = "period") { setInterval(options[it]) }
        }
        if (span > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.testTag("lab-terrain-prev-window"), enabled = from > first, onClick = { page(-1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий интервал")
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val day = if (end - first >= 86_400_000L) Fmt.dayMonth(from) + " · " else ""
                    HeaderLabel(day + Fmt.time(from) + " — " + Fmt.time(until), MaterialTheme.typography.labelLarge, Palette.TextDim)
                }
                IconButton(modifier = Modifier.testTag("lab-terrain-next-window"), enabled = until < end, onClick = { page(1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий интервал")
                }
            }
        }
        if (reading == null) {
            Text("Нет замеров за этот период", color = Palette.TextDim, modifier = Modifier.padding(vertical = 12.dp))
            if (span != 0) TextButton(onClick = { setInterval(0) }) { Text("Показать весь поход") }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelValue(primary, reading.first, Modifier.weight(1f))
            if (pair != null) {
                Spacer(Modifier.width(6.dp))
                ChannelValue(pair, reading.first, Modifier.weight(1f))
            } else if (!peaks) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text("Мин. " + primary.label(primary.low?.second), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    Text("Макс. " + primary.label(primary.high?.second), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
            }
        }
        if (pair != null && until > from && primary.points.size > 1) {
            DualPlot(primary, pair, reading.first, from, until, sun, visibleBands) { time ->
                chartPointAt(points, time, primary.starts)?.let { move(it.first) }
            }
        } else {
            // Keep the original pinch zoom, detailed time axis and light shading for one channel.
            LineChart(
                series = listOf(ChartSeries(points, selected.color, selected.title.lowercase())),
                modifier = Modifier.fillMaxWidth().height(242.dp),
                readingTimeMs = reading.first,
                cursorTime = { at?.first },
                onTimeTap = { time ->
                    chartPointAt(points, time, primary.starts)?.let { move(it.first.takeUnless { t -> t == pin }) }
                },
                unit = selected.unit, digits = selected.digits,
                sun = sun, bands = visibleBands, timeBounds = from..until, sampleBreaks = primary.starts,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = index > 0, onClick = { move(points[index - 1].first) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий замер")
            }
            val live = pin == null && frozenEnd == null
            TextButton(onClick = { move(null) }, enabled = !live,
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val label = if (until - from >= 86_400_000L) Fmt.dayMonth(reading.first) + " · " else ""
                    Text(label + Fmt.timeSec(reading.first), color = Palette.Text, style = MaterialTheme.typography.labelLarge)
                    Text(if (live) "Последний замер" else "К последнему", color = if (live) Palette.TextFaint else Palette.Geo,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            IconButton(enabled = index in 0 until points.lastIndex, onClick = { move(points[index + 1].first) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий замер")
            }
        }
        if (peaks) {
            PeakButtons(primary, pin, ::move)
        }
        val notes = buildList {
            if (pair != null) add("Разные шкалы")
            if (selected == Metric.ALTITUDE || secondary == Metric.ALTITUDE) add("Высота от старта")
            if (selected == Metric.BATTERY || secondary == Metric.BATTERY) add("Заряд сглажен")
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
        val insight = remember(selected, window, startPressure) {
            if (selected == Metric.BATTERY) null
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
        Row(Modifier.fillMaxWidth().testTag(if (comparison) "lab-terrain-secondary" else "lab-terrain-primary").clip(RoundedCornerShape(6.dp))
            .clickable(onClickLabel = if (comparison) "Сравнить с другим показателем" else "Основной показатель") { open = true }
            .heightIn(min = 45.dp), verticalAlignment = Alignment.CenterVertically) {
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
private fun ChannelValue(channel: PlotChannel, time: Long, modifier: Modifier) {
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
private fun PeakButtons(channel: PlotChannel, pin: Long?, move: (Long?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Мин." to channel.low, "Макс." to channel.high).forEach { (title, point) ->
            if (point != null) {
                val hot = point.first == pin
                val m = channel.metric
                Column(Modifier.weight(1f).testTag(if (title == "Мин.") "lab-terrain-min" else "lab-terrain-max").clip(RoundedCornerShape(6.dp))
                    .background(if (hot) m.color.copy(.12f) else Palette.SurfaceHigh)
                    .clickable(onClickLabel = "Перейти к замеру") { move(point.first) }
                    .heightIn(min = 50.dp).padding(horizontal = 7.dp, vertical = 5.dp)) {
                    HeaderLabel("$title " + channel.label(point.second), MaterialTheme.typography.labelLarge, m.color)
                    Text(Fmt.timeSec(point.first), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
            }
        }
    }
}

@Composable
private fun DualPlot(
    left: PlotChannel, right: PlotChannel, cursor: Long,
    from: Long, until: Long, sun: SunSchedule?, bands: List<ChartBand>, select: (Long) -> Unit,
) {
    val channels = remember(left, right) { listOf(left, right) }
    val span = (until - from).coerceAtLeast(1L)
    val ratio = (cursor - from).toFloat() / span
    fun seek(fraction: Float) = select(from + (fraction.coerceIn(0f, 1f).toDouble() * span).toLong())
    Column(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        ScaleRow(left, right, top = true)
        Box(
            Modifier.fillMaxWidth().height(166.dp).testTag("lab-terrain-dual").clip(RoundedCornerShape(4.dp)).background(Palette.SurfaceHigh)
                .scrubTerrain { p, s -> seek(p.x / s.width.coerceAtLeast(1)) }
                .semantics {
                    contentDescription = "Сравнение ${left.metric.title.lowercase()} и ${right.metric.title.lowercase()}"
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
            if (span >= 86_400_000L) times.map { Fmt.dayMonth(it) }
            else times.map { if (span < 120_000L) Fmt.timeSec(it) else Fmt.time(it) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            timeLabels.forEach { value -> Text(value, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim) }
        }
    }
}

@Composable
private fun ScaleRow(left: PlotChannel, right: PlotChannel, top: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (c in listOf(left, right)) {
            val value = if (top) c.high else c.low
            Text(c.scaleLabel(value?.second), style = MaterialTheme.typography.labelMedium, color = c.metric.color)
        }
    }
}
