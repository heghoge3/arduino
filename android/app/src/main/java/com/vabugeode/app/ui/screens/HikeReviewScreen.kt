package com.vabugeode.app.ui.screens

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LocalLabRequest
import com.vabugeode.app.ui.lab.labOn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.GoalIcon
import com.vabugeode.app.data.HikeGoalPlan
import com.vabugeode.app.data.HikeActivity
import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.KilometerReview
import com.vabugeode.app.data.kilometerReview
import com.vabugeode.app.data.ReplayPoint
import com.vabugeode.app.data.hikeReplay
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.data.longitudeDelta
import com.vabugeode.app.data.mercatorY
import com.vabugeode.app.data.reviewHike
import com.vabugeode.app.model.Mark
import com.vabugeode.app.data.recordKey
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class HikeReviewContent(
    val review: HikeReview,
    val route: HikeReplay,
    val sun: SunSchedule?,
    val measurements: HikeMeasurementData,
    val moments: List<HikeMoment>,
    val kilometers: KilometerReview?,
)

@Composable
internal fun HikeDetailsReview(
    hike: HikeSummary,
    data: Pair<List<TrackPoint>, List<Mark>>?,
    strideMeters: Double,
    completed: Boolean,
    imprint: @Composable () -> Unit,
    afterSummary: @Composable () -> Unit,
    compare: @Composable () -> Unit,
    journal: @Composable () -> Unit,
    markStore: com.vabugeode.app.data.HikeGoals? = null,
    export: (@Composable (List<TrackPoint>, List<Mark>, Int?) -> Unit)? = null,
) {
    val track = data?.first
    val end = (hike.completedAtMs ?: hike.endMs).coerceAtLeast(hike.startMs)
    val result by key(hike.device, hike.hike) {
        produceState<HikeReviewContent?>(null, hike.startMs, end, track, strideMeters, completed) {
            value = withContext(Dispatchers.Default) {
                track?.let {
                    val review = reviewHike(track, hike.startMs, end, strideMeters)
                    val sun = track.firstOrNull { it.isRoutePoint() }?.let { point ->
                        SunSchedule.compute(hike.startMs, end, point.lat, point.lon)
                    }
                    val measurements = hikeMeasurementData(track, review)
                    val route = hikeReplay(track, review.stops, strideMeters)
                    HikeReviewContent(review, route, sun, measurements,
                        if (completed) hikeMoments(review, measurements, sun, track, route) else emptyList(),
                        if (completed) review.kilometerReview(route) else null)
                }
            }
        }
    }
    val content = result
    ReviewGlass(hike, end, content, imprint)
    afterSummary()
    if (content == null || data == null) {
        if (LocalFinishStage.current == FinishStage.DONE) Text("Загружаем замеры…", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        return
    }
    val review = content.review
    val stage = LocalFinishStage.current
    val playback = rememberPlayback(review.startMs)
    val route = content.route
    val markKey = com.vabugeode.app.data.HikeGoalKey(hike.device, hike.hike)
    val edits = markStore?.markEdits?.collectAsStateWithLifecycle()?.value
    val hidden = remember(markStore, markKey, edits) { markStore?.hidden(markKey).orEmpty() }
    // A new sample changes the track, never the phone's saved pin list.
    // The active plan publishes additions directly, including ones made without a track update.
    val current = key(markStore) { markStore?.plan?.collectAsStateWithLifecycle()?.value }
    val saved = current?.takeIf { it.key == markKey }?.savedMarks ?: remember(markStore, markKey, edits) {
        markStore?.savedMarks(markKey).orEmpty()
    }
    val allMarks = remember(data, review.startMs, review.endMs, markKey, hidden, saved) {
        val origin = com.vabugeode.app.data.startMark(review.startMs, data.first, review.endMs,
            demoStart = data.second.firstOrNull()?.takeIf { hike.demo })
        (listOf(origin) + data.second).filterNot { it.recordKey in hidden } + saved
    }
    val mapMarks = remember(completed, allMarks, review.startMs, review.endMs) {
        if (!completed) allMarks
        else allMarks.filter { it.replayStatus(review.startMs, review.endMs) == MarkReplay.AVAILABLE }
    }
    val hasMap = route.lines.isNotEmpty() || route.stops.isNotEmpty() || mapMarks.any { it.lat != null && it.lon != null }
    if (stage < FinishStage.ROUTE) return
    // Export exactly the visible map pins, after hidden and edited marks are resolved.
    if (completed) export?.invoke(data.first, mapMarks, edits)
    val pins = if (completed && markStore != null) ReplayPins(data.first, saved) { fix, name ->
        markStore.saveReplayMark(markKey, fix, name) != null
    } else null
    ReviewMap(mapMarks, review, route, completed, playback, content, pins)
    if (stage == FinishStage.ROUTE) return
    if (completed) ArchivedMarks(allMarks, review.startMs, review.endMs,
        remove = markStore?.let { store -> { pin -> store.deleteMark(markKey, pin, archive = true) } },
        restore = if (hidden.isEmpty()) null else ({ markStore?.restoreMarks(markKey) }),
        onOpen = playback::open)
    if (completed && review.startMs == hike.startMs && review.endMs == end) {
        val temperature = content.measurements.measurements.first { it.kind == HikeMeasurementKind.TEMPERATURE }
        HikeDaysPanel(review, route, temperature.points, playback::open)
    }
    MomentsPanel(content.moments, hasMap, playback::open)
    compare()
    val kilometers = content.kilometers.takeIf { completed && review.startMs == hike.startMs && review.endMs == end }
    PaceHistory(review, hike.km, kilometers, if (hasMap && completed) playback::open else null,
        showStages = completed && review.startMs == hike.startMs && review.endMs == end, stageRoute = route)
    HikeMeasurements(content.measurements, review, content.sun, if (hasMap) playback else null)
    journal()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewGlass(hike: HikeSummary, endMs: Long, content: HikeReviewContent?, imprint: @Composable () -> Unit) {
    val activity = content?.review?.activity
    val elapsed = endMs - hike.startMs
    val days = elapsed / 86_400_000L
    val (hours, minutes) = Fmt.hikeClock(elapsed % 86_400_000L).split(":")
    val distance = reviewReading(Fmt.num(hike.km) to "км")
    val duration = if (days > 0) reviewReading("$days" to "д", hours.trimStart('0').ifEmpty { "0" } to "ч", minutes to "мин")
    else reviewReading(hours.trimStart('0').ifEmpty { "0" } to "ч", minutes to "мин")
    val stage = LocalFinishStage.current
    val showingEyes = stage == FinishStage.JOY || stage == FinishStage.BLINK
    val intro = stage <= FinishStage.IMPRINT
    val skip = LocalSkipFinish.current
    val reveal = animateFloatAsState(if (intro) 0f else 1f,
        if (stage == FinishStage.DONE) snap() else androidx.compose.animation.core.tween(420), label = "Итоги")
    val height by androidx.compose.animation.core.animateDpAsState(
        if (intro) if (hike.imprint == null) 144.dp else 270.dp else 0.dp,
        if (stage == FinishStage.DONE) snap() else androidx.compose.animation.core.tween(390), label = "Стекло")
    Box(Modifier.fillMaxWidth().testTag("review-glass").recessedDisplay()
        .padding(horizontal = 18.dp, vertical = 23.dp)
        .heightIn(min = height), contentAlignment = Alignment.Center) {
        if (showingEyes) FinishEyes(Modifier.matchParentSize())
        if (!intro) Column(Modifier.fillMaxWidth().graphicsLayer {
            alpha = reveal.value
            translationY = (1 - alpha) * 10.dp.toPx()
        }) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 18.dp
                val measurer = rememberTextMeasurer()
                val columnWidth = with(LocalDensity.current) { ((maxWidth - gap) / 2).toPx() }
                val labelStyle = MaterialTheme.typography.labelSmall
                val stacked = listOf("РАССТОЯНИЕ", "ДЛИТЕЛЬНОСТЬ").any {
                    measurer.measure(it, labelStyle, maxLines = 1, softWrap = false).size.width > columnWidth
                }
                val style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = Fonts.Pixel, fontSize = if (stacked) 36.sp else 58.sp, letterSpacing = 0.sp,
                )
                val available = if (stacked) with(LocalDensity.current) { maxWidth.toPx() } else columnWidth
                val widest = maxOf(
                    measurer.measure(distance, style, maxLines = 1, softWrap = false).size.width,
                    measurer.measure(duration, style, maxLines = 1, softWrap = false).size.width,
                )
                val fitted = style.copy(fontSize = style.fontSize * ((available - 1f) / widest).coerceIn(0.01f, 1f))
                if (stacked) {
                    Column(Modifier.fillMaxWidth()) {
                        SectionLabel("Расстояние")
                        Text(distance, color = Palette.Geo, style = fitted, maxLines = 1, softWrap = false)
                        SectionLabel("Длительность", Modifier.padding(top = 4.dp))
                        Text(duration, color = Palette.Geo, style = fitted, maxLines = 1, softWrap = false)
                    }
                } else {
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
            }
            if (activity != null && activity.knownMs > 0) {
                HorizontalDivider(Modifier.padding(top = 5.dp, bottom = 9.dp), color = Palette.Geo.copy(alpha = 0.23f))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    ReviewLegend("В движении ${Fmt.activityDuration(activity.movingMs).removeSuffix(" 00 мин")}", Palette.Geo)
                    ReviewLegend("Стоянки ${Fmt.activityDuration(activity.stoppedMs).removeSuffix(" 00 мин")}", Palette.Warn)
                }
                ActivitySummary(activity, elapsed)
            } else if (content != null) {
                // Step/GPS coverage is independent of the sensor log. Reuse the chart's
                // filtered readings and units, including a single valid measurement.
                val reading = content.measurements.measurements.firstOrNull {
                    it.value != null && (it.kind == HikeMeasurementKind.TEMPERATURE ||
                        it.kind == HikeMeasurementKind.PRESSURE || it.kind == HikeMeasurementKind.HUMIDITY)
                }
                if (reading != null) {
                    HorizontalDivider(Modifier.padding(top = 5.dp, bottom = 9.dp), color = Palette.Geo.copy(alpha = 0.23f))
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(reading.kind.title, Modifier.padding(end = 8.dp),
                            style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                        Text(reading.value.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = reading.kind.color)
                    }
                }
                if (elapsed > 0) Text(
                    NO_MOTION_DATA, Modifier.padding(top = 5.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
        }
        if (stage == FinishStage.IMPRINT) imprint()
        if (intro) Box(Modifier.matchParentSize().quietClick(onClick = skip)) {
            Text("Пропустить", Modifier.align(Alignment.BottomEnd),
                color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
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

internal const val NO_MOTION_DATA = "Нет данных о движении"

// Only partial intervals reach this label. Rounding must not erase a short known interval.
internal fun motionGapLabel(ms: Long, percentage: Int): String {
    val share = when (percentage) {
        0 -> "< 1"
        100 -> "> 99"
        else -> percentage.toString()
    }
    return "$NO_MOTION_DATA · ${Fmt.activityDuration(ms)} · $share%"
}

@Composable
private fun ActivitySummary(activity: HikeActivity, elapsed: Long) {
    val unknown = (elapsed - activity.knownMs).coerceAtLeast(0)
    val (movingPercent, stoppedPercent, unknownPercent) = activity.shares(unknown)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        ActivityBar(activity, unknown, Modifier.fillMaxWidth().height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$movingPercent%", style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
            Text("$stoppedPercent%", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
        }
        if (unknown > 0) Text(
            motionGapLabel(unknown, unknownPercent), style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
        )
    }
}

@Composable
private fun ReviewLegend(text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
    }
}

@Composable
internal fun PaceHistory(
    review: HikeReview, routeKm: Double? = null, kilometers: KilometerReview? = null,
    onMap: ((Long) -> Unit)? = null, showStages: Boolean = false, stageRoute: HikeReplay? = null,
) {
    val intervals = remember(review, kilometers) { review.paceIntervals(kilometers) }
    val fastest = when {
        kilometers != null -> kilometers.fastest?.number?.minus(1)
        review.paceSummarySamples.isEmpty() -> review.fastestKilometer?.first
        else -> null
    }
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
            if (routeKm != null && kotlin.math.abs(routeKm * 1000 - review.activity.meters) >= 1) {
                Text("Для темпа учтено ${Fmt.num(review.activity.meters / 1000, 2)} км по замерам движения. Общий путь рассчитан по треку и шагам.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            if (kilometers != null && kilometers.splits.isNotEmpty()) {
                KilometersHeader(kilometers)
                Spacer(Modifier.height(12.dp))
            }
            HikePaceHistoryChart(review, intervals, fastest, kilometers)
        }
        if (intervals.isNotEmpty()) KilometerPanel(
            review.startMs, intervals, kilometers, fastest, review.paceSummarySamples.isNotEmpty(), onMap,
        )
        if (showStages) WalkingStagesButton(review, stageRoute, onMap)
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

// Speed belongs to a measured interval. Its midpoint on the chart need not be the
// nearest point in time when the logger changes cadence, e.g. 1 min to 5 min at camp.
internal fun HikeReview.replaySpeedAt(timeMs: Long): Double? {
    val samples = activitySamples()
    val found = samples.binarySearchBy(timeMs) { it.startMs }
    val sample = samples.getOrNull(if (found >= 0) found else -found - 2) ?: return null
    if (timeMs > sample.endMs || sample.endMs <= sample.startMs) return null
    return sample.meters * 3600 / (sample.endMs - sample.startMs)
}

private const val REPLAY_SPEED = 300L

internal class Playback(
    private val savedTime: androidx.compose.runtime.MutableState<Long?>,
    private val fullscreen: androidx.compose.runtime.MutableState<Boolean>,
) {
    var time by savedTime
    var expanded by fullscreen
    var playing by mutableStateOf(false)
    var interrupted by mutableStateOf(savedTime.value != null)

    fun seek(t: Long?) {
        interrupted = true
        playing = false
        time = t
    }

    fun open(t: Long) {
        seek(t)
        expanded = true
    }
}

@Composable
private fun rememberPlayback(start: Long): Playback {
    val time = rememberSaveable(start) { mutableStateOf<Long?>(null) }
    val fullscreen = rememberSaveable(start) { mutableStateOf(false) }
    return remember(start) { Playback(time, fullscreen) }
}

private fun HikeMeasurement.near(time: Long): Double? = chartPointAt(points, time, breaks)?.second

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ReviewMap(
    marks: List<Mark>, review: HikeReview, route: HikeReplay, completed: Boolean,
    player: Playback, content: HikeReviewContent, pins: ReplayPins?,
) {
    val hasMarks = marks.any { it.lat != null && it.lon != null }
    if (route.lines.isEmpty() && route.stops.isEmpty() && !hasMarks) {
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            Text("Маршрут", Modifier.padding(start = 12.dp, top = 10.dp), style = MaterialTheme.typography.titleMedium)
            Text("Маршрут не записан", Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        return
    }

    val intro = LocalFinishStage.current == FinishStage.ROUTE && !player.interrupted
    val expanded = player.expanded
    val baseMap = rememberSaveable { mutableStateOf(BaseMap.SCHEME) }
    val selectedMs = player.time?.coerceIn(review.startMs, review.endMs) ?: if (intro) review.startMs else review.endMs
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val speedEnabled = completed && labOn(LabFeature.MEMORY_PLAYBACK)
    val ribbonEnabled = completed && labOn(LabFeature.MEMORY_RIBBON)
    val chaptersEnabled = completed && labOn(LabFeature.MEMORY_CHAPTERS)
    var speed by rememberSaveable(review.startMs) { mutableStateOf(REPLAY_SPEED) }
    val rate = if (speedEnabled && !intro) speed else REPLAY_SPEED
    val labRequest = LocalLabRequest.current
    val focus = remember { BringIntoViewRequester() }
    var visited by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(labRequest, intro) {
        if (labRequest == null || visited == labRequest.serial || intro || !completed || expanded) return@LaunchedEffect
        val show = when (labRequest.feature) {
            LabFeature.MEMORY_PLAYBACK -> speedEnabled
            LabFeature.MEMORY_RIBBON -> ribbonEnabled
            LabFeature.MEMORY_CHAPTERS -> chaptersEnabled
            else -> false
        }
        if (show) {
            withFrameNanos { }
            focus.bringIntoView()
            visited = labRequest.serial
        }
    }
    LaunchedEffect(lifecycle, intro, player.playing, review.startMs, review.endMs, rate) {
        if (!intro && !player.playing) {
            if (!player.interrupted) player.time = null
            return@LaunchedEffect
        }
        // Keep the playhead, but start a new frame interval after every resume.
        // At 300x even a short trip to another app can skip most of the hike.
        var introElapsed = 0L
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (intro) {
                val start = withFrameNanos { it } - introElapsed
                while (true) {
                    introElapsed = withFrameNanos { it } - start
                    val fraction = (introElapsed / 1_800_000_000.0).coerceIn(0.0, 1.0)
                    player.time = review.startMs + (review.durationMs * fraction).toLong()
                    if (fraction >= 1.0) break
                    kotlinx.coroutines.delay(42)
                }
            } else {
                var last = withFrameNanos { it }
                while (player.playing) {
                    kotlinx.coroutines.delay(64)
                    val now = withFrameNanos { it }
                    if (!player.playing) break
                    val next = (player.time ?: review.startMs) + (now - last) * rate / 1_000_000
                    last = now
                    if (next >= review.endMs) { player.seek(null); break }
                    player.time = next
                }
            }
        }
    }
    val progress = if (review.durationMs > 0) ((selectedMs - review.startMs).toDouble() / review.durationMs).toFloat() else 1f
    val cursor = HikeMapCursor(route, selectedMs, completed)
    // A recorded stop still has a duration when there was no reliable fix for its pin.
    val stop = review.stops.firstOrNull { selectedMs in it.startMs..<it.endMs }
    val estimated = route.lines.any { it.estimated }
    val bySteps = route.lines.any { it.source == PositionSource.PDR }

    val readings = remember(content.measurements) {
        content.measurements.measurements.filter {
            it.kind == HikeMeasurementKind.TEMPERATURE || it.kind == HikeMeasurementKind.SPEED ||
                it.kind == HikeMeasurementKind.ALTITUDE
        }.map { it.copy(breaks = content.measurements.replayBreaks(it)) }
    }
    val bands = remember(ribbonEnabled, readings, review.startMs, review.endMs) {
        if (!ribbonEnabled) emptyList() else readings.mapNotNull { memoryBand(it, review.startMs, review.endMs) }
    }
    var metric by rememberSaveable(review.startMs) { mutableStateOf(HikeMeasurementKind.TEMPERATURE) }
    val band = bands.find { it.kind == metric } ?: bands.firstOrNull()
    val controls: @Composable () -> Unit = {
        if (review.durationMs > 0) {
            ReviewTimeline(review, progress, selectedMs, player.playing, pins, band, onTime = player::seek, onToggle = {
                player.interrupted = true
                if (selectedMs >= review.endMs) player.time = review.startMs
                player.playing = !player.playing
            }) {
                player.seek(review.replaySeekTime(it))
            }
            if (!intro) {
                MemoryTools(bands, band, { metric = it }, rate, speedEnabled) { speed = it }
                if (chaptersEnabled) MemoryChapters(content.moments, selectedMs, player::seek)
            }
        }
    }
    val mapReadings: @Composable () -> Unit = {
        if (player.time != null || expanded) {
            val values = readings.mapNotNull { m ->
                val value = if (m.kind == HikeMeasurementKind.SPEED) review.replaySpeedAt(selectedMs) else m.near(selectedMs)
                value?.let { m.kind to it }
            }
            if (values.isNotEmpty()) {
                FlowRow(Modifier.testTag("review-map-readings").padding(8.dp).readingPanelSurface().padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((kind, value) in values) {
                        Text("${Fmt.num(value, kind.digits)} ${kind.unit}", style = MaterialTheme.typography.labelMedium, color = kind.color)
                    }
                }
            }
        }
    }
    val mapOverlay: @Composable BoxScope.() -> Unit = {
        FlowRow(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (route.lines.isNotEmpty()) ReviewSpeedScale(Modifier, wideTitle = true)
            stop?.let {
                Text(
                    "Стоянка · ${Fmt.duration(it.endMs - it.startMs)}",
                    Modifier.readingPanelSurface().padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.Warn,
                )
            }
        }
    }

    // Large text makes the overlaid readings taller. Keep enough space
    // between them and the scale without growing the regular-size map.
    val extra = (LocalDensity.current.fontScale - 1f).coerceIn(0f, 1.25f)
    // Keep the embedded camera and its gesture state under the fullscreen dialog.
    // Send scrub frames only to the visible map, then publish the final position on close.
    val inlineCursor = if (expanded) remember(route, completed) { cursor } else cursor
    Column(Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.TextFaint)) {
        TrackMap(
            emptyList(), marks, Modifier.fillMaxWidth().height(354.dp + 160.dp * extra),
            cursor = inlineCursor, onStopTap = player::seek, insideScrollablePage = true, onReviewExpand = { player.expanded = true },
            sharedBaseMap = baseMap, reviewOverlay = mapOverlay, reviewReadings = mapReadings,
        )
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(focus).padding(horizontal = 12.dp)) {
            if (review.durationMs > 0) {
                HorizontalDivider(color = Palette.Outline)
                controls()
            }

            HorizontalDivider(color = Palette.Outline)
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (route.lines.isNotEmpty()) {
                    RoutePinLegend(ReviewPin.START, "Старт")
                    if (completed) RoutePinLegend(ReviewPin.FINISH, "Финиш")
                    else RoutePinLegend(ReviewPin.LATEST, "Последняя точка")
                }
                if (route.stops.any { it.position != null }) RoutePinLegend(ReviewPin.STOP, "Стоянка > 10 мин")
                val style = MaterialTheme.typography.labelSmall
                if (bySteps) Text("Тонкая линия · по шагам", style = style, color = Palette.TextDim)
                if (estimated) Text("Пунктир · оценка без GPS", style = style, color = Palette.TextDim)
                if (hasMarks) Text("● Метки", style = style, color = Palette.TextDim)
            }
        }
    }

    if (expanded) {
        val ruler = rememberRuler()
        LaunchedEffect(ruler.active) { if (ruler.active && player.playing) player.seek(player.time) }
        Dialog(onDismissRequest = { if (ruler.active) ruler.close() else player.expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Palette.Bg).statusBarsPadding().navigationBarsPadding().padding(10.dp)) {
                TrackMap(
                    emptyList(), marks, Modifier.fillMaxWidth().weight(1f).readingPanelSurface(accent = Palette.TextFaint),
                    cursor = cursor, onStopTap = player::seek, onReviewExpand = { player.expanded = false }, expandedReview = true,
                    sharedBaseMap = baseMap, reviewOverlay = mapOverlay,
                    reviewReadings = mapReadings, ruler = ruler,
                )
                controls()
            }
        }
    }
}

@Composable
internal fun ReviewSpeedScale(modifier: Modifier, wideTitle: Boolean = false) {
    val style = MaterialTheme.typography.labelSmall
    val width = with(LocalDensity.current) { (124.dp * fontScale).coerceAtMost(if (wideTitle) 240.dp else 164.dp) }
    Column(
        modifier.width(width).readingPanelSurface(accent = Palette.TextFaint).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(if (!wideTitle && LocalDensity.current.fontScale > 1.25f) "Скорость,\nкм/ч" else "Скорость, км/ч", style = style, color = Palette.Text)
        Box(Modifier.fillMaxWidth().height(5.dp).background(
            Brush.horizontalGradient(listOf(reviewSpeedColor(2.0), reviewSpeedColor(4.0), reviewSpeedColor(6.0))), CircleShape,
        ))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (speed in listOf("2", "4", "6")) Text(speed, style = style, color = Palette.TextDim)
        }
    }
}

// The recorder timestamps points and marks to seconds. A Float slider can put
// 90% of a 9 h recording 1 ms early. Prefer an exact second only if it maps
// back to the very same slider value. Neighbouring positions stay distinct.
internal fun HikeReview.replaySeekTime(fraction: Float): Long? {
    if (fraction >= 1f) return null
    if (!(fraction > 0f) || durationMs <= 0L) return startMs
    val time = startMs + (fraction.toDouble() * durationMs).roundToLong()
    val second = (time / 1000.0).roundToLong() * 1000L
    return if (second in startMs..endMs && ((second - startMs).toDouble() / durationMs).toFloat() == fraction)
        second else time
}

private val timelineDayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))

