package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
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
        roomy && hasGap -> 8.dp
        roomy -> 10.dp
        hasGap -> 4.dp
        else -> 5.dp
    }
    val scroll = rememberScrollState()
    val critical = issues.any { it.critical }
    // A new recording failure or lost link must be visible even when details were open.
    LaunchedEffect(critical, live) {
        if (critical || !live) scroll.scrollTo(0)
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(contentPadding)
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
            stopped = stopped, quiet = critical || !live, onOpenChart = charts)
        DeviceReadings(st, live, paused, lifecycle?.phase, charts)
        WeatherPanel(vm)
        val totals = remember(track, from, end) {
            from?.let { reviewAltitude(track, it, end, includeSamples = false) }
        }
        val cadence = if (from != null && hike?.phase == HikeStateMsg.ACTIVE && st.recording)
            cadencePerMinute(track, from, st.timeUtcMs, st.steps) else null
        val average = activity?.takeIf { it.movingMs > 0 }?.speedKmh
        SensorReadouts(st, startPressure, live, totals, average, cadence, charts)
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
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.padding(end = 8.dp)) { Duration("В движении", activity.movingMs, Palette.Geo) }
            Duration("Стоянки", activity.stoppedMs, Palette.Warn)
        }
        ActivityBar(activity, gap, Modifier.fillMaxWidth().height(5.dp))
        if (gap > 0) {
            Text(unmeasuredLabel(gap, activity.shares(gap).third), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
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
    onOpenChart: ((Metric) -> Unit)?,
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
    val latestSample = track.lastOrNull { it.tempRaw.isFinite() }?.tsUtcMs
    val elapsedEnd = when (phase) {
        HikeStateMsg.ENDED -> lifecycle.endedAt.takeIf { it > 0 }?.times(1_000) ?: latestSample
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
    val windowEnd = if (showingLiveChart) maxOf(now, latestSample ?: now) else latestSample ?: now
    val earliest = hikeStart?.takeIf { it <= windowEnd } ?: track.firstOrNull { it.tempRaw.isFinite() }?.tsUtcMs ?: windowEnd
    val windowStart = maxOf(earliest, windowEnd - 6 * 3_600_000L)
    val recentTrack = remember(track, windowStart, windowEnd) { track.filter { it.tsUtcMs in windowStart..windowEnd } }
    val recent = remember(recentTrack) { recentTrack.filter { it.tempRaw.isFinite() }.map { it.tsUtcMs to it.tempRaw } }

    val glass = if (quiet) Modifier else homeGlass(sun, now, temp, live, forecast, st.env.humidity, climate)
    val chartAction = if (onOpenChart != null && recent.isNotEmpty()) {
        Modifier.clickable(role = Role.Button, onClickLabel = "График температуры") { onOpenChart(Metric.TEMP) }
    } else Modifier
    @Composable
    fun Chart(height: Dp) {
        LineChart(
            series = listOf(ChartSeries(recent, tempColor, "t")),
            modifier = Modifier.fillMaxWidth().height(height).then(chartAction).alpha(if (live) 1f else .62f),
            sun = sun, showAxes = false, interactive = false, showBackground = false,
            bands = remember(recentTrack) { chartBands(recentTrack).filter { it.restart } },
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

    @Composable
    fun Sun() {
        if (climate != null) {
            Text("График датчика", style = MaterialTheme.typography.labelMedium, color = Palette.Text)
        } else if (nextEvent != null) {
            val rising = nextEvent.kind == SunSchedule.Kind.SUNRISE
            val color = if (rising) Palette.Sunrise else Palette.SunsetSun
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (rising) Icons.Filled.WbSunny else Icons.Filled.WbTwilight, null, tint = color, modifier = Modifier.size(16.dp))
                Text("${if (rising) "Восход" else "Закат"} ${Fmt.time(nextEvent.timeMs)}",
                    style = MaterialTheme.typography.labelLarge, color = color)
            }
        }
    }

    val tall = LocalConfiguration.current.screenHeightDp >= 850
    BoxWithConstraints(
        Modifier.fillMaxWidth().testTag("climate-glass").recessedDisplay().then(glass)
            .padding(horizontal = 15.dp, vertical = if (tall) 14.dp else 11.dp),
    ) {
        // At large font sizes the chart and secondary readings need the full width.
        val wideReadings = maxWidth / LocalDensity.current.fontScale < 255.dp
        val showChart = recent.isNotEmpty()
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
                } else Column(Modifier.weight(1f)) {
                    HikeDisplayLabel(Icons.AutoMirrored.Filled.DirectionsWalk, if (wideReadings) "Путь" else "Пройдено")
                    HikeDisplayValue(
                        distance?.let { Fmt.num(it) } ?: "—",
                        reserve = "00,0", stale = !live, animate = false, unit = if (distance != null) "км" else "",
                    )
                    if (!wideReadings) {
                        Duration()
                        Spacer(Modifier.height(if (roomy) 18.dp else 12.dp))
                        HikeMotionReadout(pace.takeIf { distance != null }, stopped, paused)
                    }
                }
                Column(Modifier.weight(1f)) {
                    val label = when {
                        climate != null -> "Демо"
                        wideReadings -> "Датчик"
                        else -> "На приборе"
                    }
                    HikeDisplayLabel(Icons.Filled.Thermostat, label, description = "Температура")
                    HikeDisplayValue(
                        temp.takeIf { it.isFinite() }?.let { Fmt.signed(it).removePrefix("+") + "°" } ?: "—",
                        reserve = "−00,0°", stale = !live, animate = live && !paused && !quiet,
                    )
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
                    HikeMotionReadout(pace.takeIf { distance != null }, stopped, paused)
                }
                Sun()
                if (showChart) Chart(96.dp)
            }
        }
    }
}

