package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.sameAltitudeSource
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LocalLabRequest
import com.vabugeode.app.ui.lab.labOn
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.*

private enum class TrailTint(
    val title: String, val unit: String, val colors: List<Color>, val reading: (TrailFix) -> Double,
) {
    SPEED("Скорость", "км/ч", listOf(Palette.Cold, Palette.Humidity, Palette.Warn), { it.speed }),
    ALT("Высота", "м", listOf(Palette.Pressure, Palette.Humidity, Palette.Altitude), { it.height }),
    TEMP("Темп., °C", "°C", listOf(Palette.Cold, Palette.Warn, Palette.Sunset), { it.point.tempRaw }),
}

private class TrailScale(val mode: TrailTint, route: TerrainRoute) {
    private val values = route.fixes.map(mode.reading).filter(Double::isFinite)
    val min = values.minOrNull() ?: Double.NaN
    val max = values.maxOrNull() ?: Double.NaN
    val valid = values.isNotEmpty()
    val colorRamp = if (max == min) List(3) { mode.colors[1] } else mode.colors
    fun color(fix: TrailFix): Color {
        val n = mode.reading(fix)
        if (!n.isFinite()) return Palette.TextFaint
        if (min == max) return mode.colors[1]
        val v = (48 * ((n - min) / (max - min))).roundToInt().coerceIn(0, 48) / 48f
        return if (v < .5f) lerp(mode.colors[0], mode.colors[1], v * 2)
        else lerp(mode.colors[1], mode.colors[2], v * 2 - 1)
    }
}

private class TrailPlot(
    private val route: TerrainRoute, private val size: Size, pad: Float, focus: TrailFix?,
) {
    val pxPerM = min(
        (size.width - 2 * pad).coerceAtLeast(1f) / (route.east - route.west).coerceAtLeast(20f),
        (size.height - 2 * pad).coerceAtLeast(1f) / (route.north - route.south).coerceAtLeast(20f),
    ) * if (focus == null) 1f else 3f
    private val x = focus?.east ?: (route.east + route.west) / 2
    private val y = focus?.north ?: (route.north + route.south) / 2
    fun xy(p: TrailFix) = Offset(size.width / 2 + (p.east - x) * pxPerM, size.height / 2 - (p.north - y) * pxPerM)
    fun closest(position: Offset): TrailFix? = route.fixes.asSequence().filter {
        val p = xy(it)
        p.x in 0f..size.width && p.y in 0f..size.height
    }.minByOrNull { (xy(it) - position).getDistanceSquared() }
}

@Composable
internal fun TerrainMap(
    vm: AppViewModel,
    padding: PaddingValues,
    baseMap: @Composable (PaddingValues) -> Unit,
) {
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    TerrainMapPane(padding, start, baseMap) {
        val track by vm.repo.track.collectAsStateWithLifecycle()
        val route by produceState<TerrainRoute?>(null, track) {
            value = withContext(Dispatchers.Default) { terrainRoute(track, start) }
        }
        route
    }
}

@Composable
internal fun TerrainMapPane(
    padding: PaddingValues, start: Long?, baseMap: @Composable (PaddingValues) -> Unit,
    route: @Composable () -> TerrainRoute?,
) {
    val trace = labOn(LabFeature.MAP_TRAIL)
    val tint = labOn(LabFeature.MAP_COLOR)
    val profile = labOn(LabFeature.MAP_PROFILE)
    val ruler = labOn(LabFeature.MAP_RULER)
    if (!trace && !tint && !profile && !ruler) {
        baseMap(padding)
        return
    }
    val request = LocalLabRequest.current
    val modes = rememberSaveableStateHolder()
    var street by rememberSaveable { mutableStateOf(false) }
    var measuring by rememberSaveable(start) { mutableStateOf(false) }
    LaunchedEffect(request) {
        when (request?.feature) {
            LabFeature.MAP_TRAIL, LabFeature.MAP_COLOR, LabFeature.MAP_PROFILE, LabFeature.MAP_RULER -> {
                street = false
                measuring = request.feature == LabFeature.MAP_RULER
            }
            else -> Unit
        }
    }

    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TerrainChoice(listOf("Трек", "Карта"), if (street) 1 else 0, Modifier.weight(1f), tag = "mode") { street = it == 1 }
            if (ruler && !street) {
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { measuring = !measuring },
                    modifier = Modifier.testTag("lab-terrain-ruler").semantics {
                        contentDescription = "Измерить отрезок трека между двумя точками"
                        selected = measuring
                    },
                ) { Text(if (measuring) "Закрыть А–Б" else "Отрезок А–Б", color = if (measuring) Palette.Warn else Palette.Geo) }
            }
        }
        if (street) {
            modes.SaveableStateProvider("map") { baseMap(PaddingValues(0.dp)) }
        } else {
            key(start) {
                val data = route()
                if (data == null || data.fixes.size < 2) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(if (data == null) "Строим трек…" else "Ждём две связанные точки маршрута",
                            color = Palette.TextDim, textAlign = TextAlign.Center)
                    }
                } else {
                    modes.SaveableStateProvider("trace") {
                        TerrainMapContent(data, trace, tint, profile, ruler && measuring)
                    }
                }
            }
        }
    }
}