@Composable
private fun ReviewTimeline(
    review: HikeReview, progress: Float, selectedMs: Long,
    playing: Boolean, pins: ReplayPins?, band: MemoryBand?, onTime: (Long) -> Unit, onToggle: () -> Unit, onChange: (Float) -> Unit,
) {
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
    var clock by rememberSaveable(review.startMs) { mutableStateOf(false) }
    fun openTime() {
        onTime(selectedMs)
        clock = true
    }
    if (clock) {
        ReplayClockSheet(review.startMs, review.endMs, selectedMs, zone, close = { clock = false }, pins = pins) {
            onTime(it)
            clock = false
        }
    }
    val stops = remember(review) {
        review.stops.mapNotNull { stop ->
            val start = maxOf(stop.startMs, review.startMs)
            val end = minOf(stop.endMs, review.endMs)
            if (start >= end) null else {
                val from = (start - review.startMs).toDouble() / review.durationMs
                val to = (end - review.startMs).toDouble() / review.durationMs
                from.toFloat() to to.toFloat()
            }
        }
    }

    // Reserve a full date even on the first of the month so dragging across midnight
    // never changes the mapping from finger position to time.
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val sample = if (crossesMidnight) "30 сент · 23:59" else "23:59"
    val labelWidth = with(LocalDensity.current) { measurer.measure(sample, style).size.width.toDp() + 2.dp }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("review-timeline")) {
        val separateTime = maxWidth < 48.dp + 120.dp + 28.dp + labelWidth
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ReviewPlayButton(playing, onToggle)
                ReviewScrubber(progress, selectedLabel, stops, onChange, Modifier.weight(1f), band)
                if (!separateTime) ReplayClockButton(selectedLabel, labelWidth, ::openTime)
            }
            if (separateTime) ReplayClockButton(selectedLabel, null, ::openTime)
        }
    }
}

