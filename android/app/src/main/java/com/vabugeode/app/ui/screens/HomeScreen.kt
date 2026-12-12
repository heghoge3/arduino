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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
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
        if (live || pending || busy) {
            HikeControls(vm.repo, compactOnHome = true, issues = issues, onOpenGadget = onOpenGadget)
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
                Text("Камера · $name   ×   Выключить", color = Palette.Warn)
            }
        }
        HikeDisplay(st, track, sun, start, lifecycle, live, paused, pdrSettings.strideCm / 100.0, forecast, climate,
            standby = vm.takeIf { lifecycle?.phase == HikeStateMsg.IDLE && companionVisible() })
        Column {
            GpsSummary(st, live, paused, lifecycle?.phase)
            BatterySummary(st.power, live)
        }
        WeatherPanel(vm)
        val hike = lifecycle
        val from = start?.takeIf { it > 0 && hike?.phase != HikeStateMsg.IDLE && hike?.phase != HikeStateMsg.ERROR }
        val end = hike?.endedAt?.takeIf { hike.phase == HikeStateMsg.ENDED && it > 0 }
            ?.times(1000L) ?: Long.MAX_VALUE
        val totals = remember(track, from, end) {
            from?.let { reviewAltitude(track, it, end, includeSamples = false) }
        }
        val average = remember(track, from, end, pdrSettings.strideCm) {
            from?.let { averageMovingKmh(track, it, end, pdrSettings.strideCm / 100.0) }
        }
        val cadence = if (from != null && hike?.phase == HikeStateMsg.ACTIVE && st.recording)
            cadencePerMinute(track, from, st.timeUtcMs, st.steps) else null
        SensorReadouts(st, startPressure, live, totals, average, cadence)
        Spacer(Modifier.height(8.dp))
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
    standby: AppViewModel?,
) {
    val now = st.timeUtcMs
    val temp = climate?.temperature?.toDouble() ?: st.env.tempRaw
    val tempColor = if (temp < 2) Palette.Cold else Palette.Temp
    val nextEvent = listOfNotNull(
        sun?.next(SunSchedule.Kind.SUNSET, now), sun?.next(SunSchedule.Kind.SUNRISE, now),
    ).minByOrNull { it.timeMs }
    val phase = lifecycle?.phase
    val hikeStart = startMs?.takeIf { it > 0 && phase != HikeStateMsg.IDLE && phase != HikeStateMsg.ERROR }
    val latestSample = track.lastOrNull { it.tempRaw.isFinite() }?.tsUtcMs
    val elapsedEnd = when (phase) {
        HikeStateMsg.ENDED -> lifecycle.endedAt.takeIf { it > 0 }?.times(1_000) ?: latestSample
        HikeStateMsg.RECOVERY -> latestSample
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
    val stopped = if (st.recording && st.mode != PowerMode.MOVING) {
        remember(track, st.steps, now) { stoppedDurationMs(track, st.steps, now) }
            ?.takeIf { it >= 300_000L || st.mode == PowerMode.CAMP && st.steps > 0 }
    } else null
    val showingLiveChart = live && !paused && st.recording
    val windowEnd = if (showingLiveChart) maxOf(now, latestSample ?: now) else latestSample ?: now
    val earliest = hikeStart?.takeIf { it <= windowEnd } ?: track.firstOrNull { it.tempRaw.isFinite() }?.tsUtcMs ?: windowEnd
    val windowStart = maxOf(earliest, windowEnd - 6 * 3_600_000L)
    val recentTrack = remember(track, windowStart, windowEnd) { track.filter { it.tsUtcMs in windowStart..windowEnd } }
    val recent = remember(recentTrack) { recentTrack.filter { it.tempRaw.isFinite() }.map { it.tsUtcMs to it.tempRaw } }

    val distanceWidth = 0.5f
    val gutter = 20.dp
    val rule = Palette.Geo.copy(alpha = 0.17f)
    Row(
        Modifier.fillMaxWidth().testTag("climate-glass").recessedDisplay()
            .then(homeGlass(sun, now, temp, live, forecast, st.env.humidity, climate))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .drawBehind {
                val x = (size.width - gutter.toPx()) * distanceWidth + gutter.toPx() / 2
                drawLine(rule, Offset(x, 3.dp.toPx()), Offset(x, size.height - 3.dp.toPx()))
            },
        horizontalArrangement = Arrangement.spacedBy(gutter),
    ) {
        if (standby != null) {
            StandbyEyes(standby, Modifier.weight(distanceWidth).height(138.dp).align(Alignment.CenterVertically))
        } else Column(Modifier.weight(distanceWidth)) {
            HikeDisplayLabel(Icons.AutoMirrored.Filled.DirectionsWalk, "Пройдено")
            HikeDisplayValue(
                distance?.let { Fmt.num(it) } ?: "—",
                reserve = "00,0", stale = !live, animate = false, unit = if (distance != null) "км" else "",
            )
            HikeMotionReadout(pace.takeIf { distance != null }, stopped, paused)
            Row(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Timer, "Длительность похода", tint = Palette.TextDim, modifier = Modifier.size(14.dp))
                Text(
                    elapsedLabel, style = MaterialTheme.typography.labelLarge, color = Palette.TextDim,
                    maxLines = 1, softWrap = false,
                )
            }
            if (!live) {
                Text(
                    if (now > 0) "Было в ${Fmt.time(now)}" else "Нет свежих данных", Modifier.padding(top = 5.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.Warn,
                )
            }
        }
        Column(Modifier.weight(1f - distanceWidth)) {
            HikeDisplayLabel(Icons.Filled.Thermostat, if (climate == null) "Температура" else "В камере")
            HikeDisplayValue(
                temp.takeIf { it.isFinite() }?.let { Fmt.signed(it).removePrefix("+") + "°" } ?: "—",
                reserve = "−00,0°", stale = !live, animate = live && !paused,
            )
            if (climate != null) {
                Text("Замеры похода ↓", style = MaterialTheme.typography.labelMedium, color = Palette.Text)
            } else if (nextEvent != null) {
                val rising = nextEvent.kind == SunSchedule.Kind.SUNRISE
                val color = if (rising) Palette.Sunrise else Palette.SunsetSun
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (rising) Icons.Filled.WbSunny else Icons.Filled.WbTwilight, null, tint = color, modifier = Modifier.size(14.dp))
                    Text(
                        "${if (rising) "Восход" else "Закат"} ${Fmt.time(nextEvent.timeMs)}",
                        style = MaterialTheme.typography.labelMedium, color = color,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            LineChart(
                series = listOf(ChartSeries(recent, tempColor, "t")),
                modifier = Modifier.fillMaxWidth().height(88.dp).alpha(if (live) 1f else .62f),
                sun = sun, showAxes = false, interactive = false, showBackground = false,
                bands = remember(recentTrack) { chartBands(recentTrack).filter { it.restart } },
                recentScale = RecentChartScale(
                    windowStart, maxOf(windowEnd, windowStart + 1),
                    if (showingLiveChart) "сейчас" else latestSample?.let(Fmt::time) ?: "—",
                ),
            )
        }
    }
}

@Composable
private fun HikeMotionReadout(pace: HikePace?, stopped: Long?, paused: Boolean) {
    val label = when {
        paused -> "Запись на паузе"
        stopped != null -> "Остановка"
        pace != null -> "Темп за ${paceDistance(pace.distanceMeters)}"
        else -> "Темп"
    }
    Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    if (!paused) {
        val value = when {
            stopped != null -> if (stopped < 60_000) "< 1 мин" else Fmt.duration(stopped)
            pace != null -> Fmt.pace(pace.secondsPerKm)
            else -> "—"
        }
        Text(
            buildAnnotatedString {
                append(value)
                if (stopped == null && pace != null) {
                    withStyle(MaterialTheme.typography.labelMedium.toSpanStyle().copy(color = Palette.TextDim)) {
                        append("\u00a0мин/км")
                    }
                }
            },
            style = MaterialTheme.typography.titleLarge, color = Palette.Text, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun HikeDisplayLabel(icon: ImageVector, label: String) {
    Row(
        Modifier.heightIn(min = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Palette.Geo, modifier = Modifier.size(16.dp))
        SectionLabel(label)
    }
}

@Composable
internal fun HikeDisplayValue(value: String, reserve: String, animate: Boolean, unit: String = "", stale: Boolean = false) {
    val style = MaterialTheme.typography.displayLarge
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

@Composable
private fun GpsSummary(st: DeviceStatus, live: Boolean, paused: Boolean, phase: Int?) {
    val g = st.gps
    val hasFix = g.fix == GpsFix.FIX_2D || g.fix == GpsFix.FIX_3D
    val accepted = live && !paused && hasFix && !g.spoof && !g.recovering &&
        (g.gpsPolicy < 2 || st.positionSource != PositionSource.NONE)
    val hasSatelliteData = accepted && g.satsUsed > 0
    val snr = if (hasSatelliteData) g.satellites.filter { it.used && it.snr > 0 }.map { it.snr }.average() else Double.NaN
    val hdop = g.hdop.takeIf { hasSatelliteData && it.isFinite() && it > 0 }?.let { Fmt.num(it) } ?: "—"
    val (color, title) = when {
        !live -> Palette.TextDim to "нет связи"
        paused -> Color.Gray to "выключен — пауза"
        g.fix == GpsFix.OFF -> {
            val reason = when {
                phase == HikeStateMsg.ENDED -> "поход завершён"
                phase == HikeStateMsg.IDLE -> null
                phase == HikeStateMsg.RECOVERY -> "запись прервана"
                st.mode == PowerMode.CRITICAL -> "критический заряд"
                !st.recording -> "запись не идёт"
                st.mode == PowerMode.CAMP -> "привал"
                st.mode == PowerMode.ECONOMY -> "экономия заряда"
                else -> null
            }
            Color.Gray to ("выключен" + (reason?.let { " — $it" } ?: ""))
        }
        g.recovering -> Palette.Warn to "позиция проверяется"
        g.spoof -> Palette.Bad to "подозрение на подмену"
        g.fix == GpsFix.SEARCHING -> Palette.Warn to "ищет спутники"
        !accepted -> Palette.Warn to "позиция проверяется"
        else -> Palette.Geo to "${g.satsUsed} ${satelliteWord(g.satsUsed)}"
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 30.dp).padding(horizontal = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.SatelliteAlt, null, tint = color, modifier = Modifier.size(18.dp))
        Text("GPS: $title", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        GpsSignalBars(snr)
        Text("HDOP $hdop", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1)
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

private fun trendArrow(trend: Double): String = when {
    trend <= -1.0 -> "↘"
    trend >= 1.0 -> "↗"
    else -> "→"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatterySummary(power: PowerState, live: Boolean) {
    val known = power.batteryKnown && power.percent in 0..100
    val color = when {
        !live || !known -> Palette.TextDim
        power.charging -> Palette.Battery
        power.percent < 5 -> Palette.Bad
        power.percent < 20 -> Palette.Warn
        else -> Palette.Battery
    }
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 30.dp).padding(horizontal = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            Modifier.heightIn(min = 30.dp).padding(end = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (power.charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
                null, Modifier.size(18.dp), tint = color)
            Text(if (known) "Заряд: ${power.percent} %" else "Заряд: —",
                style = MaterialTheme.typography.labelLarge, color = if (live) Palette.Text else Palette.TextDim)
            if (known) Meter(power.percent / 100f, color, Modifier.width(48.dp), height = 6.dp, segments = 6)
        }
        if (known) {
            Text(if (live) Fmt.batteryRunTime(power) else "Последний замер",
                Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.labelMedium, color = if (live) Palette.TextDim else Palette.Warn)
        }
    }
}

@Composable
private fun SensorReadouts(
    status: DeviceStatus, startPressure: Double?, live: Boolean, totals: AltitudeReview?,
    average: Double?, cadence: Int?,
) {
    val env = status.env
    val gps = status.gps
    val trend = env.pressureTrend3h
    val dew = dewPointC(env.tempRaw, env.humidity)
    val altitude = env.relativeAltitudeM ?: altitudeFromStart(env.pressureHpa, startPressure)
    val gpsAltitude = gps.altGps?.takeIf { it.isFinite() && !gps.spoof && !gps.uncertain }
    val moving = status.mode == PowerMode.MOVING
    val row = Modifier.height(IntrinsicSize.Min)
    val spacing = Arrangement.spacedBy(8.dp)

    Column(
        Modifier.fillMaxWidth().alpha(if (live) 1f else .72f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(row, horizontalArrangement = spacing) {
            StatTile(
                Icons.Filled.Landscape, "Высота", Fmt.signed(altitude, 0), "м", Palette.Altitude,
                Modifier.weight(1f).fillMaxHeight(),
                sub = if (altitude.isFinite()) "от старта" else "",
                sub2 = gpsAltitude?.let { "GPS ≈${Fmt.num(it, 0)} м" } ?: "GPS —",
            )
            StatTile(
                Icons.Filled.TrendingUp, "Набор", totals?.ascentM?.let { Fmt.num(it, 0) } ?: "—",
                if (totals?.ascentM != null) "м" else "", Palette.Sunrise,
                Modifier.weight(1f).fillMaxHeight(),
                sub = totals?.descentM?.let { "Спуск ${Fmt.num(it, 0)} м" } ?: "Спуск —",
            )
        }
        Row(row, horizontalArrangement = spacing) {
            StatTile(
                Icons.Filled.Speed, "Давление", Fmt.num(env.pressureHpa, 0), "гПа", Palette.Pressure,
                Modifier.weight(1f).fillMaxHeight(),
                sub = if (trend.isFinite()) "${trendArrow(trend)} ${Fmt.signed(trend)} за 3 ч" else "",
                sub2 = if (trend <= -3.0) "к непогоде" else "",
                subColor = Palette.Pressure,
            )
            StatTile(
                Icons.Filled.WaterDrop, "Влажность", Fmt.num(env.humidity, 0), "%", Palette.Humidity,
                Modifier.weight(1f).fillMaxHeight(),
                sub = dew?.let { "Точка росы ${Fmt.signed(it)}°" } ?: "Точка росы —",
            )
        }
        Row(row, horizontalArrangement = spacing) {
            StatTile(
                Icons.AutoMirrored.Filled.DirectionsWalk, "Шаги", status.steps.toString(), "", Palette.Geo,
                Modifier.weight(1f).fillMaxHeight(), sub = cadence?.let { "$it шаг/мин" } ?: "— шаг/мин",
            )
            StatTile(
                Icons.Filled.Speed, "Скорость", Fmt.num(if (moving) gps.speedKmh else 0.0), "км/ч", Palette.Cold,
                Modifier.weight(1f).fillMaxHeight(),
                sub = average?.let { "Средняя ${Fmt.num(it)} км/ч" } ?: "Средняя —",
            )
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
                !hasGadget -> Text("Откройте вкладку «Устройство», чтобы подключиться.", style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
                link != LinkState.CONNECTED && scanError != null ->
                    Text(scanError, style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
                reconnecting && hardware ->
                    Text("Для подключения нажмите любую кнопку на устройстве.", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        if (hardware && (scanError != null || !hasGadget) && onOpenGadget != null && link != LinkState.CONNECTED) {
            TextButton(onClick = onOpenGadget) { Text("Устройство →") }
        }
    }
}
