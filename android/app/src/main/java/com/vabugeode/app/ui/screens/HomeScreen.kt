package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.navigationFix
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import com.vabugeode.app.data.*
import com.vabugeode.app.model.*
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun HomeScreen(
    vm: AppViewModel,
    contentPadding: PaddingValues,
    issues: List<GadgetIssue> = emptyList(),
    onOpenGadget: (() -> Unit)? = null,
    onOpenChart: ((Metric) -> Unit)? = null,
) {
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val track by vm.repo.track.collectAsStateWithLifecycle()
    val sun by vm.sun.collectAsStateWithLifecycle()
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val firmwareConfirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val pending by vm.repo.lifecyclePending.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val scanError by scanner.error.collectAsStateWithLifecycle()
    val lifecycle by vm.repo.lifecycle.collectAsStateWithLifecycle()
    val pdrSettings by vm.pdrSettings.collectAsStateWithLifecycle()
    val startPressure = remember(track, start) { hikeStartPressure(track, start) }
    val live = fresh && link == LinkState.CONNECTED
    val st = status
    val roomy = LocalConfiguration.current.screenHeightDp >= 850 && LocalDensity.current.fontScale <= 1.15f

    val hike = lifecycle
    val from = start?.takeIf { it > 0 && hike?.phase != HikeStateMsg.IDLE && hike?.phase != HikeStateMsg.ERROR }
    val end = hike?.endedAt?.takeIf { hike.phase == HikeStateMsg.ENDED && it > 0 }
        ?.times(1000L) ?: Long.MAX_VALUE
    val activity = remember(track, from, end, pdrSettings.strideCm) {
        from?.let { measuredActivity(track, it, end, pdrSettings.strideCm / 100.0) }
    }
    // Оставляем место для подписи короткого пропуска выше панели навигации.
    val measuredUntil = if (end != Long.MAX_VALUE) end else track.lastOrNull()?.tsUtcMs
    val elapsed = if (from != null && measuredUntil != null) (measuredUntil - from).coerceAtLeast(0) else 0L
    val hasGap = activity != null && activity.knownMs < elapsed
    val spacing = when {
        roomy && hasGap -> 6.dp
        roomy -> 8.dp
        hasGap -> 4.dp
        else -> 5.dp
    }
    val scroll = rememberScrollState()
    val critical = issues.any { it.critical }
    // A new recording failure or lost link must be visible even after scrolling.
    LaunchedEffect(critical, live) {
        if (critical || !live) scroll.scrollTo(0)
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        if (roomy) Spacer(Modifier.height(4.dp))
        if (!live || st == null) {
            HomeConnectionStatus(
                link, st?.timeUtcMs, selectedId != null, source == Source.GADGET, scanError,
                onOpenGadget = onOpenGadget,
            )
        }
        if (st == null) {
            val beacon by vm.link.lastBeacon.collectAsStateWithLifecycle()
            beacon?.let {
                Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp)) {
                    SectionLabel("Маячок · ${Fmt.dateTime(it.seenAtMs)}")
                    Spacer(Modifier.height(6.dp))
                    BeaconReadings(it.beacon)
                }
            }
            WeatherPanel(vm)
            return@Column
        }
        val paused = firmwareConfirmed && vm.repo.supportsFullPause() &&
            lifecycle?.phase == HikeStateMsg.ACTIVE && !st.recording
        val stopped = if (st.recording && st.mode != PowerMode.MOVING) {
            remember(track, st.steps, st.timeUtcMs, st.mode) {
                stoppedDurationMs(track, st.steps, st.timeUtcMs)
                    ?.takeIf { it >= 300_000L || st.mode == PowerMode.CAMP && st.steps > 0 }
            }
        } else null
        val charts = onOpenChart?.takeIf { track.size >= 2 && lifecycle?.phase == HikeStateMsg.ACTIVE }
        if (live || pending || busy) {
            HikeControls(vm.repo, compactOnHome = true, issues = issues, onOpenGadget = onOpenGadget,
                atRest = stopped != null || st.mode == PowerMode.CAMP)
        }
        if (live && firmwareConfirmed && !vm.repo.supportsGpsPolicy2()) {
            Text("Для новой фильтрации GPS нужна прошивка 0.1.25 или новее.", color = Palette.Warn,
                style = MaterialTheme.typography.labelMedium)
        }
        val forecast by vm.weather.collectAsStateWithLifecycle()
        val simulation by vm.climate.collectAsStateWithLifecycle()
        val climate = simulation.takeIf { source == Source.EMULATOR }
        if (climate != null) {
            TextButton(onClick = { vm.climate.value = null }) {
                val name = climates.entries.firstOrNull { it.value == climate }?.key ?: "Свои условия"
                Text("Демо погоды · $name   ×   Выйти", color = Palette.Warn)
            }
        }
        HikeDisplay(st, track, sun, start, lifecycle, live, paused, pdrSettings.strideCm / 100.0, forecast, climate,
            stopped = stopped, quiet = critical || !live, onOpenChart = charts,
            device = vm.repo.currentTransport.key, allowGlance = !busy && !pending,
            startPressure = startPressure)
        DeviceReadings(st, live, paused, lifecycle?.phase)
        val totals = remember(track, from, end) {
            from?.let { reviewAltitude(track, it, end, includeSamples = false) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SensorReadouts(st, startPressure, live, totals, charts)
            WeatherPanel(vm)
        }
        if (activity != null && elapsed > 0) MotionSummary(activity, elapsed, live)
        Spacer(Modifier.height(4.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionSummary(activity: HikeActivity, elapsed: Long, live: Boolean) {
    val gap = (elapsed - activity.knownMs).coerceAtLeast(0)
    @Composable
    fun Duration(label: String, ms: Long, color: Color) {
        val time = Fmt.activityDuration(ms).removeSuffix(" 00 мин")
        Text(buildAnnotatedString {
            append("$label ")
            withStyle(SpanStyle(color = color)) { append(time.replace(' ', ' ')) }
        }, style = MaterialTheme.typography.labelLarge, color = Palette.Text)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 4.dp)
            .testTag("home-motion-summary").alpha(if (live) 1f else .78f),
        verticalArrangement = Arrangement.spacedBy(if (gap > 0) 4.dp else 7.dp),
    ) {
        if (activity.knownMs == 0L) {
            Text(NO_MOTION_DATA, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            return@Column
        }
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.padding(end = 8.dp)) { Duration("В движении", activity.movingMs, Palette.Geo) }
            Duration("Стоянки", activity.stoppedMs, Palette.Warn)
        }
        ActivityBar(activity, gap, Modifier.fillMaxWidth().height(6.dp))
        if (gap > 0) {
            Text(motionGapLabel(gap, activity.shares(gap).third), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
}

@Composable
private fun HikeDisplay(
    st: DeviceStatus,
    track: List<TrackPoint>,
    sun: SunSchedule?,
    startMs: Long?,
    lifecycle: HikeStateMsg?,
    live: Boolean,
    paused: Boolean,
    strideMeters: Double,
    forecast: Weather.Forecast?,
    climate: Climate?,
    stopped: Long?,
    quiet: Boolean,
    device: String?,
    allowGlance: Boolean,
    onOpenChart: ((Metric) -> Unit)?,
    startPressure: Double?,
) {
    val now = st.timeUtcMs
    val temp = climate?.temperature?.toDouble() ?: st.env.tempRaw
    val tempColor = if (temp < 2) Palette.Cold else Palette.Temp
    val nextEvent = listOfNotNull(
        sun?.next(SunSchedule.Kind.SUNSET, now), sun?.next(SunSchedule.Kind.SUNRISE, now),
    ).minByOrNull { it.timeMs }
    val phase = lifecycle?.phase
    val idle = phase == HikeStateMsg.IDLE
    val hikeStart = startMs?.takeIf { it > 0 && phase != HikeStateMsg.IDLE && phase != HikeStateMsg.ERROR }
    val showLight = !quiet && climate == null
    // В экономном режиме гасим подсветку, но оставляем шкалу дня и ночи.
    val arc = if (live && climate == null && st.timeSynced != false) homeSkyInterval(sun, now) else null
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("home-panel", 0) }
    var selected by remember(prefs) { mutableStateOf(savedDial(prefs.all["dial"] as? String)) }
    val metric = if (climate == null) selected else Metric.TEMP
    val accent = if (metric == Metric.TEMP) tempColor else metric.color
    val paceSeries = remember(track, metric, strideMeters) {
        if (metric == Metric.PACE) paceTrace(track, strideMeters) else null
    }
    val latestSample = remember(track, metric, startPressure) {
        if (metric == Metric.PACE) track.lastOrNull()?.tsUtcMs else track.lastOrNull { metric.value(it, startPressure).isFinite() }?.tsUtcMs
    }
    val elapsedEnd = when (phase) {
        HikeStateMsg.ENDED -> lifecycle.endedAt.takeIf { it > 0 }?.times(1_000)
            ?: track.lastOrNull { it.tempRaw.isFinite() }?.tsUtcMs
        HikeStateMsg.RECOVERY -> track.lastOrNull()?.tsUtcMs
        else -> now
    }
    val elapsed = hikeStart?.let { start -> elapsedEnd?.takeIf { it >= start }?.minus(start) }
    val elapsedLabel = elapsed?.let {
        val dayMs = 86_400_000L
        when {
            it < 60_000L -> "${it / 1000} с"
            it < dayMs -> Fmt.duration(it)
            else -> "${it / dayMs} д ${Fmt.hikeClock(it % dayMs)}"
        }
    } ?: "—"
    val distance = st.distanceKm.takeIf {
        (hikeStart != null || st.recording && phase == null) && it.isFinite() && it >= 0
    }
    val pace = remember(track, strideMeters) { movingPace(track, strideMeters) }
    val showingLiveChart = live && !paused && st.recording
    val walkStart = remember(track, strideMeters) { walkStartMs(track, strideMeters) }
    val walking = walkStart?.let { since ->
        val last = track.last().tsUtcMs
        (now - maxOf(since, hikeStart ?: since)).takeIf {
            showingLiveChart && st.mode != PowerMode.CAMP && stopped == null &&
                now - last in 0..MAX_SAMPLE_GAP_MS && st.steps >= track.last().steps && it >= 0
        }
    }
    val windowEnd = if (showingLiveChart) maxOf(now, latestSample ?: now) else latestSample ?: now
    val earliest = hikeStart?.takeIf { it <= windowEnd }
        ?: (if (paceSeries != null) track.firstOrNull() else track.firstOrNull { metric.value(it, startPressure).isFinite() })
            ?.tsUtcMs ?: windowEnd
    val windowStart = maxOf(earliest, windowEnd - (if (paceSeries != null) 1 else 6) * 3_600_000L)
    val recentTrack = remember(track, windowStart, windowEnd) {
        track.filter { it.tsUtcMs in windowStart..windowEnd }
    }
    val recent = remember(recentTrack, metric, startPressure, paceSeries) {
        paceSeries?.samples?.inWindow(windowStart, windowEnd) ?: recentTrack.mapNotNull { p -> metric.value(p, startPressure).takeIf { it.isFinite() }?.let { p.tsUtcMs to it } }
    }
    val lastPace = if (paceSeries != null) recent.lastOrNull() else null
    val currentPace = lastPace?.takeIf {
        showingLiveChart && st.mode != PowerMode.CAMP && it.first == latestSample && stopped == null && windowEnd - it.first <= MAX_SAMPLE_GAP_MS
    }
    val dialValue = if (metric == Metric.PACE) currentPace?.second ?: Double.NaN else metric.homeValue(st, startPressure)
    val restarts = remember(recentTrack) { chartBands(recentTrack).filter { it.restart } }
    val glance = Modifier.glanceAction(
        device, hikeStart,
        allowGlance && !quiet && live && !paused && phase == HikeStateMsg.ACTIVE && st.recording,
        distance, elapsed, stopped, pace,
    )
    // A paused device may omit environmental measurements. Keep the last
    // recorded conditions on the glass without changing the displayed readings.
    val lastAir = if (paused && hikeStart != null && (!temp.isFinite() || !st.env.humidity.isFinite())) {
        remember(track, hikeStart) {
            track.lastOrNull { it.tsUtcMs >= hikeStart && (it.tempRaw.isFinite() || it.humidity.isFinite()) }
        }?.takeIf { it.tsUtcMs <= now }
    } else null
    val glass = if (quiet) Modifier else homeGlass(
        sun, now, if (temp.isFinite()) temp else lastAir?.tempRaw ?: Double.NaN, live, forecast,
        if (st.env.humidity.isFinite()) st.env.humidity else lastAir?.humidity ?: Double.NaN, climate,
    )
    val motion = showLight && finishMotion()
    val reflection = if (showLight) homeLight(arc) else Modifier
    val chartAction = if (onOpenChart != null && (recent.isNotEmpty() || paceSeries != null)) {
        val label = if (metric == Metric.TEMP) "График температуры" else "Открыть график · " + metric.title
        Modifier.testTag("home-chart").quietClick(label) { onOpenChart(metric) }
    } else Modifier
    @Composable
    fun Chart(height: Dp) {
        if (paceSeries != null) {
            val change = currentPace?.let { paceSeries.changeAt(it.first) }
            val label = when {
                currentPace != null -> change ?: "Темп движения"
                lastPace != null -> "В " + Fmt.time(lastPace.first) + " · " + metric.reading(lastPace.second)
                else -> "Пока нет темпа"
            }
            HeaderLabel(label, MaterialTheme.typography.labelMedium, Palette.TextDim,
                Modifier.fillMaxWidth().then(if (recent.isEmpty()) chartAction else Modifier))
            if (recent.isEmpty()) return
        }
        LineChart(
            series = listOf(ChartSeries(recent, accent, metric.title)),
            sampleBreaks = paceSeries?.starts.orEmpty(),
            modifier = Modifier.fillMaxWidth().height(if (paceSeries != null) height - 18.dp else height).then(chartAction).alpha(if (live) 1f else .62f),
            sun = sun, showAxes = false, interactive = false, showBackground = false,
            bands = restarts, unit = metric.unit, digits = metric.digits,
            recentScale = RecentChartScale(
                windowStart, maxOf(windowEnd, windowStart + 1),
                if (showingLiveChart) "сейчас" else latestSample?.let(Fmt::time) ?: "—",
            ),
        )
    }

    @Composable
    fun Duration() {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Timer, "Длительность похода", tint = Palette.Geo, modifier = Modifier.size(16.dp))
            Text(elapsedLabel, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        }
    }

    var showDaylight by rememberSaveable(hikeStart) { mutableStateOf(false) }
    if (showDaylight) {
        val located = if (paused) sun != null && !st.gps.spoof && !st.gps.recovering else st.navigationFix() != null
        DaylightSheet(now, sun, pace.takeIf { distance != null },
            live && st.timeSynced != false && located && climate == null, paused = paused) { showDaylight = false }
    }

    @Composable
    fun Sun() {
        if (arc != null) return
        if (climate != null) {
            Text("График датчика", style = MaterialTheme.typography.labelMedium, color = Palette.Text)
        } else if (nextEvent != null) {
            val rising = nextEvent.kind == SunSchedule.Kind.SUNRISE
            val color = if (rising) Palette.Sunrise else Palette.SunsetSun
            Row(Modifier.testTag("daylight-open").quietClick("Открыть расчёт светового дня") { showDaylight = true },
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (rising) Icons.Filled.WbSunny else Icons.Filled.WbTwilight, null, tint = color, modifier = Modifier.size(16.dp))
                Text("${if (rising) "Восход" else "Закат"} ${Fmt.time(nextEvent.timeMs)}",
                    style = MaterialTheme.typography.labelLarge, color = color)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = color, modifier = Modifier.size(14.dp))
            }
        }
    }

    val tall = LocalConfiguration.current.screenHeightDp >= 850
    BoxWithConstraints(
        Modifier.fillMaxWidth().testTag("climate-glass").recessedDisplay().then(glass).then(reflection)
            .padding(horizontal = 15.dp, vertical = if (tall) 11.dp else 8.dp),
    ) {
        // At large font sizes the chart and secondary readings need the full width.
        val wideReadings = maxWidth / LocalDensity.current.fontScale < 255.dp
        val showChart = recent.isNotEmpty() || paceSeries != null
        val roomy = tall && !wideReadings
        val rule = Palette.Geo.copy(alpha = 0.17f)
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    drawLine(rule, Offset(center.x, 3.dp.toPx()), Offset(center.x, size.height - 3.dp.toPx()))
                },
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                if (idle) Column(Modifier.weight(1f).testTag("standby-time")) {
                    HikeDisplayLabel(Icons.Filled.Schedule, "Время", description = "Время на приборе")
                    HikeDisplayValue(
                        if (now > 0 && st.timeSynced != false) Fmt.time(now) else "—",
                        reserve = "00:00", stale = !live, animate = false,
                    )
                } else Column(Modifier.weight(1f).then(glance)) {
                    HikeDisplayLabel(Icons.AutoMirrored.Filled.DirectionsWalk, if (wideReadings) "Путь" else "Пройдено")
                    HikeDisplayValue(
                        distance?.let { Fmt.num(it) } ?: "—",
                        reserve = "00,0", stale = !live, animate = false, unit = if (distance != null) "км" else "",
                    )
                    if (!wideReadings) {
                        Duration()
                        Spacer(Modifier.height(if (roomy) 18.dp else 12.dp))
                        HikeMotionReadout(walking, stopped, paused)
                    }
                }
                Column(Modifier.weight(1f)) {
                    if (climate == null) {
                        HomeDial(metric, dialValue, accent, live, motion) {
                            selected = nextDial(selected)
                            prefs.edit().putString("dial", selected.name).apply()
                        }
                    } else {
                        HikeDisplayLabel(Icons.Filled.Thermostat, "Демо", description = "Температура")
                        HikeDisplayValue(
                            temp.takeIf { it.isFinite() }?.let { Fmt.signed(it).removePrefix("+") + "°" } ?: "—",
                            reserve = "−00,0°", stale = !live, animate = live && !quiet,
                        )
                    }
                    if (!wideReadings && !idle) {
                        Sun()
                        if (showChart) {
                            Spacer(Modifier.height(6.dp))
                            Chart(if (roomy) 88.dp else 69.dp)
                        }
                    }
                }
            }
            if (wideReadings || idle) {
                if (!idle) {
                    Duration()
                    HikeMotionReadout(walking, stopped, paused)
                }
                Sun()
                if (showChart) Chart(96.dp)
            }
            if (arc != null) HomeSolarArc(arc) { showDaylight = true }
        }
    }
}

