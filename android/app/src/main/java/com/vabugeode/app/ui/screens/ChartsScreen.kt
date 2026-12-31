package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.data.hikeAltitude
import com.vabugeode.app.data.chartInsight
import com.vabugeode.app.data.hikeStartPressure
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.lab.LabFeature
import com.vabugeode.app.ui.lab.LocalLabRequest
import com.vabugeode.app.ui.lab.labOn
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.ChartBand
import com.vabugeode.app.ui.components.chartBands
import com.vabugeode.app.ui.components.dischargeSeries
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.ui.components.nightMinimumTemperature
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.ui.theme.Fonts


/** Показатели для графиков. */
enum class Metric(
    val title: String,
    val unit: String,
    val digits: Int,
    val color: Color,
    val value: (TrackPoint, Double?) -> Double,
) {
    TEMP("Температура", "°C", 1, Palette.Temp, { point, _ -> point.tempRaw }),
    PRESSURE("Давление", "гПа", 1, Palette.Pressure, { point, _ -> point.pressureHpa }),
    HUMIDITY("Влажность", "%", 0, Palette.Humidity, { point, _ -> point.humidity }),
    ALTITUDE("Высота от старта", "м", 0, Palette.Altitude, { point, startPressure ->
        point.hikeAltitude(startPressure)
    }),
    BATTERY("Заряд", "%", 0, Palette.Battery, { point, _ ->
        if (point.battPercent in 0..100 && point.battV in 0.5..6.0) point.battPercent.toDouble() else Double.NaN
    }),
}

private data class ChartPrompt(
    val title: String, val hint: String,
    val action: Pair<String, () -> Unit>? = null,
)

