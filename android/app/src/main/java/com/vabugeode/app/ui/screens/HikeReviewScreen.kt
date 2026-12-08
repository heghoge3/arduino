package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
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

@Composable
internal fun PaceHistory(review: HikeReview) {
    val count = review.kilometerCount
    val average = review.activity.paceSeconds?.let(Fmt::pace)
    Column(Modifier.fillMaxWidth().readingPanelSurface()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SectionLabel("Темп ходьбы")
                    Text("Средний без стоянок", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                }
                Text(
                    if (average == null) buildAnnotatedString { append("—") } else reviewReading(average to "мин/км"),
                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = Fonts.Pixel, fontSize = 34.sp),
                    maxLines = 1,
                    color = Palette.Geo,
                )
            }
            Spacer(Modifier.height(8.dp))
            HikePaceHistoryChart(review)
        }

        if (count > 0) {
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
                    val interval = review.kilometer(index)
                    val label = if (interval.toMeters - interval.fromMeters >= METERS_PER_KILOMETER) "Километр ${index + 1}"
                        else "${index}–${Fmt.num(interval.toMeters / METERS_PER_KILOMETER, 2)} км"
                    HorizontalDivider(color = Palette.Outline)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        Text(
                            interval.seconds?.let { "${Fmt.pace(it)} мин/км" } ?: "Нет данных",
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Text,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewMap(track: List<TrackPoint>, marks: List<Mark>, review: HikeReview, route: HikeReplay) {
    val hasMarks = marks.any { it.lat != null && it.lon != null }
    if (route.lines.isEmpty() && route.stops.isEmpty() && !hasMarks) {
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            Text("Маршрут", Modifier.padding(start = 12.dp, top = 10.dp), style = MaterialTheme.typography.titleMedium)
            Text("Маршрут не записан", Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        return
    }

    var progress by rememberSaveable(review.startMs, review.endMs) { mutableFloatStateOf(1f) }
    var expanded by rememberSaveable(review.startMs, review.endMs) { mutableStateOf(false) }
    val baseMap = rememberSaveable { mutableStateOf(BaseMap.SCHEME) }
    val selectedMs = review.startMs + (progress.toDouble() * review.durationMs).roundToLong()
    val cursor = HikeMapCursor(route, selectedMs)
    val stop = route.stops.firstOrNull { selectedMs in it.startMs..<it.endMs }
    val estimated = route.lines.any { it.estimated }
    val bySteps = route.lines.any { it.source == PositionSource.PDR }
    val spoofCount = remember(track) { track.count { it.spoofLat != null && it.spoofLon != null } }

    val mapOverlay: @Composable BoxScope.() -> Unit = {
        if (route.lines.isNotEmpty()) {
            ReviewSpeedScale(Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        stop?.let {
            Text(
                "Стоянка · ${Fmt.duration(it.endMs - it.startMs)}",
                Modifier.align(Alignment.TopEnd).padding(8.dp).readingPanelSurface().padding(horizontal = 8.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium, color = Palette.Warn,
            )
        }
    }

    Column(Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.TextFaint)) {
        TrackMap(
            track, marks, Modifier.fillMaxWidth().height(354.dp),
            cursor = cursor, insideScrollablePage = true, onReviewExpand = { expanded = true },
            sharedBaseMap = baseMap, reviewOverlay = mapOverlay,
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            if (review.durationMs > 0) {
                HorizontalDivider(color = Palette.Outline)
                ReviewTimeline(review, route, progress, selectedMs) { progress = it }
            }

            HorizontalDivider(color = Palette.Outline)
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (route.lines.isNotEmpty()) {
                    RoutePinLegend(ReviewPin.START, "Старт")
                    RoutePinLegend(ReviewPin.FINISH, "Финиш")
                }
                if (route.stops.any { it.position != null }) RoutePinLegend(ReviewPin.STOP, "Стоянка > 10 мин")
                val style = MaterialTheme.typography.labelSmall
                if (bySteps) Text("Тонкая линия · по шагам", style = style, color = Palette.TextDim)
                if (estimated) Text("Пунктир · оценка без GPS", style = style, color = Palette.TextDim)
                if (spoofCount > 0) Text("● Непроверено $spoofCount", style = style, color = Palette.Bad)
                if (hasMarks) Text("● Метки", style = style, color = Palette.TextDim)
            }
        }
    }

    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            TrackMap(
                track, marks, Modifier.fillMaxSize().padding(10.dp).readingPanelSurface(accent = Palette.TextFaint),
                cursor = cursor, onReviewExpand = { expanded = false }, expandedReview = true,
                sharedBaseMap = baseMap, reviewOverlay = mapOverlay,
            )
        }
    }
}

@Composable
private fun ReviewSpeedScale(modifier: Modifier) {
    val style = MaterialTheme.typography.labelSmall
    Column(
        modifier.width(124.dp).readingPanelSurface(accent = Palette.TextFaint).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Скорость, км/ч", style = style, color = Palette.Text)
        Box(Modifier.fillMaxWidth().height(5.dp).background(
            Brush.horizontalGradient(listOf(reviewSpeedColor(2.0), reviewSpeedColor(4.0), reviewSpeedColor(6.0))), CircleShape,
        ))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (speed in listOf("2", "4", "6")) Text(speed, style = style, color = Palette.TextDim)
        }
    }
}

private val timelineDayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewTimeline(review: HikeReview, route: HikeReplay, progress: Float, selectedMs: Long, onChange: (Float) -> Unit) {
    val zone = ZoneId.systemDefault()
    val crossesMidnight = remember(review, zone) {
        Instant.ofEpochMilli(review.startMs).atZone(zone).toLocalDate() !=
            Instant.ofEpochMilli(review.endMs).atZone(zone).toLocalDate()
    }
    fun timeLabel(timeMs: Long): String {
        val time = Fmt.time(timeMs, zone)
        if (!crossesMidnight) return time
        val date = Instant.ofEpochMilli(timeMs).atZone(zone).format(timelineDayFormat).trimEnd('.')
        return "$date · $time"
    }
    val selectedLabel = timeLabel(selectedMs)
    val stops = remember(review, route) {
        route.stops.mapNotNull { stop ->
            val start = maxOf(stop.startMs, review.startMs)
            val end = minOf(stop.endMs, review.endMs)
            if (start >= end) null else {
                val from = (start - review.startMs).toDouble() / review.durationMs
                val to = (end - review.startMs).toDouble() / review.durationMs
                from.toFloat() to to.toFloat()
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Ход похода", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Palette.Text)
            Text(selectedLabel, style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
        }
        Slider(
            progress, onChange, Modifier.fillMaxWidth().semantics {
                contentDescription = "Время на треке"
                stateDescription = selectedLabel
            },
            thumb = { Box(Modifier.size(16.dp).background(Palette.Geo, CircleShape)) },
            track = { state ->
                Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                    val y = size.height / 2
                    val thickness = 4.dp.toPx()
                    val left = thickness / 2
                    val right = size.width - left
                    if (right <= left) return@Canvas
                    drawLine(Palette.Outline, Offset(left, y), Offset(right, y), thickness, cap = StrokeCap.Round)
                    if (state.value > 0f) {
                        drawLine(Palette.Geo, Offset(left, y), Offset(left + (right - left) * state.value, y), thickness, cap = StrokeCap.Round)
                    }
                    for ((from, to) in stops) {
                        val start = left + (right - left) * from
                        val end = left + (right - left) * to
                        drawLine(Palette.Warn, Offset(start, y), Offset(end, y), thickness)
                    }
                }
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(timeLabel(review.startMs), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text(
                timeLabel(review.endMs), Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun RoutePinLegend(pin: ReviewPin, label: String) {
    val icon = remember(pin) { reviewPinBitmap(pin).asImageBitmap() }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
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
    Canvas(modifier.background(reviewMapGround)) {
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
        fun position(p: ReplayPoint) = Offset(
            (size.width / 2 + (x(p) - (minX + maxX) / 2) * scale).toFloat(),
            (size.height / 2 + (y(p) - (minY + maxY) / 2) * scale).toFloat(),
        )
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
                val stroke = Stroke(reviewRouteWidth(line.source).toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(path(line.points), muted, style = stroke)
            }
        }
        cursor.route.linesUntil(cursor.timeMs).forEach { original ->
            if (original.estimated) {
                drawPath(path(original.points), reviewSpeedColor(original.points.first().speedKmh), style = gapStroke)
                return@forEach
            }
            val line = original
            val width = reviewRouteWidth(line.source).toPx()
            for (i in 1 until line.points.size) {
                val a = line.points[i - 1]
                val b = line.points[i]
                val from = position(a)
                val to = position(b)
                if (from == to) continue
                drawLine(Brush.linearGradient(listOf(reviewSpeedColor(a.speedKmh), reviewSpeedColor(b.speedKmh)), from, to),
                    from, to, strokeWidth = width, cap = StrokeCap.Round)
            }
        }
        fun pin(point: ReplayPoint, kind: ReviewPin) {
            if (point.tsMs > cursor.timeMs) return
            val p = position(point)
            val size = kind.sizeDp.dp.roundToPx()
            val topLeft = IntOffset((p.x - size * kind.anchorX).roundToInt(), (p.y - size * kind.anchorY).roundToInt())
            drawImage(icons.getValue(kind), dstOffset = topLeft, dstSize = IntSize(size, size), filterQuality = FilterQuality.High)
        }
        cursor.route.stops.filter { it.startMs <= cursor.timeMs }.forEach { stop ->
            val point = stop.position ?: return@forEach
            pin(ReplayPoint(stop.startMs, point.lat, point.lon), ReviewPin.STOP)
        }
        cursor.route.startPoint?.let { pin(it, ReviewPin.START) }
        cursor.route.endPoint?.let { pin(it, ReviewPin.FINISH) }
    }
}
