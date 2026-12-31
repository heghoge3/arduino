package com.vabugeode.app.ui.lab

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.restartSeparator
import com.vabugeode.app.data.sameAltitudeSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.screens.Metric
import com.vabugeode.app.ui.screens.terrainRoute
import com.vabugeode.app.ui.screens.TerrainRoute
import com.vabugeode.app.ui.screens.ChartTracePosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.pow
import kotlin.math.round
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToLong

private val readingModes = mapOf(LabFeature.CHART_STORY to "События", LabFeature.CHART_COMPARE to "Сравнить",
    LabFeature.CHART_REST to "Привалы", LabFeature.CHART_POSITION to "Место",
    LabFeature.CHART_THRESHOLD to "Порог")

@Composable
internal fun LabModeRow(modes: Map<LabFeature, String>, enabled: List<LabFeature>, selected: LabFeature, change: (LabFeature) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(LocalLabRequest.current) {
        withFrameNanos { }
        scroll.scrollTo(if (selected == enabled.last() || enabled.indexOf(selected) >= 3) scroll.maxValue else 0)
    }
    Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        enabled.forEach { f -> LabChip(modes.getValue(f), f == selected) { change(f) } }
    }
}

@Composable
internal fun LabChartStory(track: List<TrackPoint>, selected: Metric, startPressure: Double?, onSelect: (Metric) -> Unit) {
    val enabled = LocalLab.current?.enabled ?: return
    val choices = readingModes.keys.filter { it in enabled }
    if (choices.isEmpty() || track.size < 2) return
    val request = LocalLabRequest.current
    var choice by remember(request) { mutableStateOf(request?.feature) }
    val mode = choice?.takeIf { it in choices } ?: choices.first()
    val trace = remember(track, selected, startPressure) {
        LabTrace(track, selected == Metric.ALTITUDE) { selected.value(it, startPressure) }
    }
    Panel(Modifier.testTag("story-" + mode.name), fill = Palette.Surface) {
        LabModeRow(readingModes, choices, mode) { choice = it }
        Spacer(Modifier.height(9.dp))
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Text(selected.title + "  ▾", Modifier.clickable { menu = true }.padding(vertical = 10.dp),
                    style = MaterialTheme.typography.titleMedium, color = selected.color)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Metric.entries.forEach { metric ->
                        DropdownMenuItem(text = { Text(metric.title, color = metric.color) },
                            onClick = { menu = false; onSelect(metric) })
                    }
                }
            }
            SmallNote("Весь поход")
        }
        Spacer(Modifier.height(8.dp))
        if (trace.link.none { it }) {
            SmallNote("Пока нет непрерывного участка с замерами.")
        } else key(selected, trace.t(0)) {
            when (mode) {
                LabFeature.CHART_COMPARE -> CompareWindows(trace, selected)
                LabFeature.CHART_REST -> RestWindows(trace, selected)
                LabFeature.CHART_POSITION -> SamplePlace(trace, selected)
                LabFeature.CHART_THRESHOLD -> Threshold(trace, selected)
                else -> StoryWindows(trace, selected, startPressure)
            }
        }
    }
}

@Composable internal fun SmallNote(text: String, color: Color = Palette.TextDim) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

private fun Metric.read(v: Double) = if (v.isFinite()) Fmt.num(v, digits) + " " + unit else "—"
private fun Metric.diff(v: Double) = Fmt.signed(v, digits) + " " + unit
private fun LabTrace.times(w: Window): String {
    val first = t(w.first)
    val last = t(w.last)
    val f: (Long) -> String = if (t(size-1) - t(0) >= 86400000L) Fmt::dateTime
        else if (last-first < 60_000L) Fmt::timeSec else { ms -> Fmt.time(ms) }
    return f(first) + " – " + f(last)
}