@Composable
private fun ReviewPlayButton(playing: Boolean, onToggle: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val label = if (playing) "Пауза воспроизведения" else "Воспроизвести маршрут"
    Box(
        Modifier.size(48.dp).semantics { contentDescription = label }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        // Keep the entire target, with only a small pixel glyph at rest.
        Canvas(Modifier.size(28.dp)) {
            val ink = if (pressed || focused) Palette.Text else Palette.Geo
            if (pressed || focused) drawRect(Palette.Geo.copy(alpha = .14f))
            if (focused) drawRect(Palette.Geo, style = Stroke(1.dp.toPx()))
            // Snap the shared edges of the pixel rows to avoid hairline seams.
            val step = 14.dp.toPx() / 9
            fun x(i: Float) = (center.x + i * step).roundToInt().toFloat()
            fun y(i: Int) = (center.y + (i - 4.5f) * step + if (pressed) 1.dp.toPx() else 0f).roundToInt().toFloat()
            if (playing) {
                val bar = Size(x(4f) - x(1.5f), y(9) - y(0))
                drawRect(ink, Offset(x(-4f), y(0)), bar)
                drawRect(ink, Offset(x(1.5f), y(0)), bar)
            } else {
                for (i in 0..8) {
                    val width = x(6f - 2 * kotlin.math.abs(i - 4)) - x(-3f)
                    drawRect(ink, Offset(x(-3f), y(i)), Size(width, y(i + 1) - y(i)))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewScrubber(
    progress: Float, label: String, stops: List<Pair<Float, Float>>,
    onChange: (Float) -> Unit, modifier: Modifier, band: MemoryBand? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val dragging by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    Slider(
        progress, onChange, modifier.heightIn(min = 48.dp).semantics {
            contentDescription = "Время на треке"
            stateDescription = label
        },
        interactionSource = interaction,
        thumb = {
            Canvas(Modifier.size(14.dp)) {
                val active = dragging || pressed || focused
                val radius = if (active) 6.dp.toPx() else 4.5.dp.toPx()
                drawCircle(Palette.Bg, radius + 1.dp.toPx())
                drawCircle(if (active) Palette.Text else Palette.Geo, radius)
            }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(if (band == null) 5.dp else 16.dp)) {
                if (size.width <= 0f) return@Canvas
                if (band != null) {
                    drawMemoryBand(band, stops, state.value)
                    return@Canvas
                }
                val start = Offset(0f, center.y)
                val end = Offset(size.width, center.y)
                val thickness = 3.dp.toPx()
                drawLine(Palette.Bg, start, end, size.height, cap = StrokeCap.Round)
                drawLine(Palette.Outline, start, end, thickness, cap = StrokeCap.Round)
                val played = state.value
                if (played > 0f) {
                    drawLine(Palette.Geo, start, Offset(size.width * played, center.y), thickness, cap = StrokeCap.Round)
                }
                for ((from, to) in stops) {
                    if (from >= played) continue
                    val left = Offset(size.width * from, center.y)
                    val right = Offset(size.width * minOf(to, played), center.y)
                    drawLine(Palette.Warn, left, right, thickness)
                }
            }
        },
    )
}

@Composable
internal fun RoutePinLegend(pin: ReviewPin, label: String, style: TextStyle = MaterialTheme.typography.labelSmall) {
    val icon = remember(pin) { reviewPinBitmap(pin).asImageBitmap() }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Text(label, style = style, color = Palette.TextDim)
    }
}

/** Геометрия воспроизведения для снимков на JVM, где нативная подложка MapLibre недоступна. */
@Composable
internal fun ReplayMapPreview(
    cursor: HikeMapCursor,
    modifier: Modifier,
    liveMarker: MapPositionPin? = null,
    bottomOverlayPx: Int = 0,
    goalPlan: HikeGoalPlan = HikeGoalPlan(),
    marks: List<Mark> = emptyList(),
    topOverlayPx: Int = 0,
    ruler: MapRuler? = null,
) {
    val icons = remember { ReviewPin.entries.associateWith { reviewPinBitmap(it).asImageBitmap() } }
    val goalIcons = remember(cursor.liveMap) {
        if (cursor.liveMap) GoalIcon.entries.flatMap { icon ->
            listOf(false, true).map { active -> (icon to active) to goalIconBitmap(icon, active).asImageBitmap() }
        }.toMap() else emptyMap()
    }
    val markIcons = remember { MapMarkIcon.entries.associateWith { it.bitmap().asImageBitmap() } }
    val geoMarks = remember(marks) {
        marks.filter { it.hasMapPosition() }.map { ReplayPoint(it.tsUtcMs, it.lat!!, it.lon!!) to it.pinIcon() }
    }
    val reference = remember(cursor.route, liveMarker?.point, goalPlan.goals, geoMarks) {
        cursor.route.lines.flatMap { it.points }.ifEmpty {
            cursor.route.stops.mapNotNull { stop -> stop.position?.let { ReplayPoint(stop.startMs, it.lat, it.lon) } }
        }.let { points ->
            (points + listOfNotNull(liveMarker?.point)).ifEmpty {
                geoMarks.map { it.first } + goalPlan.goals.map { ReplayPoint(0, it.lat, it.lon) }
            }
        }
    }
    var frameSize by remember { mutableStateOf(IntSize.Zero) }
    val inset = with(LocalDensity.current) { reviewMapInset.toPx() }
    val view = remember(reference, frameSize, topOverlayPx, bottomOverlayPx, inset) {
        if (reference.isEmpty()) null else PreviewFrame(reference, frameSize.width, frameSize.height,
            topOverlayPx, bottomOverlayPx, inset)
    }
    val taps = if (ruler?.active == true && view != null) Modifier.pointerInput(view, ruler) {
        detectTapGestures { view.tap(it, ruler) }
    } else Modifier
    Canvas(modifier.testTag("replay-ground").background(reviewMapGround).onSizeChanged { frameSize = it }.then(taps)) {
        if (view == null || view.scale <= 0) return@Canvas
        fun position(p: ReplayPoint) = view.position(p)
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
        if (!cursor.liveMap) cursor.route.endPoint?.let { pin(it, cursor.endPin) }
        geoMarks.forEach { (point, icon) ->
            if (point.tsMs <= cursor.timeMs) {
                val at = position(point)
                drawImage(markIcons.getValue(icon),
                    dstOffset = IntOffset((at.x - 14.dp.toPx()).roundToInt(), (at.y - 36.dp.toPx()).roundToInt()),
                    dstSize = IntSize(28.dp.roundToPx(), 36.dp.roundToPx()), filterQuality = FilterQuality.High)
            }
        }
        val active = goalPlan.activeId
        val iconSize = GOAL_ICON_DP.dp.roundToPx()
        goalPlan.goals.sortedBy { it.id == active }.forEach { goal ->
            val at = position(ReplayPoint(0, goal.lat, goal.lon))
            drawImage(
                goalIcons.getValue(goal.icon to (goal.id == active)),
                dstOffset = IntOffset((at.x - iconSize / 2f).roundToInt(), (at.y - iconSize / 2f).roundToInt()),
                dstSize = IntSize(iconSize, iconSize), filterQuality = FilterQuality.High,
            )
        }
        liveMarker?.let { pin(it.point, it.kind) }
        val dots = ruler?.points.orEmpty().map { position(ReplayPoint(0, it.lat, it.lon)) }
        dots.zipWithNext { a, b ->
            drawLine(Palette.Bg, a, b, 5.dp.toPx())
            drawLine(Palette.Warn, a, b, 2.5.dp.toPx())
        }
        dots.forEach { at ->
            drawCircle(Palette.Warn, 7.5.dp.toPx(), at)
            drawCircle(Palette.Bg, 5.dp.toPx(), at)
        }
    }
}

// The JVM map uses the same fitted Mercator frame for drawing and for test taps.
internal class PreviewFrame(
    reference: List<ReplayPoint>, width: Int, height: Int, top: Int, bottom: Int, inset: Float,
) {
    private val first = reference.first()
    private val originY = mercatorY(first.lat)
    private fun x(p: ReplayPoint) = Math.toRadians(longitudeDelta(first.lon, p.lon))
    private fun y(p: ReplayPoint) = originY - mercatorY(p.lat)
    private val minX = reference.minOf(::x)
    private val maxX = reference.maxOf(::x)
    private val minY = reference.minOf(::y)
    private val maxY = reference.maxOf(::y)
    private val visibleHeight = height - bottom - top
    val scale = minOf((width - 2 * inset) / (maxX - minX).coerceAtLeast(1e-10),
        (visibleHeight - 2 * inset) / (maxY - minY).coerceAtLeast(1e-10))
    private val cx = width / 2.0 - (minX + maxX) / 2 * scale
    private val cy = top + visibleHeight / 2.0 - (minY + maxY) / 2 * scale

    fun position(p: ReplayPoint) = Offset((cx + x(p) * scale).toFloat(), (cy + y(p) * scale).toFloat())

    fun tap(p: Offset, ruler: MapRuler) {
        if (scale <= 0) return
        val mercator = originY - (p.y - cy) / scale
        ruler.tap(Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(mercator))),
            first.lon + Math.toDegrees((p.x - cx) / scale))
    }
}