@Composable
fun ChartsScreen(
    vm: AppViewModel, contentPadding: PaddingValues, selected: Metric, onSelect: (Metric) -> Unit,
    onHome: () -> Unit, onDevice: () -> Unit, openAtTop: Int = 0,
) {
    val track by vm.repo.track.collectAsStateWithLifecycle()
    val sun by vm.sun.collectAsStateWithLifecycle()
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    if (track.size < 2) {
        val link by vm.repo.link.collectAsStateWithLifecycle()
        val stats by vm.repo.stats.collectAsStateWithLifecycle()
        val hike by vm.repo.lifecycle.collectAsStateWithLifecycle()
        val hikeKnown by vm.repo.lifecycleFresh.collectAsStateWithLifecycle()
        val firmwareKnown by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
        val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
        val status by vm.repo.status.collectAsStateWithLifecycle()
        val message = when {
            hikeKnown && hike?.phase == HikeStateMsg.IDLE ->
                ChartPrompt("Поход не начат", "Начните поход, чтобы увидеть графики.", "На главную" to onHome)
            hikeKnown && hike?.phase == HikeStateMsg.RECOVERY ->
                ChartPrompt("Поход прерван", "Продолжите запись или завершите поход.", "На главную" to onHome)
            hikeKnown && hike?.phase == HikeStateMsg.ENDED -> ChartPrompt(
                "Поход завершён",
                if (track.isEmpty()) "Нет замеров для графика." else "Один замер. Для графика нужны два.",
            )
            hikeKnown && hike?.phase == HikeStateMsg.ERROR ->
                ChartPrompt("Состояние похода неизвестно", "Проверьте диагностику прибора.", "К устройству" to onDevice)
            link == LinkState.CONNECTING -> ChartPrompt("Подключаем устройство", "Графики появятся после загрузки замеров.")
            link == LinkState.DISCONNECTED ->
                ChartPrompt("Нет связи", "Подключите прибор, чтобы получить замеры.", "К устройству" to onDevice)
            stats.syncing || !firmwareKnown -> ChartPrompt("Загружаем замеры", "Графики появятся после синхронизации.")
            start == null && !vm.repo.supportsLifecycle() ->
                ChartPrompt("Поход не начат", "Начните запись на устройстве.")
            start == null && !hikeKnown ->
                ChartPrompt("Проверяем состояние похода", "Ожидаем ответ устройства.")
            fresh && hikeKnown && hike?.phase == HikeStateMsg.ACTIVE && status?.recording == false && vm.repo.supportsFullPause() ->
                ChartPrompt("Запись на паузе", "Продолжите поход, чтобы получить новые замеры.", "На главную" to onHome)
            track.isEmpty() -> ChartPrompt("Ждём первый замер", "Для графика нужны два замера.")
            else -> ChartPrompt("Ждём второй замер", "Первый замер в ${Fmt.time(track.first().tsUtcMs)}")
        }
        Box(Modifier.fillMaxSize().padding(contentPadding).padding(16.dp), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).readingPanelSurface().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(message.title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Text(message.hint, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                message.action?.let { (label, action) ->
                    TextButton(onClick = action, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(label, color = Palette.Geo)
                    }
                }
            }
        }
        return
    }

    val page = rememberScrollState()
    var handled by rememberSaveable { mutableStateOf(openAtTop) }
    LaunchedEffect(openAtTop) {
        if (handled != openAtTop) {
            page.scrollTo(0)
            handled = openAtTop
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(page)
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        ChartsBody(track, start, sun, "Сводка похода", selected,
            countdown = { schedule, sampleMs -> LiveSunCountdown(vm, schedule, sampleMs) },
            onSelect = onSelect)
        Spacer(Modifier.height(8.dp))
    }
}

/** Сводка и графики текущей записи. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChartsBody(
    track: List<TrackPoint>, start: Long?, sun: SunSchedule?, summaryTitle: String,
    selected: Metric,
    countdown: @Composable (SunSchedule, Long) -> Unit = { _, _ -> },
    onSelect: (Metric) -> Unit,
) {
    val startPressure = remember(track, start) { hikeStartPressure(track, start) }
    val bands = remember(track) { chartBands(track) }
    val series = remember(track, startPressure, bands) {
        val restarts = bands.filter { it.restart }.map { it.endMs }.sorted()
        Metric.entries.associateWith { metric ->
            val samples = seriesOf(track) { metric.value(it, startPressure) }
            if (metric == Metric.BATTERY) dischargeSeries(samples, restarts) else samples
        }
    }
    val charts = rememberSaveableStateHolder()
    val mainChart = remember { BringIntoViewRequester() }
    var openMainChart by remember { mutableStateOf(false) }
    LaunchedEffect(selected, openMainChart) {
        if (openMainChart) {
            mainChart.bringIntoView()
            openMainChart = false
        }
    }
    val requested = LocalLabRequest.current?.feature
    val showStory = labOn(LabFeature.CHART_STORY) || labOn(LabFeature.CHART_COMPARE) || labOn(LabFeature.CHART_REST) ||
        labOn(LabFeature.CHART_POSITION) || labOn(LabFeature.CHART_THRESHOLD)
    val storyFirst = requested in setOf(LabFeature.CHART_STORY, LabFeature.CHART_COMPARE, LabFeature.CHART_REST,
        LabFeature.CHART_POSITION, LabFeature.CHART_THRESHOLD)
    // Keep a requested experiment above the fold, including on short screens.
    if (showStory && storyFirst) com.vabugeode.app.ui.lab.LabChartStory(track, selected, startPressure, onSelect)
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(mainChart)) {
        TerrainChart(track, sun, bands, series, selected, startPressure, onSelect) {
            charts.SaveableStateProvider(selected.name) {
                BigChart(selected, series.getValue(selected), track, sun, startPressure, bands)
            }
        }
    }
    if (showStory && !storyFirst) com.vabugeode.app.ui.lab.LabChartStory(track, selected, startPressure, onSelect)

    SectionLabel("Показатели", Modifier.padding(top = 4.dp))
    Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.TextFaint)) {
        Metric.entries.forEachIndexed { index, metric ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = Palette.Outline)
            val samples = series.getValue(metric)
            val value = Fmt.num(samples.lastOrNull()?.second ?: Double.NaN, metric.digits)
            ChartThumbnail(metric.title, value, metric.unit, metric.color, metric == selected, onClick = {
                openMainChart = true
                onSelect(metric)
            }) {
                LineChart(listOf(ChartSeries(samples, metric.color, metric.title)), it,
                    sun = sun, showAxes = false, interactive = false, bands = bands,
                    timeBounds = track.first().tsUtcMs..track.last().tsUtcMs)
            }
        }
    }
    SunsetSummary(track, start, sun, summaryTitle, series.getValue(Metric.TEMP), bands, countdown)

}

/** Ряд для графика без пустых значений (датчик не ответил). */
private fun seriesOf(track: List<TrackPoint>, f: (TrackPoint) -> Double) =
    track.mapNotNull { p -> f(p).takeIf { it.isFinite() }?.let { p.tsUtcMs to it } }

/**
 * Сводка «что происходит после заката» — ради этого проект и затевался.
 * На каждую ночь похода: температура на закате, минимум до восхода и когда он был.
 */
@Composable
private fun SunsetSummary(
    track: List<TrackPoint>, start: Long?, sun: SunSchedule?, title: String,
    temperatures: List<Pair<Long, Double>>, bands: List<ChartBand>,
    countdown: @Composable (SunSchedule, Long) -> Unit,
) {
    val last = track.last()
    val now = last.tsUtcMs
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 6.dp))
        if (start != null && start <= now) {
            KeyValue("Начало", Fmt.dateTime(start))
            KeyValue("Длительность", Fmt.duration(now - start))
        }
        KeyValue("Последняя запись", Fmt.dateTime(now))
        if (sun == null) return@Column
        val t0 = track.first().tsUtcMs
        val sunsets = sun.of(SunSchedule.Kind.SUNSET).filter { it.timeMs in t0..now }
        val restarts = remember(bands) { bands.filter { it.restart }.map { it.endMs }.sorted() }
        var expanded by rememberSaveable(start) { mutableStateOf(false) }
        if (sunsets.size > 1) {
            PanelDisclosure(if (expanded) "Скрыть прошлые ночи" else "Все ночи · ${sunsets.size}",
                expanded, { expanded = !expanded })
        }
        (if (expanded) sunsets else sunsets.takeLast(1)).forEach { ss ->
            val atSunset = chartPointAt(temperatures, ss.timeMs, restarts)?.second
            val rise = sun.next(SunSchedule.Kind.SUNRISE, ss.timeMs)
            val min = nightMinimumTemperature(temperatures, ss.timeMs, rise?.timeMs)
            Spacer(Modifier.height(6.dp))
            Text(
                "Закат ${Fmt.dayMonth(ss.timeMs)}, ${Fmt.time(ss.timeMs)}",
                style = MaterialTheme.typography.labelLarge, color = Palette.SunsetSun,
            )
            KeyValue("На закате", atSunset?.let { "${Fmt.num(it)}°" } ?: "Нет замера")
            if (min != null) {
                KeyValue(
                    "Минимум ночи",
                    "${Fmt.num(min.second)}° в ${Fmt.time(min.first)}" +
                        (atSunset?.let { " (${Fmt.signed(min.second - it)}°)" } ?: ""),
                    Palette.Cold,
                )
            }
            if (rise != null && rise.timeMs <= now) KeyValue("Восход", Fmt.time(rise.timeMs), Palette.Sunrise)
        }
        countdown(sun, now)
    }
}