@Composable
internal fun TraceLine(trace: LabTrace, color: Color, selected: Window? = null, pinned: Window? = null,
                       cursor: Int? = null, threshold: Double? = null, onPoint: ((Int) -> Unit)? = null) {
    if (trace.size < 2) return
    val low = remember(trace) { trace.y.minOf { if (it.isFinite()) it else Double.POSITIVE_INFINITY } }
    val high = remember(trace) { trace.y.maxOf { if (it.isFinite()) it else Double.NEGATIVE_INFINITY } }
    if (!low.isFinite()) return
    val duration = (trace.t(trace.size-1) - trace.t(0)).coerceAtLeast(1)
    val action by rememberUpdatedState(onPoint)
    val current by rememberUpdatedState(trace)
    fun seek(px: Float, width: Int) {
        val x = current
        val ratio = (px.toDouble() / width.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        action?.invoke(x.nearest(x.t(0) + ((x.t(x.size-1) - x.t(0)) * ratio).roundToLong()))
    }
    val gesture = if (onPoint == null) Modifier else Modifier.testTag("lab-scrub")
        .pointerInput(Unit) { detectTapGestures { p -> seek(p.x, size.width) } }
        .pointerInput(Unit) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                seek(change.position.x, size.width)
            }
        }
    Canvas(Modifier.fillMaxWidth().height(86.dp).background(Palette.Bg, RoundedCornerShape(6.dp))
        .padding(horizontal = 3.dp, vertical = 7.dp).then(gesture)) {
        fun x(i: Int) = ((trace.t(i) - trace.t(0)).toDouble() / duration).toFloat().coerceIn(0f,1f) * size.width
        fun y(i: Int) = if (low == high) center.y else ((high-trace.y[i]) / (high-low)).toFloat() * size.height
        fun band(w: Window, ink: Color) {
            val left = x(w.first)
            val right = x(w.last)
            drawRect(ink.copy(alpha = .14f), Offset(left, 0f), Size((right-left).coerceAtLeast(0f), size.height))
            for (p in listOf(left, right)) drawLine(ink, Offset(p, 0f), Offset(p, size.height), 1.dp.toPx())
        }
        drawLine(Palette.Outline, Offset(0f, center.y), Offset(size.width, center.y))
        pinned?.let { band(it, Palette.Geo) }
        selected?.let { band(it, color) }
        val path = Path()
        for (i in 0 until trace.size) {
            if (!trace.link[i]) {
                if (i > 0) drawRect(Palette.TextFaint.copy(alpha=.12f), Offset(x(i-1),0f),
                    Size((x(i)-x(i-1)).coerceAtLeast(0f),size.height))
                if (trace.y[i].isFinite()) path.moveTo(x(i), y(i))
            } else path.lineTo(x(i), y(i))
        }
        drawPath(path, color, style = Stroke(width = 1.65.dp.toPx()))
        threshold?.let {
            val yy = if (low == high) center.y else ((high - it) / (high-low)).toFloat().coerceIn(0f,1f) * size.height
            drawRect(Palette.Geo.copy(alpha=.09f),Offset(0f,yy), Size(size.width,size.height-yy))
            drawLine(Palette.Geo, Offset(0f,yy), Offset(size.width,yy), 1.5.dp.toPx())
        }
        cursor?.let { i ->
            drawLine(Palette.Text, Offset(x(i),0f), Offset(x(i), size.height), 1.dp.toPx())
            if (trace.y[i].isFinite()) drawCircle(Palette.Text, 3.dp.toPx(), Offset(x(i), y(i)))
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        SmallNote(Fmt.time(trace.t(0)))
        if (remember(trace) { (1 until trace.size).any { !trace.link[it] } }) SmallNote("Есть разрывы", Palette.Warn)
        SmallNote(Fmt.time(trace.t(trace.size-1)))
    }
}

