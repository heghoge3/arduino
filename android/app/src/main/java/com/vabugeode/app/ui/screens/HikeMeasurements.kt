package com.vabugeode.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terrain
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ChartBand
import com.vabugeode.app.ui.components.ChartSeries
import com.vabugeode.app.ui.components.LineChart
import com.vabugeode.app.ui.components.chartBands
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId

internal enum class HikeMeasurementKind(
    val title: String,
    val unit: String,
    val digits: Int,
    val color: Color,
    val icon: ImageVector,
) {
    TEMPERATURE("Температура", "°C", 1, Palette.Temp, Icons.Outlined.Thermostat),
    PRESSURE("Давление", "гПа", 1, Palette.Pressure, Icons.Outlined.Speed),
    HUMIDITY("Влажность", "%", 0, Palette.Humidity, Icons.Outlined.WaterDrop),
    SPEED("Скорость", "км/ч", 1, Palette.Geo, Icons.Outlined.ShowChart),
    ALTITUDE("Высота", "м", 0, Palette.Altitude, Icons.Outlined.Terrain),
    BATTERY("Заряд", "%", 0, Palette.Battery, Icons.Outlined.BatteryStd),
}

internal data class HikeMeasurement(
    val kind: HikeMeasurementKind,
    val series: List<ChartSeries>,
    val breaks: List<Long>,
    val value: String?,
    val caption: String,
    val detail: String?,
) {
    val points get() = series.single().points
}

internal data class HikeMeasurementData(val measurements: List<HikeMeasurement>, val bands: List<ChartBand>)