@Composable
private fun TerrainMapContent(
    route: TerrainRoute, trace: Boolean, tint: Boolean, profile: Boolean, measuring: Boolean,
) {
    var time by rememberSaveable { mutableStateOf<Long?>(null) }
    var timeA by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingA by rememberSaveable { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(TrailTint.SPEED) }
    val a = route.fixes[route.nearest(timeA ?: route.start)]
    val b = route.fixes[route.nearest(time ?: route.end)]
    val activeA = measuring && editingA
    val selected = if (activeA) a else b
    val index = route.nearest(selected.time)
    val scale = remember(route, mode, tint) { if (tint) TrailScale(mode, route) else null }
    val heightScale = remember(profile, route) { if (profile) TrailScale(TrailTint.ALT, route) else null }
    val request = LocalLabRequest.current
    LaunchedEffect(request) {
        if (request?.feature == LabFeature.MAP_COLOR) mode = TrailTint.TEMP
    }
    LaunchedEffect(measuring, trace) {
        playing = false
        if (!trace) zoom = false
        if (measuring) {
            zoom = false
            editingA = false
            if (timeA == null) timeA = route.start
            if (a.time == b.time) time = route.end
        }
    }
    val currentRoute by rememberUpdatedState(route)
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        onStopOrDispose { playing = false }
    }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        val initial = time?.takeIf { it < route.end } ?: route.start
        val finish = route.end
        val step = ((finish - route.start) / 260).coerceAtLeast(1)
        var at = initial
        while (at < finish) {
            val latest = currentRoute
            time = latest.fixes[latest.nearest(at)].time
            delay(65)
            at += step
        }
        time = null
        playing = false
    }
    fun pick(ts: Long) {
        playing = false
        if (activeA) timeA = ts else time = ts
    }
    fun scrub(f: Float) = pick(route.fixes[route.nearest(route.start + ((route.end - route.start) * f.coerceIn(0f, 1f).toDouble()).roundToLong())].time)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val chartHeight = (maxHeight - (if (tint) 78.dp else 0.dp) - (if (profile) 93.dp else 12.dp) -
            (if (measuring) 246.dp else 135.dp)).coerceIn(186.dp, 520.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (scale != null) {
                TerrainChoice(TrailTint.entries.map { it.title }, mode.ordinal, accent = mode.colors.last(), tag = "tint") {
                    mode = TrailTint.entries[it]
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (scale.valid) {
                        Text(Fmt.num(scale.min), style = MaterialTheme.typography.labelMedium, color = scale.colorRamp.first())
                        Spacer(Modifier.weight(1f).padding(horizontal = 8.dp).height(4.dp)
                            .background(Brush.horizontalGradient(scale.colorRamp)))
                        Text(Fmt.num(scale.max) + " " + mode.unit, style = MaterialTheme.typography.labelMedium, color = scale.colorRamp.last())
                    } else Text("Нет замеров", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                }
            }
            RoutePanel(route, scale, selected, a.takeIf { measuring }, b, zoom, trace,
                Modifier.fillMaxWidth().height(chartHeight), onZoom = { zoom = !zoom }, onPick = ::pick)
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(if (selected.bySteps) "По шагам" else "GPS", if (selected.bySteps) Palette.Pdr else Palette.Geo)
                if (route.gaps > 0) Label("Разрывы · ${route.gaps}", Palette.Warn)
                if (route.hasSteps) Label("Пунктир · шаги", Palette.Pdr)
            }
            if (measuring) {
                TerrainChoice(listOf("А  " + Fmt.time(a.time), "Б  " + Fmt.time(b.time)), if (activeA) 0 else 1, accent = Palette.Warn, tag = "pin") {
                    editingA = it == 0
                }
                val span = TrailMeasurement(a, b)
                val diff = span.altitudeChange?.let { Fmt.signed(it, 0) + " м" } ?: "—"
                val along = span.along?.let { (if (span.pathApproximate) "≈" else "") + formatMetres(it) } ?: "Разрыв"
                Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.Warn).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        Readout("Напрямую", (if (span.approximate) "≈" else "") + formatMetres(span.metres), Palette.Warn)
                        Readout("По линии трека", along, if (span.along == null) Palette.TextDim else Palette.Geo)
                    }
                    Row {
                        Readout("Время", Fmt.clock(span.duration), Palette.Text)
                        Readout("Перепад А → Б", diff, Palette.Altitude)
                    }
                }
            }

            if (heightScale != null) {
                if (heightScale.valid) ProfileStrip(route, heightScale, selected, if (measuring) listOf(a, b) else emptyList(), ::scrub)
                else Label("Нет замеров высоты")
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (trace && !measuring) {
                    IconButton(onClick = { playing = !playing }) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) "Пауза" else "Проиграть трек", tint = Palette.Temp)
                    }
                }
                IconButton(enabled = index > 0, onClick = { pick(route.fixes[index - 1].time) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущая точка")
                }
                TextButton(
                    onClick = { pick(if (index == route.fixes.lastIndex) route.start else route.end) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = if (index == route.fixes.lastIndex) "К началу" else "К концу" },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(Fmt.timeSec(selected.time), color = Palette.Text, style = MaterialTheme.typography.titleSmall)
                }
                IconButton(enabled = index < route.fixes.lastIndex, onClick = { pick(route.fixes[index + 1].time) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующая точка")
                }
            }
            if (heightScale?.valid != true) {
                Slider(route.fraction(selected.time), ::scrub, Modifier.fillMaxWidth().semantics { contentDescription = "Время на треке" })
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Readout("Скорость", reading(selected.speed, " км/ч"), Palette.Geo)
                Readout("От старта", reading(selected.height, " м", 0), Palette.Altitude)
                Readout("На приборе", reading(selected.point.tempRaw, "°"), Palette.Temp)
            }
        }
    }
}

