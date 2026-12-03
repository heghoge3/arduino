package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.AltitudeReview
import com.vabugeode.app.data.HikeActivity
import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.METERS_PER_KILOMETER
import com.vabugeode.app.data.ReplayPoint
import com.vabugeode.app.data.hikeReplay
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.data.longitudeDelta
import com.vabugeode.app.data.mercatorY
import com.vabugeode.app.data.reviewHike
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ChartBand
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.chartBands
import com.vabugeode.app.ui.components.chartTimeTicks
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.components.drawPixelTrace
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class CompletedReview(val review: HikeReview, val route: HikeReplay, val sun: SunSchedule?)

@Composable
internal fun CompletedHikeReview(hike: HikeSummary, data: Pair<List<TrackPoint>, List<Mark>>?, strideMeters: Double) {
    val end = (hike.completedAtMs ?: hike.endMs).coerceAtLeast(hike.startMs)
    val track = data?.first
    val completed by produceState<CompletedReview?>(null, hike.startMs, end, track, strideMeters) {
        value = withContext(Dispatchers.Default) {
            track?.let {
                val review = reviewHike(track, hike.startMs, end, strideMeters)
                val sun = track.firstOrNull { it.isRoutePoint() }?.let { point ->
                    SunSchedule.compute(hike.startMs, end, point.lat, point.lon)
                }
                CompletedReview(review, hikeReplay(track, review.stops, strideMeters), sun)
            }
        }
    }
    val result = completed
    ReviewGlass(hike, end, result?.review?.activity)
    if (result == null || data == null) {
        Text("Загружаем замеры…", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        return
    }
    val review = result.review
    PaceHistory(review)
    ReviewMap(data.first, data.second, review, result.route)

    val bands = remember(data.first, review.stops) {
        chartBands(data.first).filter { it.label != "привал" } +
            review.stops.map { ChartBand(it.startMs, it.endMs, "стоянка", Palette.Good) }
    }
    if (data.first.size >= 2) {
        val altitude = review.altitude
        val altitudeSeries = remember(altitude.samples) { listOf(ChartSeries(altitude.samples, Palette.Altitude, "высота")) }
        val hikeCharts = buildList {
            if (review.recordedHours.isNotEmpty()) add(HikeChart(
                id = "speed", title = "Скорость", value = Fmt.num(review.activity.speedKmh), unit = "км/ч", color = Palette.Geo,
                preview = { HourlySpeedChart(review, it, showAxes = false) },
                detail = {
                    Panel(accent = Palette.Geo, title = "Скорость по часам", titleRight = "км/ч", padding = PaddingValues(10.dp)) {
                        HourlySpeedChart(review, Modifier.fillMaxWidth().height(156.dp), showAxes = true)
                    }
                },
            ))
            add(HikeChart(
                id = "altitude", title = "Высота", value = Fmt.num(altitude.samples.lastOrNull()?.second ?: Double.NaN, 0),
                unit = "м", color = Palette.Altitude,
                preview = { LineChart(altitudeSeries, it, sun = result.sun, showAxes = false, interactive = false, bands = bands) },
                detail = { AltitudePanel(altitude, result.sun, bands) },
            ))
        }
        ChartsBody(data.first, hike.startMs, result.sun, "Закат и температура", includeAltitude = false, hikeCharts = hikeCharts)
    } else {
        AltitudePanel(review.altitude, result.sun, bands)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewGlass(hike: HikeSummary, endMs: Long, activity: HikeActivity?) {
    val elapsed = endMs - hike.startMs
    val days = elapsed / 86_400_000L
    val (hours, minutes) = Fmt.hikeClock(elapsed % 86_400_000L).split(":")
    val distance = reviewReading(Fmt.num(hike.km) to "км")
    val duration = if (days > 0) reviewReading("$days" to "д", hours.trimStart('0').ifEmpty { "0" } to "ч", minutes to "мин")
    else reviewReading(hours.trimStart('0').ifEmpty { "0" } to "ч", minutes to "мин")
    Column(Modifier.fillMaxWidth().testTag("review-glass").recessedDisplay().padding(horizontal = 18.dp, vertical = 16.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = 18.dp
            val measurer = rememberTextMeasurer()
            val style = MaterialTheme.typography.bodyLarge.copy(fontFamily = Fonts.Pixel, fontSize = 58.sp, letterSpacing = 0.sp)
            val available = with(LocalDensity.current) { ((maxWidth - gap) / 2).toPx() }
            val widest = maxOf(
                measurer.measure(distance, style, maxLines = 1, softWrap = false).size.width,
                measurer.measure(duration, style, maxLines = 1, softWrap = false).size.width,
            )
            val fitted = style.copy(fontSize = style.fontSize * ((available - 1f) / widest).coerceIn(0.01f, 1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                SectionLabel("Расстояние", Modifier.weight(1f))
                SectionLabel("Длительность", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Text(distance, Modifier.weight(1f).alignByBaseline(), color = Palette.Geo, style = fitted, maxLines = 1, softWrap = false)
                Text(duration, Modifier.weight(1f).alignByBaseline(), color = Palette.Geo, style = fitted, maxLines = 1, softWrap = false)
            }
            Box(Modifier.align(Alignment.Center).width(1.dp).height(57.dp).background(Palette.Geo.copy(alpha = 0.23f)))
        }
        if (activity != null && activity.knownMs > 0) {
            HorizontalDivider(Modifier.padding(top = 5.dp, bottom = 9.dp), color = Palette.Geo.copy(alpha = 0.23f))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ReviewLegend("В движении ${Fmt.duration(activity.movingMs).removeSuffix(" 00 мин")}", Palette.Geo)
                ReviewLegend("Стоянки ${Fmt.duration(activity.stoppedMs).removeSuffix(" 00 мин")}", Palette.Warn)
            }
            ActivitySummary(activity, elapsed)
        } else if (activity != null && elapsed > 0) {
            Text(
                "Без замеров · ${Fmt.duration(elapsed)}", Modifier.padding(top = 5.dp),
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        }
    }
}

private fun reviewReading(vararg parts: Pair<String, String>) = buildAnnotatedString {
    parts.forEachIndexed { index, (value, unit) ->
        if (index > 0) withStyle(SpanStyle(fontSize = 0.32.em)) { append(' ') }
        append(value)
        withStyle(SpanStyle(fontFamily = Fonts.Mono, fontSize = 0.30.em)) { append(" $unit") }
    }
}

@Composable
private fun HourlySpeedChart(review: HikeReview, modifier: Modifier, showAxes: Boolean) {
    val step = (ceil(review.fastestHourKmh / 2) / 2).coerceAtLeast(0.5)
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, letterSpacing = 0.sp)
    val zone = ZoneId.systemDefault()
    val ticks = remember(review.startMs, review.endMs, zone) { chartTimeTicks(review.startMs, review.endMs, zone) }
    val multiDay = review.durationMs >= 86_400_000L
    val start = if (multiDay) Fmt.dayMonth(review.startMs) else Fmt.time(review.startMs)
    val end = if (multiDay) Fmt.dayMonth(review.endMs) else Fmt.time(review.endMs)
    Canvas(modifier.then(if (showAxes) Modifier.semantics { contentDescription = "График скорости по часам" } else Modifier)) {
        val speeds = if (showAxes) (0..4).map { division ->
            val speed = step * division
            measurer.measure(Fmt.num(speed, if (speed % 1 == 0.0) 0 else 1), labels)
        } else emptyList()
        val startLabel = if (showAxes) measurer.measure(start, labels) else null
        val endLabel = if (showAxes) measurer.measure(end, labels) else null
        val top = if (showAxes) speeds.last().size.height / 2f + 2.dp.toPx() else 2.dp.toPx()
        val bottom = size.height - (startLabel?.let { it.size.height + 7.dp.toPx() } ?: 2.dp.toPx())
        val left = if (showAxes) speeds.maxOf { it.size.width } + 8.dp.toPx() else 2.dp.toPx()
        val right = size.width - 2.dp.toPx()
        if (bottom <= top || right <= left) return@Canvas
        val grid = Palette.Geo.copy(alpha = 0.15f)
        fun x(time: Long) = left + (right - left) * ((time - review.startMs).toDouble() / review.durationMs).toFloat()
        fun y(speed: Double) = bottom - (bottom - top) * (speed / (step * 4)).toFloat()
        drawRect(Palette.SurfaceHigh, Offset(left, top), Size(right - left, bottom - top))
        for (division in 0..4) {
            val yy = y(step * division)
            drawLine(if (division == 0) Palette.Outline else grid, Offset(left, yy), Offset(right, yy))
            speeds.getOrNull(division)?.let { label ->
                drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
            }
        }
        val labelY = bottom + 6.dp.toPx()
        val endLabelX = right - (endLabel?.size?.width ?: 0)
        val startLabelRight = left + (startLabel?.size?.width ?: 0)
        startLabel?.let { drawText(it, topLeft = Offset(left, labelY)) }
        if (endLabel != null && endLabelX >= startLabelRight) drawText(endLabel, topLeft = Offset(endLabelX, labelY))
        var previousLabelRight = startLabelRight
        val labelGap = 8.dp.toPx()
        for (tick in ticks) {
            val xx = x(tick.timeMs)
            drawLine(grid, Offset(xx, top), Offset(xx, bottom))
            if (!showAxes) continue
            val label = measurer.measure(tick.label, labels)
            val labelX = xx - label.size.width / 2f
            if (labelX >= previousLabelRight + labelGap && labelX + label.size.width <= endLabelX - labelGap) {
                drawText(label, topLeft = Offset(labelX, labelY))
                previousLabelRight = labelX + label.size.width
            }
        }
        val path = Path()
        var endOfPreviousHour: Long? = null
        for (hour in review.recordedHours) {
            val yy = y(hour.activity.speedKmh)
            val x0 = x(hour.startMs)
            if (hour.startMs == endOfPreviousHour) path.lineTo(x0, yy) else path.moveTo(x0, yy)
            path.lineTo(x(hour.endMs), yy)
            endOfPreviousHour = hour.endMs
        }
        drawPixelTrace(path, Palette.Geo, width = if (showAxes) 2.dp else 1.dp)
    }
}

@Composable
private fun ActivityBar(activity: HikeActivity, unknown: Long, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(2.dp)).background(Palette.Outline)) {
        if (activity.movingMs > 0) Box(Modifier.weight(activity.movingMs.toFloat()).height(8.dp).background(Palette.Geo))
        if (activity.stoppedMs > 0) Box(Modifier.weight(activity.stoppedMs.toFloat()).height(8.dp).background(Palette.Warn))
        if (unknown > 0) Spacer(Modifier.weight(unknown.toFloat()).height(8.dp))
    }
}

@Composable
private fun ActivitySummary(activity: HikeActivity, elapsed: Long) {
    val unknown = (elapsed - activity.knownMs).coerceAtLeast(0)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        ActivityBar(activity, unknown, Modifier.fillMaxWidth().height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val movingPercent = (100.0 * activity.movingMs / elapsed).roundToInt()
            val stoppedPercent = if (unknown == 0L) 100 - movingPercent
            else (100.0 * activity.stoppedMs / elapsed).roundToInt()
            Text("$movingPercent%", style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
            Text("$stoppedPercent%", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
        }
        if (unknown > 0) Text(
            "Без замеров · ${Fmt.duration(unknown)}", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
        )
    }
}

@Composable
private fun ReviewLegend(text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
    }
}

private enum class PaceMode(val title: String, val chartLabel: String) {
    HOURS("По часам", "График темпа по часам"),
    KILOMETERS("По километрам", "График темпа по километрам"),
}

private data class PaceSpan(val from: Double, val to: Double, val seconds: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaceHistory(review: HikeReview) {
    var mode by rememberSaveable(review.startMs, review.endMs) { mutableStateOf(PaceMode.HOURS) }
    val hourly = mode == PaceMode.HOURS
    val count = if (hourly) review.hourCount else review.kilometerCount
    val average = review.activity.paceSeconds?.let(Fmt::pace)
    val zone = ZoneId.systemDefault()
    val crossesDate = Instant.ofEpochMilli(review.startMs).atZone(zone).toLocalDate() !=
        Instant.ofEpochMilli(review.endMs).atZone(zone).toLocalDate()
    val spans = remember(review, mode) {
        if (hourly) emptyList() else {
            // A screen has a finite number of columns. Aggregate very long traces for the plot.
            val group = (ceil(count / 160.0).toInt()).coerceAtLeast(1)
            (0 until count step group).mapNotNull { index ->
                val from = index * METERS_PER_KILOMETER
                val to = minOf((index.toLong() + group) * METERS_PER_KILOMETER, review.activity.meters)
                review.paceBetweenDistances(from, to)?.let {
                    PaceSpan(from / review.activity.meters, to / review.activity.meters, it)
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().readingPanelSurface()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SectionLabel("Средний темп ходьбы")
                    Text("Без учёта стоянок", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
                Text(
                    if (average == null) buildAnnotatedString { append("—") } else reviewReading(average to "мин/км"),
                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = Fonts.Pixel, fontSize = 34.sp),
                    maxLines = 1,
                    color = Palette.Geo,
                )
            }
            Spacer(Modifier.height(9.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                // Keep distance on the left and clock time on the right, as on the hike summary.
                val modes = listOf(PaceMode.KILOMETERS, PaceMode.HOURS)
                modes.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = mode == option,
                        onClick = { mode = option },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size, RoundedCornerShape(7.dp)),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Palette.SurfaceHigh,
                            activeContentColor = Palette.Geo,
                            activeBorderColor = Palette.Geo.copy(alpha = 0.6f),
                            inactiveContainerColor = Palette.Surface,
                            inactiveContentColor = Palette.TextDim,
                            inactiveBorderColor = Palette.Outline,
                        ),
                        icon = {},
                    ) { Text(option.title, style = MaterialTheme.typography.labelMedium) }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (hourly && review.recordedHours.any { it.isFullStop || (it.activity.paceSeconds ?: 0) > 0 }) {
                HourlyPaceHistoryChart(review, zone)
            } else if (spans.isEmpty()) {
                Text("Нет замеров темпа", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            } else {
                val xLabels = listOf(0.0, 0.5, 1.0).map { fraction ->
                    val km = review.activity.meters * fraction / METERS_PER_KILOMETER
                    "${Fmt.num(km, if (km % 1.0 == 0.0) 0 else 1)} км"
                }
                PaceHistoryChart(spans, xLabels, mode.chartLabel)
            }
        }

        if (count > 0) key(mode) {
            var expanded by rememberSaveable(review.startMs, review.endMs) { mutableStateOf(false) }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Palette.Outline)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Все интервалы ($count)", style = MaterialTheme.typography.labelMedium, color = Palette.Text)
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null, modifier = Modifier.size(18.dp), tint = Palette.Geo,
                )
            }
            if (expanded) PaceHoursList(Modifier.heightIn(max = 146.dp)) {
                items(count) { index ->
                    val label: String
                    val pace: Int?
                    val stopped: Boolean
                    if (hourly) {
                        val hour = review.hour(index)
                        label = paceHourLabel(hour, crossesDate, zone)
                        pace = hour.activity.paceSeconds
                        stopped = hour.isFullStop
                    } else {
                        val from = index * METERS_PER_KILOMETER
                        val to = minOf(from + METERS_PER_KILOMETER, review.activity.meters)
                        label = if (to - from >= METERS_PER_KILOMETER) "Километр ${index + 1}"
                            else "${index}–${Fmt.num(to / METERS_PER_KILOMETER, 2)} км"
                        pace = review.paceBetweenDistances(from, to)
                        stopped = false
                    }
                    HorizontalDivider(color = Palette.Outline)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        Text(
                            pace?.let { "${Fmt.pace(it)} мин/км" } ?: if (stopped) "Стоянка" else "Нет данных",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (stopped) Palette.Warn else Palette.Text,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun PaceHistoryChart(spans: List<PaceSpan>, xLabels: List<String>, chartLabel: String) {
    val fastest = spans.minOf { it.seconds }
    val slowest = spans.maxOf { it.seconds }
    val step = (ceil((slowest.toDouble() - fastest + 30.0) / 180.0) * 60).coerceAtLeast(60.0)
    val minPace = (floor((fastest - 15.0) / step) * step).coerceAtLeast(0.0)
    val maxPace = maxOf(minPace + step * 3, ceil(slowest / step) * step)
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = Palette.TextDim, letterSpacing = 0.sp)
    Canvas(Modifier.fillMaxWidth().height(135.dp).semantics { contentDescription = chartLabel }) {
        val marks = (0..3).map { index ->
            val seconds = minPace + (maxPace - minPace) * index / 3
            measurer.measure(Fmt.pace(seconds.roundToInt()), style)
        }
        val xMarks = xLabels.map { measurer.measure(it, style) }
        val left = marks.maxOf { it.size.width } + 7.dp.toPx()
        val right = size.width - 2.dp.toPx()
        val top = marks.first().size.height / 2f + 2.dp.toPx()
        val bottom = size.height - xMarks.maxOf { it.size.height } - 6.dp.toPx()
        if (right <= left || bottom <= top) return@Canvas
        fun x(fraction: Double) = left + (right - left) * fraction.toFloat()
        fun y(seconds: Int) = top + (bottom - top) * ((seconds - minPace) / (maxPace - minPace)).toFloat()
        val grid = Palette.Geo.copy(alpha = 0.17f)
        drawRect(Palette.SurfaceHigh, Offset(left, top), Size(right - left, bottom - top))
        for (i in 0..6) {
            val xx = x(i / 6.0)
            drawLine(grid, Offset(xx, top), Offset(xx, bottom))
        }
        marks.forEachIndexed { i, label ->
            val yy = top + (bottom - top) * i / 3
            drawLine(grid, Offset(left, yy), Offset(right, yy))
            drawText(label, topLeft = Offset(left - label.size.width - 5.dp.toPx(), yy - label.size.height / 2f))
        }
        xMarks.forEachIndexed { i, label ->
            val xx = when (i) {
                0 -> left
                xMarks.lastIndex -> right - label.size.width
                else -> x(0.5) - label.size.width / 2f
            }
            drawText(label, topLeft = Offset(xx, bottom + 4.dp.toPx()))
        }
        val path = Path()
        var lastEnd = Double.NaN
        spans.forEach { span ->
            val yy = y(span.seconds)
            if (span.from == lastEnd) path.lineTo(x(span.from), yy) else path.moveTo(x(span.from), yy)
            path.lineTo(x(span.to), yy)
            lastEnd = span.to
        }
        drawPixelTrace(path, Palette.Geo, width = 2.dp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaceHoursList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    val edgeLimit = with(LocalDensity.current) { 16.dp.toPx() }
    var edgeOffset by remember { mutableFloatStateOf(0f) }
    val displacement by animateFloatAsState(
        targetValue = edgeOffset,
        animationSpec = if (edgeOffset == 0f) spring(dampingRatio = Spring.DampingRatioNoBouncy) else snap(),
        label = "Эффект края списка темпа",
    )
    val listEdge = remember(edgeLimit) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y != 0f) {
                    edgeOffset = (edgeOffset + available.y * 0.25f).coerceIn(-edgeLimit, edgeLimit)
                } else if (consumed.y != 0f) {
                    edgeOffset = 0f
                }
                // Stop the list's unused vertical delta from scrolling the hike details.
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                try {
                    if (edgeOffset != 0f) withFrameNanos { }
                } finally {
                    edgeOffset = 0f
                }
                return Velocity(0f, available.y)
            }
        }
    }
    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
        LazyColumn(
            modifier.heightIn(max = 270.dp).nestedScroll(listEdge).drawWithContent {
                clipRect {
                    translate(top = displacement) { this@drawWithContent.drawContent() }
                }
            },
            contentPadding = PaddingValues(horizontal = 12.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ReviewMap(track: List<TrackPoint>, marks: List<Mark>, review: HikeReview, route: HikeReplay) {
    Panel(title = "Трек", accent = Palette.TextFaint.copy(alpha = 0.68f), padding = PaddingValues(start = 0.dp, end = 0.dp, top = 6.dp, bottom = 8.dp)) {
        if (route.lines.isEmpty() && route.stops.isEmpty() && marks.none { it.lat != null && it.lon != null }) {
            Text("Маршрут не записан", Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            return@Panel
        }
        var progress by rememberSaveable(review.startMs, review.endMs) { mutableFloatStateOf(1f) }
        val selectedMs = review.startMs + (progress.toDouble() * review.durationMs).roundToLong()
        val stop = route.stops.firstOrNull { selectedMs in it.startMs..<it.endMs }
        Box(Modifier.fillMaxWidth().height(285.dp)) {
            TrackMap(
                track, marks, Modifier.matchParentSize(),
                cursor = HikeMapCursor(route, selectedMs), insideScrollablePage = true,
            )
            stop?.let {
                Text(
                    "Стоянка · ${Fmt.duration(it.endMs - it.startMs)}",
                    Modifier.padding(8.dp).readingPanelSurface().padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.Warn,
                )
            }
        }
        if (review.durationMs > 0) {
            val multiDay = review.durationMs >= 86_400_000L
            val selectedTime = Fmt.time(selectedMs)
            val selectedLabel = if (multiDay) Fmt.dateTime(selectedMs) else selectedTime
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (multiDay) 26.dp else 14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Fmt.time(review.startMs), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    Slider(
                        progress, { progress = it }, Modifier.weight(1f).semantics {
                            contentDescription = "Время на треке"
                            stateDescription = selectedLabel
                        },
                        thumb = {
                            Box(Modifier.size(14.dp).background(Palette.Geo, CircleShape), contentAlignment = Alignment.Center) {
                                Column(
                                    Modifier.wrapContentSize(unbounded = true).offset(y = if (multiDay) (-27).dp else (-21).dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (multiDay) Text(Fmt.dayMonth(selectedMs), style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                                    Text(selectedTime, style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                                }
                            }
                        },
                        track = { state ->
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Palette.Outline)) {
                                Box(Modifier.fillMaxWidth(state.value).fillMaxHeight().background(Palette.Geo))
                            }
                        },
                    )
                    Text(Fmt.time(review.endMs), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
            }
        }
        if (route.lines.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.fillMaxWidth().height(5.dp).background(
                    Brush.horizontalGradient(listOf(reviewSpeedColor(2.0), reviewSpeedColor(4.0), reviewSpeedColor(6.0))), CircleShape,
                ))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("≤ 2", style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                    Text("4", style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                    Text("≥ 6 км/ч", style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                }
            }
        }
        FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (route.lines.isNotEmpty()) {
                Text("▶ Старт", fontSize = 11.sp, color = Palette.Geo)
                Text("■ Финиш", fontSize = 11.sp, color = Palette.Text)
            }
            if (route.stops.isNotEmpty()) Text("Ⅱ Стоянка > 10 мин", fontSize = 11.sp, color = Palette.Warn)
            if (route.lines.any { it.source == PositionSource.PDR }) {
                Text("Тонкая линия · по шагам", fontSize = 11.sp, color = Palette.TextDim)
            }
            if (route.lines.any { it.estimated }) {
                Text("Пунктир · оценка без GPS", fontSize = 11.sp, color = Palette.TextDim)
            }
            val spoofCount = track.count { it.spoofLat != null && it.spoofLon != null }
            if (spoofCount > 0) Text("● Непроверено $spoofCount", fontSize = 11.sp, color = Palette.Bad)
            if (marks.any { it.lat != null && it.lon != null }) Text("● Метки", fontSize = 11.sp, color = Palette.TextDim)
        }
    }
}

@Composable
private fun AltitudePanel(altitude: AltitudeReview, sun: SunSchedule?, bands: List<ChartBand>) {
    val title = "Высота от старта"
    val modifier = Modifier.testTag("review-altitude")
    val header: @Composable (@Composable () -> Unit) -> Unit = { controls ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            ElevationReading("Набор", "↑", altitude.ascentM, Modifier.weight(1f))
            ElevationReading("Спуск", "↓", altitude.descentM, Modifier.weight(1f))
            controls()
        }
    }
    Panel(modifier, accent = Palette.Altitude, title = title, padding = PaddingValues(12.dp)) {
        if (altitude.samples.isEmpty()) {
            Text("Нет замеров высоты", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        } else if (altitude.samples.size == 1) header({})
        else LineChart(
            series = listOf(ChartSeries(altitude.samples, Palette.Altitude, "высота")),
            modifier = Modifier.fillMaxWidth().height(194.dp),
            unit = "м", digits = 0, sun = sun, bands = bands, compactHeader = header,
        )
    }
}

@Composable
private fun ElevationReading(label: String, arrow: String, meters: Double?, modifier: Modifier) {
    Column(modifier) {
        SectionLabel(label)
        val value = buildAnnotatedString {
            if (meters == null) append("—") else {
                withStyle(SpanStyle(fontFamily = Fonts.Mono, fontSize = 0.56.em)) { append("$arrow ") }
                append(reviewReading(Fmt.num(meters, 0) to "м"))
            }
        }
        Text(
            value, color = Palette.Altitude,
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = Fonts.Pixel, fontSize = 33.sp),
            maxLines = 1, softWrap = false,
        )
    }
}

/** Геометрия воспроизведения для снимков на JVM, где нативная подложка MapLibre недоступна. */
@Composable
internal fun ReplayMapPreview(cursor: HikeMapCursor, modifier: Modifier) {
    val icons = remember { ReviewPin.entries.associateWith { reviewPinBitmap(it).asImageBitmap() } }
    val reference = remember(cursor.route) {
        cursor.route.lines.flatMap { it.points }.ifEmpty {
            cursor.route.stops.mapNotNull { stop -> stop.position?.let { ReplayPoint(stop.startMs, it.lat, it.lon) } }
        }
    }
    Canvas(modifier.background(Palette.SurfaceHigh)) {
        if (reference.isEmpty()) return@Canvas
        val first = reference.first()
        val originY = mercatorY(first.lat)
        fun x(p: ReplayPoint) = Math.toRadians(longitudeDelta(first.lon, p.lon))
        fun y(p: ReplayPoint) = originY - mercatorY(p.lat)
        val minX = reference.minOf(::x)
        val maxX = reference.maxOf(::x)
        val minY = reference.minOf(::y)
        val maxY = reference.maxOf(::y)
        val inset = reviewMapInset.toPx()
        val scale = minOf((size.width - 2 * inset) / (maxX - minX).coerceAtLeast(1e-10),
            (size.height - 2 * inset) / (maxY - minY).coerceAtLeast(1e-10))
        if (scale <= 0) return@Canvas
        val cell = reviewRouteStep.toPx() / scale
        fun position(p: ReplayPoint) = Offset(
            (size.width / 2 + (x(p) - (minX + maxX) / 2) * scale).toFloat(),
            (size.height / 2 + (y(p) - (minY + maxY) / 2) * scale).toFloat(),
        )
        val grid = Palette.Outline.copy(alpha = 0.45f)
        for (i in 1..9) {
            val xx = size.width * i / 10
            val yy = size.height * i / 10
            drawLine(grid, Offset(xx, 0f), Offset(xx, size.height))
            drawLine(grid, Offset(0f, yy), Offset(size.width, yy))
        }
        fun path(points: List<ReplayPoint>) = Path().apply {
            points.forEachIndexed { i, point ->
                val p = position(point)
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
        }
        val gapWidth = reviewRouteWidth(PositionSource.NONE).toPx()
        val gapStroke = Stroke(
            gapWidth, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * gapWidth, 1.5f * gapWidth)),
        )
        val muted = Palette.TextFaint.copy(alpha = 0.38f)
        cursor.route.lines.forEach { line ->
            if (line.estimated) drawPath(path(line.points), muted, style = gapStroke)
            else {
                val stroke = Stroke(reviewRouteWidth(line.source).toPx(), cap = StrokeCap.Square, join = StrokeJoin.Miter)
                drawPath(path(line.stepped(cell).points), muted, style = stroke)
            }
        }
        cursor.route.linesUntil(cursor.timeMs).forEach { original ->
            if (original.estimated) {
                drawPath(path(original.points), reviewSpeedColor(original.points.first().speedKmh), style = gapStroke)
                return@forEach
            }
            val line = original.stepped(cell)
            val width = reviewRouteWidth(line.source).toPx()
            for (i in 1 until line.points.size) {
                val a = line.points[i - 1]
                val b = line.points[i]
                val from = position(a)
                val to = position(b)
                if (from == to) continue
                drawLine(Brush.linearGradient(listOf(reviewSpeedColor(a.speedKmh), reviewSpeedColor(b.speedKmh)), from, to),
                    from, to, strokeWidth = width, cap = StrokeCap.Square)
            }
        }
        fun pin(point: ReplayPoint, kind: ReviewPin) {
            if (point.tsMs > cursor.timeMs) return
            val p = position(point)
            val size = reviewPinSize.roundToPx()
            drawImage(icons.getValue(kind), dstOffset = IntOffset((p.x - size / 2f).roundToInt(), (p.y - size / 2f).roundToInt()),
                dstSize = IntSize(size, size), filterQuality = FilterQuality.High)
        }
        cursor.route.stops.filter { it.startMs <= cursor.timeMs }.forEach { stop ->
            val point = stop.position ?: return@forEach
            pin(ReplayPoint(stop.startMs, point.lat, point.lon), ReviewPin.STOP)
        }
        cursor.route.startPoint?.let { pin(it, ReviewPin.START) }
        cursor.route.endPoint?.let { pin(it, ReviewPin.FINISH) }
    }
}