internal fun hikeMeasurementData(track: List<TrackPoint>, review: HikeReview): HikeMeasurementData {
    val withinHike = track.filter { it.tsUtcMs in review.startMs..review.endMs }
    val bands = chartBands(withinHike).filter { it.label != "привал" } +
        review.stops.map { ChartBand(it.startMs, it.endMs, "привал", Palette.Warn) }
    val measurements = HikeMeasurementKind.entries.map { kind ->
        val points = mutableListOf<Pair<Long, Double>>()
        val breaks = mutableListOf<Long>()
        when (kind) {
            HikeMeasurementKind.SPEED -> {
                var previousEnd: Long? = null
                for (sample in review.activitySamples()) {
                    val duration = sample.endMs - sample.startMs
                    if (duration <= 0L) continue
                    val midpoint = sample.startMs + duration / 2
                    if (previousEnd != null && sample.startMs > previousEnd) breaks += midpoint
                    points += midpoint to (sample.meters * 3600 / duration)
                    previousEnd = sample.endMs
                }
            }
            HikeMeasurementKind.ALTITUDE -> points += review.altitude.samples
            else -> {
                var missing = false
                for (point in withinHike) {
                    val value = when (kind) {
                        HikeMeasurementKind.TEMPERATURE -> Metric.TEMP.value(point, null)
                        HikeMeasurementKind.PRESSURE -> Metric.PRESSURE.value(point, null).takeIf { it > 0.0 }
                        HikeMeasurementKind.HUMIDITY -> Metric.HUMIDITY.value(point, null).takeIf { it in 0.0..100.0 }
                        HikeMeasurementKind.BATTERY -> Metric.BATTERY.value(point, null)
                        HikeMeasurementKind.SPEED, HikeMeasurementKind.ALTITUDE -> null
                    }
                    if (value == null || !value.isFinite()) {
                        missing = true
                    } else {
                        if (missing && points.isNotEmpty()) breaks += point.tsUtcMs
                        points += point.tsUtcMs to value
                        missing = false
                    }
                }
            }
        }
        fun format(value: Double) = if (kind == HikeMeasurementKind.TEMPERATURE) Fmt.signed(value, kind.digits)
            else Fmt.num(value, kind.digits)
        val range = points.takeIf { it.isNotEmpty() }?.let {
            format(it.minOf { point -> point.second }) to format(it.maxOf { point -> point.second })
        }
        val value: String?
        val caption: String
        val detail: String?
        when (kind) {
            HikeMeasurementKind.SPEED -> {
                value = review.activity.speedKmh.takeIf { review.activity.movingMs > 0 }?.let { "${format(it)} км/ч" }
                caption = "средняя в движении"
                detail = value?.let { "В движении · $it" }
            }
            HikeMeasurementKind.ALTITUDE -> {
                val ascent = review.altitude.ascentM
                val descent = review.altitude.descentM
                value = if (ascent != null && descent != null) "↑ ${format(ascent)} м  ↓ ${format(descent)} м" else null
                caption = "подъём / спуск"
                detail = value
            }
            HikeMeasurementKind.BATTERY -> {
                value = if (points.size >= 2 && points.last().first > points.first().first)
                    "${Fmt.signed(points.last().second - points.first().second, 0)} п.п." else null
                caption = "изменение по замерам"
                detail = if (value != null) "${format(points.first().second)}% → ${format(points.last().second)}%" else null
            }
            else -> {
                value = range?.let { (min, max) -> if (min == max) "$min ${kind.unit}" else "$min…$max ${kind.unit}" }
                caption = if (points.size == 1) "один замер" else "мин — макс"
                detail = range?.let { (min, max) -> "Мин $min   Макс $max" }
            }
        }
        HikeMeasurement(kind, listOf(ChartSeries(points, kind.color, kind.title)), breaks, value, caption, detail)
    }
    return HikeMeasurementData(measurements, bands)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HikeMeasurements(data: HikeMeasurementData, review: HikeReview, sun: SunSchedule?) {
    var selected by rememberSaveable(review.startMs, review.endMs) { mutableStateOf(HikeMeasurementKind.TEMPERATURE) }
    val requester = remember { BringIntoViewRequester() }
    var scrollToChart by remember { mutableStateOf(false) }
    LaunchedEffect(selected, scrollToChart) {
        if (scrollToChart) {
            requester.bringIntoView()
            scrollToChart = false
        }
    }
    val timeBounds = review.startMs..review.endMs
    val current = data.measurements.first { it.kind == selected }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).testTag("hike-measurements")) {
        Text(
            "Замеры за поход", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium,
            color = Palette.Geo,
        )
        Box(Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag("hike-measurement-detail")) {
            key(selected) {
                val title = if (selected == HikeMeasurementKind.ALTITUDE) "Высота от старта" else selected.title
                val header: @Composable (@Composable () -> Unit) -> Unit = { controls ->
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("$title · ${selected.unit}", style = MaterialTheme.typography.titleSmall, color = selected.color)
                            current.detail?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim) }
                        }
                        controls()
                    }
                }
                if (current.points.size < 2) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        header({})
                        val point = current.points.singleOrNull()
                        Text(
                            if (point == null) "Нет замеров" else "Один замер · ${Fmt.num(point.second, selected.digits)} ${selected.unit}",
                            Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                        )
                    }
                } else {
                    LineChart(
                        series = current.series, modifier = Modifier.fillMaxWidth().height(222.dp),
                        unit = selected.unit, digits = selected.digits, sun = sun, bands = data.bands,
                        compactHeader = header, timeBounds = timeBounds, sampleBreaks = current.breaks,
                        holdLevel = selected == HikeMeasurementKind.BATTERY,
                    )
                }
            }
        }
        val restarts = remember(data.bands) { data.bands.filter { it.restart } }
        Column(Modifier.fillMaxWidth().padding(top = 12.dp).readingPanelSurface(accent = Palette.TextFaint)) {
            data.measurements.forEachIndexed { index, measurement ->
                MeasurementRow(measurement, timeBounds, restarts, selected == measurement.kind) {
                    scrollToChart = true
                    selected = measurement.kind
                }
                if (index < data.measurements.lastIndex) {
                    HorizontalDivider(Modifier.padding(horizontal = 8.dp), color = Palette.Outline)
                }
            }
        }

        val sunset = sun?.last(SunSchedule.Kind.SUNSET, review.endMs)?.takeIf { it.timeMs >= review.startMs }
            ?: sun?.next(SunSchedule.Kind.SUNSET, review.endMs)
        if (sunset != null) {
            val zone = ZoneId.systemDefault()
            val eventDate = Instant.ofEpochMilli(sunset.timeMs).atZone(zone).toLocalDate()
            val endDate = Instant.ofEpochMilli(review.endMs).atZone(zone).toLocalDate()
            val date = if (eventDate != endDate) " ${Fmt.dayMonth(sunset.timeMs, zone)}" else ""
            val afterFinish = sunset.timeMs - review.endMs
            val note = when {
                afterFinish >= 60_000L -> " · через ${Fmt.duration(afterFinish)} после финиша"
                afterFinish > 0L -> " · сразу после финиша"
                else -> " · во время похода"
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.WbTwilight, contentDescription = null, modifier = Modifier.size(20.dp), tint = Palette.SunsetSun)
                Text(
                    "Закат$date в ${Fmt.time(sunset.timeMs, zone)}$note",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
        }
    }
}

@Composable
private fun MeasurementRow(
    measurement: HikeMeasurement, timeBounds: LongRange, bands: List<ChartBand>, active: Boolean, onSelect: () -> Unit,
) {
    val kind = measurement.kind
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(if (active) kind.color.copy(alpha = 0.11f) else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onSelect).semantics { selected = active },
    ) {
        if (active) Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(36.dp).background(kind.color, shape))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(kind.icon, contentDescription = null, modifier = Modifier.size(17.dp), tint = kind.color)
            Text(kind.title, Modifier.weight(1.05f), style = MaterialTheme.typography.labelMedium, color = Palette.Text)
            Box(Modifier.weight(0.65f)) {
                if (measurement.points.size >= 2) {
                    LineChart(
                        measurement.series, Modifier.fillMaxWidth().height(28.dp),
                        showAxes = false, interactive = false, showBackground = false,
                        bands = bands, timeBounds = timeBounds, sampleBreaks = measurement.breaks,
                        holdLevel = kind == HikeMeasurementKind.BATTERY,
                    )
                }
            }
            Column(Modifier.weight(1.53f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    measurement.value ?: "—", style = MaterialTheme.typography.labelMedium, color = Palette.Text,
                    textAlign = TextAlign.End,
                )
                Text(
                    when {
                        measurement.points.isEmpty() -> "нет замеров"
                        measurement.value == null -> "мало замеров"
                        else -> measurement.caption
                    },
                    style = MaterialTheme.typography.labelSmall, color = Palette.TextDim,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}