private fun reading(value: Double, unit: String, digits: Int = 1) =
    if (value.isFinite()) Fmt.num(value, digits) + unit else "—"

private fun formatMetres(value: Double) = when {
    value >= 1000 -> Fmt.num(value / 1000, 2) + " км"
    value in .01..0.99 -> Fmt.num(value, 1) + " м"
    else -> Fmt.num(value, 0) + " м"
}

@Composable
private fun Label(text: String, color: Color = Palette.TextDim) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = color)
}

@Composable
private fun RowScope.Readout(title: String, value: String, color: Color) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, textAlign = TextAlign.Center)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, textAlign = TextAlign.Center)
    }
}

private val northInk = Color(0xFFA9D7EC)

@Composable
private fun RoutePanel(
    route: TerrainRoute, scale: TrailScale?, selected: TrailFix, a: TrailFix?, b: TrailFix,
    zoom: Boolean, trace: Boolean, modifier: Modifier, onZoom: () -> Unit, onPick: (Long) -> Unit,
) {
    val focus = selected.takeIf { zoom }
    val tap by rememberUpdatedState(onPick)
    val d = LocalDensity.current
    val pad = with(d) { 30.dp.toPx() }
    val markers = androidx.compose.ui.text.rememberTextMeasurer()
    val letter = MaterialTheme.typography.labelLarge.copy(color = Palette.Bg)
    val label = MaterialTheme.typography.labelMedium.copy(color = Palette.TextDim)
    Box(modifier.testTag("lab-terrain-trace").clip(RoundedCornerShape(8.dp)).readingPanelSurface()
        .semantics { contentDescription = "Схема трека. Выберите точку касанием" }
        .pointerInput(route, focus, pad) {
            detectTapGestures { point ->
                val plot = TrailPlot(route, Size(size.width.toFloat(), size.height.toFloat()), pad, focus)
                plot.closest(point)?.let { tap(it.time) }
            }
        },
    ) {
        // Keep geometry outside the scrub loop. Render each hue in one path.
        Spacer(Modifier.matchParentSize().drawWithCache {
            val plot = TrailPlot(route, size, pad, focus)
            val gps = linkedMapOf<Color, Path>()
            val steps = Path()
            val tracePath = Path()
            val first = plot.xy(route.fixes.first())
            var previous = first
            var lastColor: Color? = null
            route.fixes.forEach { fix ->
                val p = plot.xy(fix)
                if (fix.beginsSection) {
                    steps.moveTo(p.x, p.y)
                    tracePath.moveTo(p.x, p.y)
                    lastColor = null
                } else if (fix.bySteps) {
                    if (lastColor != Palette.Pdr) steps.moveTo(previous.x, previous.y)
                    steps.lineTo(p.x, p.y)
                    tracePath.moveTo(p.x, p.y)
                    lastColor = Palette.Pdr
                } else {
                    val ink = scale?.color(fix) ?: Palette.Geo
                    val path = gps.getOrPut(ink) { Path() }
                    if (lastColor != ink) path.moveTo(previous.x, previous.y)
                    path.lineTo(p.x, p.y)
                    tracePath.lineTo(p.x, p.y)
                    lastColor = ink
                }
                previous = p
            }
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glow = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val stepStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
            val tick = 24.dp.toPx()
            val maxBarM = 52.dp.toPx() / plot.pxPerM
            val order = 10.0.pow(floor(log10(maxBarM.toDouble())))
            val scaleM = when {
                maxBarM >= order * 5 -> order * 5
                maxBarM >= order * 2 -> order * 2
                else -> order
            }
            val scaleText = markers.measure(formatMetres(scaleM), label)
            val left = 10.dp.toPx()
            val right = left + scaleM.toFloat() * plot.pxPerM
            val bottom = size.height - left
            val bearing = markers.measure("С", label)
            onDrawBehind {
                // Screen grid, with an independent physical distance marker.
                var x = center.x % tick
                while (x <= size.width) {
                    drawLine(Palette.Outline.copy(.55f), Offset(x, 0f), Offset(x, size.height))
                    x += tick
                }
                var y = center.y % tick
                while (y <= size.height) {
                    drawLine(Palette.Outline.copy(.55f), Offset(0f, y), Offset(size.width, y))
                    y += tick
                }
                drawPath(tracePath, Palette.Geo.copy(alpha = .10f), style = glow)
                for ((color, path) in gps) drawPath(path, color, style = stroke)
                drawPath(steps, Palette.Pdr, style = stepStroke)
                drawCircle(Palette.Bg, 6.dp.toPx(), first)
                drawCircle(Palette.Good, 3.5.dp.toPx(), first)
                drawCircle(Palette.Bg, 6.dp.toPx(), previous)
                drawCircle(Palette.Temp, 3.5.dp.toPx(), previous)
                val centerX = 20.dp.toPx()
                val top = bearing.size.height + 6.dp.toPx()
                if (focus != null) {
                    // In close-up the line may pass behind either annotation.
                    val shade = Palette.Bg.copy(alpha = .85f)
                    val radius = CornerRadius(5.dp.toPx())
                    drawRoundRect(shade, Offset(6.dp.toPx(), 2.dp.toPx()),
                        Size(28.dp.toPx(), top + 19.dp.toPx()), radius)
                    drawRoundRect(shade, Offset(left - 5.dp.toPx(), bottom - scaleText.size.height - 8.dp.toPx()),
                        Size(max(right - left, scaleText.size.width.toFloat()) + 10.dp.toPx(),
                            scaleText.size.height + 14.dp.toPx()), radius)
                }
                drawText(bearing, topLeft = Offset(centerX - bearing.size.width / 2f, 4.dp.toPx()))
                drawLine(northInk, Offset(centerX, top), Offset(centerX, top + 16.dp.toPx()), 1.5.dp.toPx())
                for (dx in listOf(-1, 1)) {
                    drawLine(northInk, Offset(centerX, top), Offset(centerX + dx * 4.dp.toPx(), top + 7.dp.toPx()), 1.5.dp.toPx())
                }
                drawText(scaleText, topLeft = Offset(left, bottom - scaleText.size.height - 4.dp.toPx()))
                drawLine(northInk, Offset(left, bottom), Offset(right, bottom), 1.5.dp.toPx())
                for (axis in listOf(left, right)) {
                    drawLine(northInk, Offset(axis, bottom), Offset(axis, bottom - 4.dp.toPx()), 1.5.dp.toPx())
                }
            }
        })
        Canvas(Modifier.matchParentSize()) {
            val plot = TrailPlot(route, size, pad, focus)
            fun pin(fix: TrailFix, tag: String?, color: Color) {
                val p = plot.xy(fix)
                if (fix == selected) {
                    drawCircle(color.copy(.18f), 18.dp.toPx(), p)
                    drawCircle(color, 14.dp.toPx(), p, style = Stroke(1.dp.toPx()))
                }
                drawCircle(Palette.Bg, 10.dp.toPx(), p)
                if (tag != null) {
                    val text = markers.measure(tag, letter)
                    drawCircle(color, 9.dp.toPx(), p)
                    drawText(text, topLeft = p - Offset(text.size.width / 2f, text.size.height / 2f))
                } else {
                    drawCircle(color, 7.dp.toPx(), p)
                    drawCircle(Palette.Bg, 3.dp.toPx(), p)
                }
            }
            if (a == null) pin(selected, null, Palette.Text)
            else {
                drawLine(Palette.Warn, plot.xy(a), plot.xy(b), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
                if (a == selected) {
                    pin(b, "Б", Palette.Text)
                    pin(a, "А", Palette.Warn)
                } else {
                    pin(a, "А", Palette.Warn)
                    pin(b, "Б", Palette.Text)
                }
            }
        }
        if (trace && a == null) {
            TextButton(onClick = onZoom, modifier = Modifier.align(Alignment.TopEnd).testTag("lab-terrain-zoom")
                .semantics { contentDescription = if (zoom) "Показать весь маршрут" else "Увеличить в три раза" }) {
                Text(if (zoom) "Весь" else "×3", color = Palette.Geo,
                    modifier = if (zoom) Modifier.background(Palette.Bg.copy(.85f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 3.dp) else Modifier)
            }
        }
    }
}

@Composable
private fun ProfileStrip(
    route: TerrainRoute, scale: TrailScale, selected: TrailFix, pins: List<TrailFix>, scrub: (Float) -> Unit,
) {
    val fraction = route.fraction(selected.time)
    Box(Modifier.fillMaxWidth().padding(top = 5.dp).height(78.dp).clip(RoundedCornerShape(5.dp))
        .background(Palette.SurfaceHigh).testTag("lab-terrain-profile").scrubTerrain { p, s -> scrub(p.x / s.width.coerceAtLeast(1)) }
        .semantics {
            contentDescription = "Высота от старта по времени"
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            setProgress { f -> scrub(f); true }
        }) {
        Spacer(Modifier.matchParentSize().drawWithCache {
            val path = Path()
            val fill = Path()
            val low = scale.min
            val span = scale.max - low
            var started = false
            var end = 0f
            fun closeSection() {
                if (started) { fill.lineTo(end, size.height); fill.close() }
                started = false
            }
            var previous: TrailFix? = null
            for (p in route.fixes) {
                if (p.beginsSection || !p.height.isFinite() ||
                    previous?.let { !it.point.sameAltitudeSource(p.point) } == true) closeSection()
                previous = p
                if (!p.height.isFinite()) continue
                val x = route.fraction(p.time) * size.width
                val ratio = if (span == 0.0) .5f else ((p.height - low) / span).toFloat()
                val y = size.height * (.93f - .80f * ratio)
                if (started) {
                    path.lineTo(x, y)
                    fill.lineTo(x, y)
                } else {
                    path.moveTo(x, y)
                    fill.moveTo(x, size.height)
                    fill.lineTo(x, y)
                    started = true
                }
                end = x
            }
            closeSection()
            val brush = Brush.verticalGradient(listOf(Palette.Altitude.copy(.30f), Palette.Altitude.copy(.03f)))
            onDrawBehind {
                drawPath(fill, brush)
                drawPath(path, Palette.Altitude, style = Stroke(1.7.dp.toPx(), join = StrokeJoin.Round))
            }
        })
        Canvas(Modifier.matchParentSize()) {
            val x = fraction * size.width
            for (fix in pins) {
                val otherX = route.fraction(fix.time) * size.width
                drawLine(Palette.Warn, Offset(otherX, 0f), Offset(otherX, size.height), 1.5.dp.toPx())
            }
            drawLine(Palette.Text, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            if (selected.height.isFinite()) {
                val ratio = if (scale.max == scale.min) .5f else ((selected.height - scale.min) / (scale.max - scale.min)).toFloat()
                val pos = Offset(x, size.height * (.93f - .8f * ratio))
                drawCircle(Palette.Bg, 5.dp.toPx(), pos)
                drawCircle(Palette.Altitude, 3.dp.toPx(), pos)
            }
        }
    }
}

/** In the charts tab the measurement must have its own trusted fix.
 * Never move the marker to the other side of a gap. */
@Composable
internal fun ChartTracePosition(route: TerrainRoute, fix: TrailFix, onPick: (Long) -> Unit) {
    var zoom by remember { mutableStateOf(false) }
    RoutePanel(route, null, fix, null, fix, zoom, true,
        Modifier.fillMaxWidth().height(190.dp), onZoom = { zoom = !zoom }, onPick = onPick)
}