@Composable
private fun HikeMotionReadout(pace: HikePace?, stopped: Long?, paused: Boolean) {
    if (paused) return
    val label = when {
        stopped != null -> "На стоянке"
        pace != null -> "Темп за ${paceDistance(pace.distanceMeters)}"
        else -> return
    }
    Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    val value = when {
        stopped != null -> if (stopped < 60_000) "< 1 мин" else Fmt.duration(stopped)
        pace != null -> Fmt.pace(pace.secondsPerKm)
        else -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = Palette.Text, fontWeight = FontWeight.SemiBold)
        if (stopped == null) {
            Text("мин/км", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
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
            ((availableWidth - unitWidth - 1f) / maxOf(reserveWidth, valueWidth).coerceAtLeast(1)).coerceIn(0.01f, 1f)
        }
        Text(
            digits,
            style = style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale),
            color = if (stale) Palette.TextDim else lerp(Palette.Text, Palette.Geo, 0.55f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun paceDistance(meters: Double): String = when {
    meters >= 3000 -> "3 км"
    meters >= 2950 -> "${Fmt.num(minOf(meters / 1000, 2.99), 2)} км"
    meters >= 1000 -> "${Fmt.num(meters / 1000)} км"
    else -> "${Fmt.num(meters, 0)} м"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRow(
    label: String, tag: String, icon: ImageVector, tint: Color, expanded: Boolean, onToggle: () -> Unit,
    primary: @Composable RowScope.() -> Unit, secondary: String?,
) {
    Row(
        Modifier.fillMaxWidth().testTag(tag).disclosure(expanded, label, onToggle)
            .padding(horizontal = 3.dp, vertical = 7.dp),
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
        Chevron(expanded)
    }
}

@Composable
private fun DeviceReadings(
    st: DeviceStatus, live: Boolean, paused: Boolean, phase: Int?, onOpenChart: ((Metric) -> Unit)?,
) {
    var gpsOpen by rememberSaveable { mutableStateOf(false) }
    var batteryOpen by rememberSaveable { mutableStateOf(false) }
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
            label = "GPS", tag = "home-gps", icon = Icons.Filled.SatelliteAlt, tint = color,
            expanded = gpsOpen, onToggle = { gpsOpen = !gpsOpen },
            secondary = hdop?.let { "HDOP ${Fmt.num(it)}" } ?: reason,
            primary = {
                Text("GPS: $title", Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, color = textColor)
                GpsSignalBars(snr)
            },
        )
        if (gpsOpen) {
            val note = when {
                !live -> "Свежие данные GPS появятся после подключения."
                paused -> "GPS выключен на время паузы."
                off && phase == HikeStateMsg.ENDED -> "GPS выключен после завершения похода."
                off && st.mode == PowerMode.CAMP -> "GPS выключен на время стоянки."
                off -> "Приёмник отключён. Координаты не обновляются."
                !accepted -> "Нет подтверждённой позиции GPS."
                hdop == null -> "Нет данных о расположении спутников."
                else -> "Чем ниже HDOP, тем лучше расположены спутники для расчёта позиции."
            }
            Text(note, Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp),
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
        HorizontalDivider(Modifier.padding(horizontal = 4.dp), color = Palette.Outline)
        DeviceRow(
            label = "Заряд прибора", tag = "home-battery",
            icon = if (live && known && power.charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
            tint = batteryColor, expanded = batteryOpen, onToggle = { batteryOpen = !batteryOpen },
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
        if (batteryOpen) {
            Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!live) Text("При последнем подключении", color = Palette.TextDim,
                    style = MaterialTheme.typography.labelMedium)
                val details = if (known) "Напряжение ${Fmt.num(power.voltage, 2)} В · Ток ${Fmt.num(power.currentMa, 0)} мА"
                    else "Нет показаний от датчика питания."
                Text(details, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                if (live && known) power.load?.let { load ->
                    load.averageMa?.let {
                        Text("Средний ток ${Fmt.num(it)} мА", style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                    }
                    val note = when (load.state) {
                        ForecastState.LEARNING -> "Нужна минута замеров после включения."
                        ForecastState.RISING -> "После стабилизации напряжения пересчитаем время."
                        ForecastState.READY -> if (power.hoursLeft >= 24 && !power.charging)
                            "При такой нагрузке хватит примерно на ${Fmt.num(power.hoursLeft, 0)} ч." else null
                        else -> null
                    }
                    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                }
                if (onOpenChart != null) {
                    TextButton(onClick = { onOpenChart(Metric.BATTERY) }) { Text("График заряда →") }
                }
            }
        }
    }
}

private fun Modifier.disclosure(open: Boolean, title: String, onClick: () -> Unit): Modifier =
    heightIn(min = 48.dp).semantics { stateDescription = if (open) "Развёрнуто" else "Свёрнуто" }
        .clickable(role = Role.Button, onClickLabel = if (open) "Свернуть" else "Раскрыть · $title", onClick = onClick)

@Composable
private fun Chevron(open: Boolean) {
    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null,
        Modifier.size(18.dp), tint = Palette.Geo)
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

private fun trendArrow(trend: Double): String = when {
    trend <= -1.0 -> "↘"
    trend >= 1.0 -> "↗"
    else -> "→"
}

private data class Reading(
    val title: String, val value: String, val unit: String, val tint: Color,
    val detail: String, val extra: String? = null, val metric: Metric? = null,
)

@Composable
private fun SensorReadouts(
    status: DeviceStatus, startPressure: Double?, live: Boolean, totals: AltitudeReview?,
    average: Double?, cadence: Int?, onOpenChart: ((Metric) -> Unit)?,
) {
    val env = status.env
    val gps = status.gps
    val trend = env.pressureTrend3h
    val dew = dewPointC(env.tempRaw, env.humidity)
    val altitude = env.relativeAltitudeM ?: altitudeFromStart(env.pressureHpa, startPressure)
    val gpsAltitude = gps.altGps?.takeIf { it.isFinite() && !gps.spoof && !gps.recovering }
    val moving = status.mode == PowerMode.MOVING
    var expanded by rememberSaveable { mutableStateOf(false) }
    val readings = listOf(
        Reading("Высота", Fmt.signed(altitude, 0), "м", Palette.Altitude,
            if (altitude.isFinite()) "От старта" else "Нет данных", gpsAltitude?.let { "GPS ≈${Fmt.num(it, 0)} м" } ?: "GPS —", Metric.ALTITUDE),
        Reading("Набор", totals?.ascentM?.let { Fmt.num(it, 0) } ?: "—", "м", Palette.Sunrise,
            totals?.descentM?.let { "Спуск ${Fmt.num(it, 0)} м" } ?: "Спуск —"),
        Reading("Давление", Fmt.num(env.pressureHpa, 0), "гПа", Palette.Pressure,
            if (trend.isFinite()) "${trendArrow(trend)} ${Fmt.signed(trend)} за 3 ч" else "Тренд неизвестен",
            if (trend <= -3.0) "Быстро падает" else null, Metric.PRESSURE),
        Reading("Влажность", Fmt.num(env.humidity, 0), "%", Palette.Humidity,
            dew?.let { "Точка росы ${Fmt.signed(it)}°" } ?: "Точка росы —", metric = Metric.HUMIDITY),
        Reading("Шаги", status.steps.toString(), "", Palette.Geo, cadence?.let { "$it шаг/мин" } ?: "— шаг/мин"),
        Reading("Скорость", Fmt.num(if (moving) gps.speedKmh else 0.0), "км/ч", Palette.Cold,
            average?.let { "Средняя ${Fmt.num(it)} км/ч" } ?: "Средняя —"),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().alpha(if (live) 1f else .78f)) {
        val width = maxWidth / LocalDensity.current.fontScale
        val roomy = LocalConfiguration.current.screenHeightDp >= 850 && width >= 326.dp
        val columns = when {
            width < 255.dp -> 1
            expanded || width < 326.dp -> 2
            else -> 3
        }
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val tileWidth = (maxWidth - 8.dp * (columns - 1)) / columns - 20.dp
        val digitStyle = MaterialTheme.typography.displayLarge.copy(fontSize = 36.sp)
        val unitStyle = MaterialTheme.typography.labelMedium
        Column {
            Row(Modifier.fillMaxWidth().testTag("home-sensors")
                .disclosure(expanded, "Показатели") { expanded = !expanded }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Показатели", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                if (width >= 200.dp) Text(if (expanded) "Свернуть" else "Детали", style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                Chevron(expanded)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (line in readings.chunked(columns)) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (item in line) {
                            val action = if (onOpenChart != null && item.metric != null) {
                                Modifier.clickable(role = Role.Button, onClickLabel = "Открыть график") {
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
                                    digitStyle.fontSize * (available / digits.coerceAtLeast(1)).coerceIn(.1f, 1f)
                                }
                                BigValue(item.value, unit, item.tint, size)
                                if (expanded) {
                                    Text(item.detail, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                                    item.extra?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim) }
                                }
                            }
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
                if (reconnecting) Palette.Warn else Palette.Geo,
                lit = reconnecting,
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
        }
        if (hardware && (scanError != null || !hasGadget) && onOpenGadget != null && link != LinkState.CONNECTED) {
            TextButton(onClick = onOpenGadget) { Text("Устройство →") }
        }
    }
}
