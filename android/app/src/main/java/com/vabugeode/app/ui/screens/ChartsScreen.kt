package com.vabugeode.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.data.altitudeFromStart
import com.vabugeode.app.data.chartInsight
import com.vabugeode.app.data.hikeStartPressure
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.ChartBand
import com.vabugeode.app.ui.components.chartBands
import com.vabugeode.app.ui.components.dischargeSeries
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.ui.theme.Fonts
import kotlin.math.abs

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
        point.relativeAltitudeM ?: altitudeFromStart(point.pressureHpa, startPressure)
    }),
    BATTERY("Заряд", "%", 0, Palette.Battery, { point, _ ->
        if (point.battPercent in 0..100 && point.battV in 0.5..6.0) point.battPercent.toDouble() else Double.NaN
    }),
}

@Composable
fun ChartsScreen(vm: AppViewModel, contentPadding: PaddingValues) {
    val track by vm.repo.track.collectAsStateWithLifecycle()
    val sun by vm.sun.collectAsStateWithLifecycle()
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    if (track.size < 2) {
        val link by vm.repo.link.collectAsStateWithLifecycle()
        val stats by vm.repo.stats.collectAsStateWithLifecycle()
        val hike by vm.repo.lifecycle.collectAsStateWithLifecycle()
        val hikeKnown by vm.repo.lifecycleFresh.collectAsStateWithLifecycle()
        val firmwareKnown by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
        val message = when {
            hikeKnown && hike?.phase == HikeStateMsg.IDLE ->
                "Поход не начат" to "Начните поход на главной."
            hikeKnown && hike?.phase == HikeStateMsg.RECOVERY ->
                "Поход прерван" to "Продолжите поход на главной."
            hikeKnown && hike?.phase == HikeStateMsg.ENDED ->
                "Поход завершён" to "Откройте запись во вкладке «Походы»."
            hikeKnown && hike?.phase == HikeStateMsg.ERROR ->
                "Состояние похода неизвестно" to "Откройте диагностику во вкладке «Гаджет»."
            link == LinkState.CONNECTING -> "Подключаем гаджет" to "Графики появятся после загрузки замеров."
            link == LinkState.DISCONNECTED -> "Подключите гаджет" to "Так приложение получит замеры для графиков."
            stats.syncing || !firmwareKnown -> "Загружаем замеры" to "Графики появятся после синхронизации."
            start == null && !vm.repo.supportsLifecycle() ->
                "Поход не начат" to "Начните запись на гаджете."
            start == null && !hikeKnown ->
                "Проверяем состояние похода" to "Ожидаем ответ гаджета."
            else -> "Пока мало замеров" to "График появится, когда гаджет запишет ещё одну точку."
        }
        Box(Modifier.fillMaxSize().padding(contentPadding).padding(24.dp), contentAlignment = Alignment.Center) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message.first, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Text(message.second, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            }
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        ChartsBody(track, start, sun, "Сводка похода")
        Spacer(Modifier.height(8.dp))
    }
}

internal data class HikeChart(
    val id: String,
    val title: String,
    val value: String,
    val unit: String,
    val color: Color,
    val preview: @Composable (Modifier) -> Unit,
    val detail: @Composable () -> Unit,
)

/** Сводка заката + графики всех показателей. Общие для вкладки «Графики» и экрана похода. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChartsBody(
    track: List<TrackPoint>, start: Long?, sun: SunSchedule?, summaryTitle: String,
    includeAltitude: Boolean = true, hikeCharts: List<HikeChart> = emptyList(),
) {
    var selected by rememberSaveable { mutableStateOf(Metric.TEMP) }
    var selectedHikeChartId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedHikeChart = hikeCharts.firstOrNull { it.id == selectedHikeChartId }
    val startPressure = remember(track, start) { hikeStartPressure(track, start) }
    val bands = remember(track) { chartBands(track) }
    val series = remember(track, startPressure, bands) {
        val restarts = bands.filter { it.restart }.map { it.endMs }.sorted()
        Metric.entries.associateWith { metric ->
            val samples = seriesOf(track) { metric.value(it, startPressure) }
            if (metric == Metric.BATTERY) dischargeSeries(samples, restarts) else samples
        }
    }
    val mainChart = remember { BringIntoViewRequester() }
    var openMainChart by remember { mutableStateOf(false) }
    LaunchedEffect(selected, selectedHikeChartId) {
        if (openMainChart) {
            openMainChart = false
            mainChart.bringIntoView()
        }
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(mainChart)) {
        if (selectedHikeChart != null) selectedHikeChart.detail()
        else BigChart(selected, series.getValue(selected), track, sun, startPressure, bands)
    }

    SunsetSummary(track, start, sun, summaryTitle)

    SectionLabel("Другие показатели", Modifier.padding(top = 4.dp))
    Metric.entries.filter {
        (selectedHikeChart != null || it != selected) && (includeAltitude || it != Metric.ALTITUDE)
    }.forEach { metric ->
        val samples = series.getValue(metric)
        val value = Fmt.num(samples.lastOrNull()?.second ?: Double.NaN, metric.digits)
        ChartThumbnail(metric.title, value, metric.unit, metric.color, onClick = {
            openMainChart = true
            selected = metric
            selectedHikeChartId = null
        }) {
            LineChart(listOf(ChartSeries(samples, metric.color, metric.title)), it,
                sun = sun, showAxes = false, interactive = false, bands = bands)
        }
    }
    hikeCharts.filter { it != selectedHikeChart }.forEach { chart ->
        ChartThumbnail(chart.title, chart.value, chart.unit, chart.color, onClick = {
            openMainChart = true
            selectedHikeChartId = chart.id
        }, preview = chart.preview)
    }
}

/** Ряд для графика без пустых значений (датчик не ответил). */
private fun seriesOf(track: List<TrackPoint>, f: (TrackPoint) -> Double) =
    track.mapNotNull { p -> f(p).takeIf { it.isFinite() }?.let { p.tsUtcMs to it } }