@Composable
private fun StoryWindows(trace: LabTrace, m: Metric, pressure: Double?) {
    val events = remember(trace) { trace.events() }
    if (events.isEmpty()) {
        TraceLine(trace, m.color)
        SmallNote("Пока нет заметных изменений за 10 минут непрерывной записи.")
        return
    }
    var direction by remember { mutableStateOf<Boolean?>(null) }
    val active = events.firstOrNull { (trace.delta(it) > 0) == direction } ?: events.first()
    var cursor by remember(active) { mutableIntStateOf(active.last) }
    TraceLine(trace, m.color, active, cursor = cursor.coerceIn(0, trace.size - 1)) { cursor = it }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        events.forEach { w ->
            val up = trace.delta(w) > 0
            LabChip((if (up) "Рост  " else "Спад  ") + m.diff(trace.delta(w)), w == active, m.color) {
                direction = up
                cursor = w.last
            }
        }
    }
    Text(trace.times(active) + "  ·  " + (trace.elapsed(active) / 1000).let { sec -> "${sec/60} мин" + if (sec%60 > 0) " ${sec%60} с" else "" },
        Modifier.padding(vertical = 5.dp), color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
    SmallNote(m.read(trace.y[active.first]) + "  →  " + m.read(trace.y[active.last]), m.color)
    HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Palette.Outline)
    val sample = trace.points[cursor.coerceIn(0, trace.size-1)]
    val info = listOf(m, Metric.TEMP, Metric.ALTITUDE, Metric.HUMIDITY).distinct().take(3)
    SmallNote("Замер в " + Fmt.timeSec(sample.tsUtcMs) + "  ·  коснись графика")
    Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        info.forEach { metric ->
            val v = if (sample.restartSeparator) Double.NaN else metric.value(sample, pressure)
            Text(metric.read(v), color = metric.color, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun CompareWindows(trace: LabTrace, m: Metric) {
    val start = trace.t(0)
    val end = trace.t(trace.size - 1)
    val duration = end - start
    if (duration <= 0L) { SmallNote("Нужны отметки времени."); return }
    // Store timestamps, not fractions. New live fixes must not move either range.
    var fixed by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var range by remember { mutableStateOf(start to start + duration / 3) }
    fun span(pair: Pair<Long, Long>) = Window(trace.nearest(pair.first), trace.nearest(pair.second))
    val b = span(range)
    val a = fixed?.let(::span)
    val aMean = remember(trace,a) { a?.let(trace::mean) }
    val bMean = remember(trace,b) { trace.mean(b) }
    TraceLine(trace, m.color, b, a)
    fun fraction(t: Long) = ((t - start).toFloat() / duration).coerceIn(0f,1f)
    RangeSlider(value = fraction(range.first)..fraction(range.second), onValueChange = {
        range = start + (duration * it.start).roundToLong() to start + (duration * it.endInclusive).roundToLong()
    }, modifier = Modifier.fillMaxWidth().testTag("compare-range"),
        colors = SliderDefaults.colors(thumbColor = m.color, activeTrackColor = m.color, inactiveTrackColor = Palette.Outline))
    if (a != null) MeanRow("А", a, trace, aMean, m, Palette.Geo)
    MeanRow(if (a == null) "А" else "Б", b, trace, bMean, m, m.color)
    val compatible = m != Metric.ALTITUDE || a == null ||
        trace.continuous(a) && trace.continuous(b) && trace.points[a.first].sameAltitudeSource(trace.points[b.first])
    if (!compatible) SmallNote("Для разности высот выбери участки с единым источником.", Palette.Warn)
    else if (aMean != null && bMean != null) {
        Text("Разница средних  " + m.diff(bMean.value - aMean.value), color = Palette.Text,
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 6.dp))
    }
    TextButton(onClick = {
        if (fixed == null) {
            fixed = trace.t(b.first) to trace.t(b.last)
            val width = trace.elapsed(b)
            range = if (trace.t(b.last) + width <= end) trace.t(b.last) to trace.t(b.last)+width
                else if (trace.t(b.first)-width >= start) trace.t(b.first)-width to trace.t(b.first) else end-width to end
        } else fixed = null
    }, enabled = fixed != null || bMean != null, modifier = Modifier.testTag("pin-range")) {
        Text(if (fixed == null) "Закрепить А и выбрать Б" else "Выбрать А заново", color = if (fixed != null || bMean != null) Palette.Geo else Palette.TextDim)
    }
    SmallNote("Среднее по времени. Пропуски исключены.")
}

@Composable
private fun MeanRow(label: String, w: Window, trace: LabTrace, mean: Mean?, m: Metric, ink: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SmallNote(label + "  " + trace.times(w), ink)
            if (mean != null && mean.ms != trace.elapsed(w)) SmallNote("В расчёте " + Fmt.activityDuration(mean.ms))
        }
        Text(mean?.let { m.read(it.value) } ?: "Нет данных", style = MaterialTheme.typography.titleSmall, color = ink)
    }
}