@Composable
private fun HikeMotionReadout(walking: Long?, stopped: Long?, paused: Boolean) {
    if (paused) return
    val duration = stopped ?: walking ?: return
    Text(if (stopped != null) "На стоянке" else "Без остановки",
        style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    Text(if (duration < 60_000) "< 1 мин" else Fmt.duration(duration),
        style = MaterialTheme.typography.titleMedium, color = Palette.Text, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun HikeDisplayLabel(icon: ImageVector, label: String, description: String? = null) {
    Row(
        Modifier.heightIn(min = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, description, tint = Palette.Geo, modifier = Modifier.size(16.dp))
        SectionLabel(label)
    }
}

@Composable
internal fun HikeDisplayValue(
    value: String, reserve: String, animate: Boolean, unit: String = "", stale: Boolean = false, compact: Boolean = false,
) {
    val display = MaterialTheme.typography.displayLarge
    val style = if (compact) {
        val size = with(LocalDensity.current) { 50.dp.toSp() }
        display.copy(fontSize = size, lineHeight = size)
    } else display
    val unitStyle = MaterialTheme.typography.labelLarge.copy(color = Palette.TextDim)
    val unitText = if (unit.isNotEmpty()) "\u00A0$unit" else ""
    val measurer = rememberTextMeasurer()
    var previous by remember { mutableStateOf(value) }
    var changedDigits by remember { mutableStateOf(emptyList<Int>()) }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(value, animate) {
        val old = previous
        previous = value
        changedDigits = if (animate) value.indices.filter { value[it].isDigit() && old.getOrNull(it) != value[it] } else emptyList()
        glow.snapTo(if (changedDigits.isEmpty()) 0f else 1f)
        if (changedDigits.isNotEmpty()) glow.animateTo(0f, tween(380, easing = LinearOutSlowInEasing))
    }
    val brightness = if (animate && previous == value) glow.value else 0f
    val radius = with(LocalDensity.current) { 4.dp.toPx() }
    val digits = buildAnnotatedString {
        append(value)
        if (unitText.isNotEmpty()) withStyle(unitStyle.toSpanStyle()) { append(unitText) }
        if (brightness > 0f) {
            val highlight = SpanStyle(
                color = lerp(Palette.Text, Color.White, 0.55f * brightness),
                shadow = Shadow(Palette.Geo.copy(alpha = 0.2f + 0.55f * brightness), blurRadius = radius * (1 + brightness)),
            )
            changedDigits.forEach { addStyle(highlight, it, it + 1) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.CenterStart) {
        val availableWidth = constraints.maxWidth
        val scale = remember(measurer, style, availableWidth, reserve, value, unitText, unitStyle) {
            val unitWidth = if (unitText.isEmpty()) 0 else measurer.measure(unitText, unitStyle, maxLines = 1).size.width
            val reserveWidth = measurer.measure(reserve, style, maxLines = 1).size.width
            val valueWidth = measurer.measure(value, style, maxLines = 1).size.width
            ((availableWidth - unitWidth - 2f) / maxOf(reserveWidth, valueWidth).coerceAtLeast(1)).coerceIn(0.01f, 1f)
        }
        // Android 14+ scales large and small sp values differently. Apply the
        // measured ratio in pixels so even narrow columns keep their unit.
        val fittedStyle = if (scale == 1f) style else with(LocalDensity.current) {
            style.copy(
                fontSize = (style.fontSize.toPx() * scale).toSp(),
                lineHeight = (style.lineHeight.toPx() * scale).toSp(),
            )
        }
        Text(
            digits,
            style = fittedStyle,
            color = if (stale) Palette.TextDim else lerp(Palette.Text, Palette.Geo, 0.55f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRow(
    tag: String, icon: ImageVector, tint: Color,
    primary: @Composable RowScope.() -> Unit, secondary: String?,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 37.dp).testTag(tag).semantics(mergeDescendants = true) {}
            .padding(horizontal = 3.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        FlowRow(
            Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.padding(end = 6.dp).align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                content = primary,
            )
            if (secondary != null) {
                Text(secondary, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelLarge,
                    color = Palette.TextDim)
            }
        }
    }
}

@Composable
private fun DeviceReadings(st: DeviceStatus, live: Boolean, paused: Boolean, phase: Int?) {
    val g = st.gps
    val hasFix = g.fix == GpsFix.FIX_2D || g.fix == GpsFix.FIX_3D
    val accepted = live && !paused && hasFix && !g.spoof && !g.recovering &&
        (g.gpsPolicy < 2 || st.positionSource != PositionSource.NONE)
    val hasSatelliteData = accepted && g.satsUsed > 0
    val snr = if (hasSatelliteData) g.satellites.filter { it.used && it.snr > 0 }.map { it.snr }.average() else Double.NaN
    val hdop = g.hdop.takeIf { hasSatelliteData && it.isFinite() && it > 0 }
    val off = paused || g.fix == GpsFix.OFF
    val (color, title) = when {
        !live -> Palette.TextDim to "нет данных"
        off -> Palette.TextDim to "выключен"
        g.recovering -> Palette.Warn to "позиция проверяется"
        g.spoof -> Palette.Bad to "подозрение на подмену"
        g.fix == GpsFix.SEARCHING -> Palette.Warn to "ищет спутники"
        !hasSatelliteData -> Palette.Warn to "позиция проверяется"
        else -> Palette.Geo to "${g.satsUsed} ${satelliteWord(g.satsUsed)}"
    }
    val reason = when {
        !live || !off -> null
        paused || phase == HikeStateMsg.ENDED || phase == HikeStateMsg.IDLE || phase == HikeStateMsg.RECOVERY -> null
        st.mode == PowerMode.CRITICAL -> "Критический заряд"
        !st.recording -> "Запись не идёт"
        st.mode == PowerMode.ECONOMY -> "Экономия заряда"
        else -> null
    }
    val power = st.power
    val known = power.batteryKnown && power.percent in 0..100
    val batteryColor = when {
        !live || !known -> Palette.TextDim
        power.charging -> Palette.Battery
        power.percent < 5 -> Palette.Bad
        power.percent < 20 -> Palette.Warn
        else -> Palette.Battery
    }
    val textColor = if (live) Palette.Text else Palette.TextDim
    val space = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    Column(Modifier.fillMaxWidth()) {
        DeviceRow(
            tag = "home-gps", icon = Icons.Filled.SatelliteAlt, tint = color,
            secondary = hdop?.let { "HDOP ${Fmt.num(it)}" } ?: reason,
            primary = {
                Text("GPS: $title", Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, color = textColor)
                GpsSignalBars(snr)
            },
        )
        HorizontalDivider(Modifier.padding(horizontal = 4.dp), color = Palette.Outline)
        DeviceRow(
            tag = "home-battery",
            icon = if (live && known && power.charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
            tint = batteryColor,
            secondary = if (live && known) Fmt.batteryRunTime(power) else null,
            primary = {
                val charge = when {
                    !known -> "Заряд неизвестен"
                    !live -> "Последний заряд: ${power.percent} %"
                    else -> "Заряд: ${power.percent} %"
                }
                Text(charge, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, color = textColor)
                if (known && space >= 340f) {
                    Meter(power.percent / 100f, batteryColor, Modifier.width(if (space < 375f) 32.dp else 46.dp),
                        height = 7.dp, segments = 6)
                }
            },
        )
    }
}

private fun satelliteWord(count: Int): String = when {
    count % 100 in 11..14 -> "спутников"
    count % 10 == 1 -> "спутник"
    count % 10 in 2..4 -> "спутника"
    else -> "спутников"
}

@Composable
private fun GpsSignalBars(snr: Double) {
    val level = when {
        !snr.isFinite() -> 0
        snr >= 34 -> 3
        snr >= 24 -> 2
        else -> 1
    }
    val tint = if (level == 3) Palette.Good else Palette.Warn
    Canvas(Modifier.size(width = 18.dp, height = 15.dp).semantics {
        contentDescription = if (level == 0) "Уровень сигнала недоступен" else "Уровень сигнала $level из 3"
    }) {
        val bar = size.width / 4
        val stroke = 1.dp.toPx()
        for (i in 0..2) {
            val height = size.height * (i + 1) / 3
            val origin = Offset(i * (size.width - bar) / 2, size.height - height)
            if (i < level) drawRect(tint, origin, Size(bar, height))
            else drawRect(
                Palette.TextFaint.copy(alpha = 0.65f), origin + Offset(stroke / 2, stroke / 2),
                Size(bar - stroke, height - stroke), style = Stroke(stroke),
            )
        }
    }
}

private data class Reading(
    val title: String, val value: String, val unit: String, val tint: Color, val metric: Metric? = null,
)

@Composable
private fun SensorReadouts(
    status: DeviceStatus, startPressure: Double?, live: Boolean, totals: AltitudeReview?,
    onOpenChart: ((Metric) -> Unit)?,
) {
    val env = status.env
    val altitude = env.relativeAltitudeM ?: altitudeFromStart(env.pressureHpa, startPressure)
    val speed = if (status.mode == PowerMode.MOVING) status.gps.speedKmh else 0.0
    val readings = listOf(
        Reading("Высота", Fmt.signed(altitude, 0), "м", Palette.Altitude, Metric.ALTITUDE),
        Reading("Набор", totals?.ascentM?.let { Fmt.num(it, 0) } ?: "—", "м", Palette.Sunrise),
        Reading("Скорость", Fmt.num(speed), "км/ч", Palette.Cold),
        Reading("Шаги", status.steps.toString(), "", Palette.Geo),
        Reading("Влажность", Fmt.num(env.humidity, 0), "%", Palette.Humidity, Metric.HUMIDITY),
        Reading("Давление", Fmt.num(env.pressureHpa, 0), "гПа", Palette.Pressure, Metric.PRESSURE),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().alpha(if (live) 1f else .78f)) {
        val width = maxWidth / LocalDensity.current.fontScale
        val roomy = LocalConfiguration.current.screenHeightDp >= 850 && width >= 326.dp
        val columns = when {
            width < 255.dp -> 1
            width < 308.dp -> 2
            else -> 3
        }
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val tileWidth = (maxWidth - 8.dp * (columns - 1)) / columns - 20.dp
        val digitStyle = MaterialTheme.typography.displayLarge.copy(fontSize = 36.sp)
        val unitStyle = MaterialTheme.typography.labelMedium
        Column(Modifier.testTag("home-sensors"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Показатели", Modifier.padding(start = 4.dp, top = 2.dp),
                color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            for (line in readings.chunked(columns)) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (item in line) {
                        val action = if (onOpenChart != null && item.metric != null) {
                            Modifier.frameAction(item.tint, "Открыть график") {
                                onOpenChart(item.metric)
                            }
                        } else Modifier
                        Column(Modifier.weight(1f).fillMaxHeight().readingPanelSurface().then(action)
                            .semantics(mergeDescendants = true) {}.padding(horizontal = 10.dp, vertical = if (roomy) 11.dp else 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.title.uppercase(), Modifier.weight(1f), color = Palette.TextDim,
                                    style = MaterialTheme.typography.labelMedium)
                                if (item.metric != null && onOpenChart != null) {
                                    Icon(Icons.AutoMirrored.Filled.ShowChart, null, Modifier.size(15.dp), tint = item.tint)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            val unit = item.unit.takeUnless { item.value == "—" }.orEmpty()
                            // Reserve the full suffix before fitting long counts and signed elevations.
                            val size = remember(measurer, digitStyle, unitStyle, tileWidth, item.value, unit) {
                                val suffix = if (unit.isEmpty()) 0f else {
                                    measurer.measure(unit, unitStyle, maxLines = 1).size.width + with(density) { 4.dp.toPx() }
                                }
                                val available = with(density) { tileWidth.toPx() } - suffix - 2f
                                val digits = measurer.measure(item.value, digitStyle, maxLines = 1).size.width
                                val scale = (available / digits.coerceAtLeast(1)).coerceIn(.1f, 1f)
                                with(density) { (digitStyle.fontSize.toPx() * scale).toSp() }
                            }
                            BigValue(item.value, unit, item.tint, size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeConnectionStatus(
    link: LinkState,
    statusTimeMs: Long?,
    hasGadget: Boolean,
    hardware: Boolean,
    scanError: String?,
    onOpenGadget: (() -> Unit)? = null,
) {
    val reconnecting = hasGadget && link != LinkState.CONNECTED && scanError == null
    val open = onOpenGadget?.takeIf { hardware && (scanError != null || !hasGadget) && link != LinkState.CONNECTED }
    val stackAction = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 340
    val title = when {
        !hasGadget -> "Устройство не выбрано"
        link == LinkState.CONNECTED -> "Ожидаем свежие показания"
        scanError != null -> "Нет связи"
        else -> "Переподключаемся…"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            SignalLamp(
                Palette.Warn,
                lit = reconnecting || link == LinkState.CONNECTED,
                pulsing = reconnecting,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (statusTimeMs != null && statusTimeMs > 0) {
                Text(
                    "Последние данные · ${Fmt.dayMonth(statusTimeMs)}, ${Fmt.time(statusTimeMs)}",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
            when {
                !hasGadget -> Text("Выберите прибор для подключения.", style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
                link != LinkState.CONNECTED && scanError != null ->
                    Text(scanError, style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
                reconnecting && hardware ->
                    Text("На приборе нажмите любую кнопку.", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            if (stackAction && open != null) TextButton(onClick = open) { Text("Устройство →") }
        }
        if (!stackAction && open != null) TextButton(onClick = open) { Text("Устройство →") }
    }
}