/**
 * Сводка «что происходит после заката» — ради этого проект и затевался.
 * На каждую ночь похода: температура на закате, минимум до восхода и когда он был.
 */
@Composable
private fun SunsetSummary(track: List<TrackPoint>, start: Long?, sun: SunSchedule?, title: String) {
    val last = track.last()
    val now = last.tsUtcMs
    Panel(accent = Palette.Sunset, title = title) {
        if (start != null && start <= now) {
            KeyValue("Начало", Fmt.dateTime(start))
            KeyValue("Длительность", Fmt.duration(now - start))
        }
        KeyValue("Последняя запись", Fmt.dateTime(now))
        if (sun == null) return@Panel
        val t0 = track.first().tsUtcMs
        sun.of(SunSchedule.Kind.SUNSET).filter { it.timeMs in t0..now }.forEach { ss ->
            val atSunset = track.minBy { abs(it.tsUtcMs - ss.timeMs) }.tempRaw
            val rise = sun.next(SunSchedule.Kind.SUNRISE, ss.timeMs)
            val night = track.filter { it.tsUtcMs >= ss.timeMs && (rise == null || it.tsUtcMs <= rise.timeMs) && it.tempRaw.isFinite() }
            val min = night.minByOrNull { it.tempRaw }
            Spacer(Modifier.height(6.dp))
            Text(
                "Закат ${Fmt.dayMonth(ss.timeMs)}, ${Fmt.time(ss.timeMs)}",
                style = MaterialTheme.typography.labelLarge, color = Palette.SunsetSun,
            )
            KeyValue("На закате", "${Fmt.num(atSunset)}°")
            if (min != null) {
                KeyValue(
                    "Минимум ночи",
                    "${Fmt.num(min.tempRaw)}° в ${Fmt.time(min.tsUtcMs)} (${Fmt.signed(min.tempRaw - atSunset)}°)",
                    Palette.Cold,
                )
            }
            if (rise != null && rise.timeMs <= now) KeyValue("Восход", Fmt.time(rise.timeMs), Palette.Sunrise)
        }
        Spacer(Modifier.height(6.dp))
        val nextSet = sun.next(SunSchedule.Kind.SUNSET, now)
        val nextRise = sun.next(SunSchedule.Kind.SUNRISE, now)
        when {
            nextSet != null && (nextRise == null || nextSet.timeMs < nextRise.timeMs) ->
                KeyValue("До заката", "${Fmt.duration(nextSet.timeMs - now)} | в ${Fmt.time(nextSet.timeMs)}", Palette.SunsetSun)
            nextRise != null -> KeyValue("До восхода", "${Fmt.duration(nextRise.timeMs - now)} | в ${Fmt.time(nextRise.timeMs)}", Palette.Sunrise)
        }
    }
}

@Composable
private fun BigChart(
    m: Metric, samples: List<Pair<Long, Double>>, track: List<TrackPoint>,
    sun: SunSchedule?, startPressure: Double?, bands: List<ChartBand>,
) {
    if (samples.isEmpty()) {
        Panel(accent = m.color, title = m.title) {
            Text("Нет замеров", color = Palette.TextDim)
        }
        return
    }
    val values = samples.map { it.second }
    Panel(accent = m.color, title = m.title, padding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                Fmt.num(values.last(), m.digits),
                fontFamily = Fonts.Pixel, fontSize = 52.sp, lineHeight = 48.sp, color = m.color,
            )
            Spacer(Modifier.width(4.dp))
            Text(m.unit, color = Palette.TextDim, modifier = Modifier.padding(bottom = 4.dp))
            Spacer(Modifier.weight(1f))
            // Мин и макс — по строке, с единицами, без переноса
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 4.dp)) {
                Text("макс ${Fmt.num(values.max(), m.digits)} ${m.unit}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1, softWrap = false)
                Text("мин ${Fmt.num(values.min(), m.digits)} ${m.unit}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1, softWrap = false)
            }
        }
        LineChart(
            series = listOf(ChartSeries(samples, m.color, m.title.lowercase())),
            modifier = Modifier.fillMaxWidth().height(282.dp),
            readingTimeMs = samples.last().first,
            unit = m.unit, digits = m.digits,
            sun = sun, bands = bands,
        )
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
            Row(Modifier.padding(start = 4.dp)) {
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
    title: String, value: String, unit: String, color: Color,
    onClick: () -> Unit, preview: @Composable (Modifier) -> Unit,
) {
    Panel(Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)).clickable(role = Role.Button, onClick = onClick), padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(110.dp)) {
                Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        value, fontFamily = Fonts.Pixel, fontSize = 34.sp, lineHeight = 32.sp, color = color,
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(unit, fontSize = 12.sp, color = Palette.TextDim, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            preview(Modifier.weight(1f).height(48.dp))
        }
    }
}