// История и курсор остаются на времени записанных точек. Только эта строка
// следит за часами прибора, в том числе если измерения временно на паузе.
@Composable
private fun LiveSunCountdown(vm: AppViewModel, sun: SunSchedule, sampleMs: Long) {
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val hike by vm.repo.lifecycle.collectAsStateWithLifecycle()
    val known by vm.repo.lifecycleFresh.collectAsStateWithLifecycle()
    val st = status ?: return
    val live = fresh && link == LinkState.CONNECTED && st.timeSynced != false &&
        (known || hike == null) && !st.gps.spoof && !st.gps.recovering
    val event = nextLiveSun(sun, sampleMs, st.timeUtcMs, live, hike?.phase, st.recording) ?: return
    val rising = event.kind == SunSchedule.Kind.SUNRISE
    val left = event.timeMs - st.timeUtcMs
    val remaining = if (left < 60_000L) "< 1 мин" else Fmt.duration(left)
    Spacer(Modifier.height(6.dp))
    KeyValue(if (rising) "До восхода" else "До заката", "$remaining | в ${Fmt.time(event.timeMs)}",
        if (rising) Palette.Sunrise else Palette.SunsetSun)
}

internal fun nextLiveSun(
    sun: SunSchedule, sampleMs: Long, nowMs: Long, live: Boolean, phase: Int?, recording: Boolean,
): SunSchedule.Event? {
    val active = if (phase == null) recording else phase == HikeStateMsg.ACTIVE
    if (!active || !live || nowMs <= 0L || nowMs < sampleMs) return null
    return sun.events.firstOrNull {
        it.timeMs > nowMs && (it.kind == SunSchedule.Kind.SUNRISE || it.kind == SunSchedule.Kind.SUNSET)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BigChart(
    m: Metric, samples: List<Pair<Long, Double>>, track: List<TrackPoint>,
    sun: SunSchedule?, startPressure: Double?, bands: List<ChartBand>,
) {
    Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.TextFaint).padding(12.dp)) {
        Text(m.title, style = MaterialTheme.typography.titleSmall, color = m.color)
        if (samples.isEmpty()) {
            Text("Нет замеров", color = Palette.TextDim)
            return@Column
        }
        val values = remember(samples) { samples.map { it.second } }
        val restarts = remember(bands) { bands.filter { it.restart }.map { it.endMs }.sorted() }
        var pinned by rememberSaveable { mutableStateOf<Long?>(null) }
        val index = pinned?.let { samples.binarySearchBy(it) { point -> point.first } }?.takeIf { it >= 0 }
        val current = index ?: samples.lastIndex
        val reading = samples[current]
        val numberSize = with(LocalDensity.current) { 48.dp.toSp() }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(end = 8.dp)) {
                Text(
                    Fmt.num(reading.second, m.digits),
                    fontFamily = Fonts.Pixel, fontSize = numberSize, lineHeight = numberSize, color = m.color,
                )
                Spacer(Modifier.width(4.dp))
                Text(m.unit, color = Palette.TextDim, modifier = Modifier.padding(bottom = 4.dp))
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.align(Alignment.CenterVertically)) {
                Text("За поход", style = MaterialTheme.typography.labelSmall, color = Palette.Text)
                Text("макс ${Fmt.num(values.max(), m.digits)} ${m.unit}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                Text("мин ${Fmt.num(values.min(), m.digits)} ${m.unit}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
        }
        LineChart(
            series = listOf(ChartSeries(samples, m.color, m.title.lowercase())),
            modifier = Modifier.fillMaxWidth().height(282.dp),
            readingTimeMs = reading.first,
            cursorTime = { pinned },
            onTimeTap = { time ->
                val sample = chartPointAt(samples, time, restarts)
                if (sample != null) pinned = sample.first.takeUnless { it == pinned }
            },
            unit = m.unit, digits = m.digits,
            sun = sun, bands = bands, timeBounds = track.first().tsUtcMs..track.last().tsUtcMs,
        )
        if (samples.size > 1) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = current > 0, onClick = { pinned = samples[current - 1].first }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий замер")
                }
                if (index != null) {
                    TextButton(onClick = { pinned = null }, modifier = Modifier.weight(1f)) { Text("К последнему") }
                } else {
                    Text("Последний замер", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = Palette.TextDim)
                }
                IconButton(enabled = current < samples.lastIndex, onClick = { pinned = samples[current + 1].first }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий замер")
                }
            }
        }
        val insight = remember(m, track, startPressure) {
            if (m == Metric.BATTERY) "Колебания оценки заряда сглажены."
            else chartInsight(m.name, track) { Metric.ALTITUDE.value(it, startPressure) }
        }
        if (insight != null) {
            Spacer(Modifier.height(8.dp))
            Text(insight, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        // Какие отрезки есть на графике — подписи цветом
        val kinds = bands.distinctBy { it.label }
        if (kinds.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            FlowRow(Modifier.padding(start = 4.dp)) {
                kinds.forEach { b ->
                    Text("▮ ${b.label}", color = b.color, fontSize = 11.sp)
                    Spacer(Modifier.width(12.dp))
                }
            }
        }
        if (m == Metric.ALTITUDE) {
            Spacer(Modifier.height(6.dp))
            Text(
                if (track.any { it.relativeAltitudeM != null })
                    "Оценка от старта по барометру с поправкой по GPS и на стоянках."
                else "Точка отсчёта — замер давления у старта. Погода может сдвигать показания.",
                color = Palette.TextFaint, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

@Composable
private fun ChartThumbnail(
    title: String, value: String, unit: String, color: Color, selected: Boolean,
    onClick: () -> Unit, preview: @Composable (Modifier) -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(Modifier.fillMaxWidth().clip(shape)
        .background(if (selected) color.copy(alpha = 0.1f) else Color.Transparent)
        .frameAction(color, shape = shape, selected = selected, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = if (selected) color else Palette.TextDim)
                val size = with(LocalDensity.current) { 34.dp.toSp() }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        value, fontFamily = Fonts.Pixel, fontSize = size, lineHeight = size, color = color,
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(unit, fontSize = 12.sp, color = Palette.TextDim, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            preview(Modifier.weight(if (LocalDensity.current.fontScale > 1.3f) 0.55f else 1f).height(48.dp))
            Box(Modifier.width(24.dp)) {
                if (selected) Icon(Icons.Filled.Check, "Выбранный показатель", tint = color)
            }
        }
    }
}