@Composable
private fun RestWindows(trace: LabTrace, m: Metric) {
    val rest = remember(trace) { trace.rest() }
    var stopTime by remember { mutableStateOf<Long?>(null) }
    val chosen = rest.stops.firstOrNull { trace.t(it.first) == stopTime } ?: rest.stops.firstOrNull()
    TraceLine(trace, m.color, chosen)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("В движении" to rest.moving, "На привале" to rest.stopped).forEach { (name, mean) ->
            Column(Modifier.weight(1f)) {
                SmallNote(name)
                Text(mean?.let { m.read(it.value) } ?: "—", color = m.color, style = MaterialTheme.typography.titleMedium)
                if (mean != null) SmallNote(Fmt.activityDuration(mean.ms))
            }
        }
    }
    if (chosen != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rest.stops.forEach { w ->
                LabChip(Fmt.time(trace.t(w.first)) + " · " + Fmt.activityDuration(trace.elapsed(w)), w == chosen) {
                    stopTime = trace.t(w.first)
                }
            }
        }
        SmallNote(trace.times(chosen) + "   " + m.read(trace.y[chosen.first]) + "  →  " + m.read(trace.y[chosen.last]), Palette.Text)
    }
    SmallNote(if (chosen == null) "Нет подтверждённых остановок от 2 минут."
        else "Средние по времени. Включены привалы от 2 минут.")
}

@Composable
private fun SamplePlace(trace: LabTrace, metric: Metric) {
    val result by produceState<Pair<LabTrace, TerrainRoute>?>(null, trace) {
        value = withContext(Dispatchers.Default) { trace to terrainRoute(trace.points, trace.t(0)) }
    }
    // Use one immutable snapshot for both charts, even while the next fix is processed.
    val (data, route) = result ?: run { SmallNote("Строим схему маршрута…"); return }
    var selected by remember { mutableStateOf<Long?>(null) }
    val initial = remember(data) {
        route.fixes.lastOrNull { data.y[data.nearest(it.time)].isFinite() }?.time ?: data.t(data.size - 1)
    }
    val cursor = data.nearest(selected ?: initial)
    val time = data.t(cursor)
    val fix = route.fixes.getOrNull(route.nearest(time))?.takeIf { it.time == time }
    TraceLine(data, metric.color, cursor = cursor) { selected = data.t(it) }
    val source = when {
        fix == null -> "Без позиции"
        fix.bySteps -> "По шагам"
        else -> "GPS"
    }
    Text(Fmt.timeSec(time) + "  ·  " + metric.read(data.y[cursor]) + "  ·  " + source,
        Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleSmall, color = Palette.Text)
    if (fix != null) {
        ChartTracePosition(route, fix) { selected = it }
        SmallNote("Коснись точки пути или замера на графике")
    } else {
        SmallNote("В это время координаты не записаны или ненадёжны.")
        if (route.fixes.isNotEmpty()) TextButton({ selected = initial }) { Text("К последней точке") }
    }
}

@Composable
private fun Threshold(trace: LabTrace, metric: Metric) {
    val lo = remember(trace) { trace.y.minOf { if (it.isFinite()) it else Double.POSITIVE_INFINITY } }
    val hi = remember(trace) { trace.y.maxOf { if (it.isFinite()) it else Double.NEGATIVE_INFINITY } }
    val factor = 10.0.pow(metric.digits)
    val minimum = kotlin.math.floor(lo * factor) / factor
    val maximum = kotlin.math.ceil(hi * factor) / factor
    var level by remember { mutableStateOf(round((hi + lo) * .5 * factor) / factor) }
    val current = level.coerceIn(minimum, maximum)
    val exposure = remember(trace,current) { trace.exposure(current) }
    TraceLine(trace, metric.color, threshold = current)
    Text("Порог  " + metric.read(current), color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
    if (maximum > minimum) {
        Slider(value = current.toFloat(), onValueChange = { level = round(it * factor) / factor },
            valueRange = minimum.toFloat()..maximum.toFloat(),
            modifier = Modifier.fillMaxWidth().testTag("threshold-slider"),
            colors = SliderDefaults.colors(thumbColor = Palette.Geo, activeTrackColor = Palette.Geo, inactiveTrackColor = Palette.Outline))
    }
    val total = exposure.below + exposure.atOrAbove
    val ratio = (exposure.below.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(5.dp).background(metric.color)) {
        Spacer(Modifier.fillMaxHeight().fillMaxWidth(ratio).background(Palette.Geo))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("Ниже" to exposure.below, "Порог и выше" to exposure.atOrAbove).forEach { (name, value) ->
            Column(Modifier.weight(1f)) {
                SmallNote(name, if (name == "Ниже") Palette.Geo else metric.color)
                Text(if (value == 0L) "0 с" else Fmt.activityDuration(value),
                    color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
    val coverage = total.toDouble() / (trace.t(trace.size-1)-trace.t(0)).coerceAtLeast(1)
    SmallNote("Оценка между замерами · охват " + Fmt.num(coverage.coerceIn(0.0,1.0)*100, 1) + " %")
}
