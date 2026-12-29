package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.SpoofReason
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.Meter
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.SnrBars
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

internal data class HomeReadoutColors(
    val surface: Color = Color(0xFF0B1822),
    val frame: Color = Color(0xFF7897AA),
    val divider: Color = Color(0xFF2C4657),
    val reading: Color = Color(0xFFCAF0FF),
    val label: Color = Color(0xFFB1CBD8),
    val secondary: Color = Color(0xFF9CB4C4),
)

internal val LocalHomeReadoutColors = compositionLocalOf { HomeReadoutColors() }

@Composable
internal fun HomeReadouts(status: DeviceStatus, track: List<TrackPoint>, sun: SunSchedule?) {
    val colors = LocalHomeReadoutColors.current
    val now = status.timeUtcMs
    val temp = status.env.tempRaw
    val nextSun = sun?.events?.firstOrNull { it.timeMs > now && (it.kind == SunSchedule.Kind.SUNRISE || it.kind == SunSchedule.Kind.SUNSET) }
    val lastSun = sun?.events?.lastOrNull { it.timeMs <= now && (it.kind == SunSchedule.Kind.SUNRISE || it.kind == SunSchedule.Kind.SUNSET) }
    val sunset = lastSun?.takeIf { it.kind == SunSchedule.Kind.SUNSET }?.timeMs
    val sampleLimit = sunset?.let { minOf(now, it + 15 * 60_000L) }
    val sunsetSample = remember(track, sunset, sampleLimit) {
        if (sunset != null && sampleLimit != null) {
            track.asSequence()
                .filter { it.tempRaw.isFinite() && it.tsUtcMs in sunset - 15 * 60_000L..sampleLimit }
                .minByOrNull { abs(it.tsUtcMs - sunset) }
        } else null
    }
    Panel(title = "Показания", accent = colors.frame, fill = colors.surface) {
        Row(
            Modifier.fillMaxWidth().drawBehind {
                drawLine(colors.divider, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx())
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp * 2),
        ) {
            Readout(
                label = "Пройдено", value = Fmt.num(status.distanceKm), unit = "км", minWidthSample = "00,0",
                note = "Шаги: ${status.steps}", modifier = Modifier.weight(1f),
            )
            Readout(
                label = "Температура", value = Fmt.signed(temp).removePrefix("+"), unit = "°C", minWidthSample = "−0,0",
                note = sunsetSample?.takeIf { temp.isFinite() }?.let { "С заката ${Fmt.signed(temp - it.tempRaw)}°" },
                modifier = Modifier.weight(1f),
            )
        }
        if (nextSun != null) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(Modifier.height(8.dp))
            SolarReadout(nextSun, now, colors.secondary)
        }
    }
}

@Composable
private fun Readout(label: String, value: String, unit: String, minWidthSample: String, note: String?, modifier: Modifier) {
    val colors = LocalHomeReadoutColors.current
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.label)
        ScaledReading(value, unit, minWidthSample, colors.reading)
        if (note != null) Text(note, style = MaterialTheme.typography.labelMedium, color = colors.secondary)
    }
}

@Composable
private fun ScaledReading(value: String, unit: String, sample: String, color: Color) {
    val digits = MaterialTheme.typography.displayLarge.copy(fontSize = 58.sp, lineHeight = 58.sp)
    val unitStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val unitGap = 4.dp
    val gapPx = with(LocalDensity.current) { unitGap.roundToPx() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val scale = remember(measurer, digits, unitStyle, width, value, unit, sample, gapPx) {
            val unitsWidth = measurer.measure(unit, unitStyle, maxLines = 1).size.width + gapPx
            val required = maxOf(
                measurer.measure(value, digits, maxLines = 1).size.width,
                measurer.measure(sample, digits, maxLines = 1).size.width,
            )
            ((width - unitsWidth - 2).toFloat() / required).coerceIn(0.01f, 1f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(unitGap)) {
            Text(
                value, Modifier.alignByBaseline(),
                style = digits.copy(fontSize = digits.fontSize * scale),
                color = color, maxLines = 1, softWrap = false,
            )
            Text(unit, Modifier.alignByBaseline(), style = unitStyle, color = color, maxLines = 1, softWrap = false)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SolarReadout(event: SunSchedule.Event, now: Long, secondary: Color) {
    val rise = event.kind == SunSchedule.Kind.SUNRISE
    val sunColor = Color(0xFFE8AA71)
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(if (rise) Icons.Filled.WbSunny else Icons.Filled.WbTwilight, null, Modifier.size(16.dp), tint = sunColor)
            Text(
                "${if (rise) "Восход" else "Закат"} ${Fmt.time(event.timeMs)}",
                style = MaterialTheme.typography.labelLarge, color = sunColor,
            )
        }
        Text(
            "через ${Fmt.duration(event.timeMs - now).replace(' ', '\u00A0')}",
            style = MaterialTheme.typography.labelMedium, color = secondary,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
    }
}

@Composable
internal fun HomeStatus(status: DeviceStatus, live: Boolean, paused: Boolean) {
    val colors = LocalHomeReadoutColors.current
    val gps = gpsReadout(status, live, paused)
    val power = status.power
    val batteryColor = when {
        !live -> colors.secondary
        power.batteryKnown && power.percent < 20 && !power.charging -> Palette.BadText
        else -> colors.label
    }
    var openGps by rememberSaveable { mutableStateOf(false) }
    var openBattery by rememberSaveable { mutableStateOf(false) }
    Panel(padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusColumn(
                label = "GPS", text = gps.status, color = gps.textColor ?: Palette.Text,
                expanded = openGps, modifier = Modifier.weight(1f), onClick = { openGps = !openGps },
                lamp = gps.lamp,
            )
            VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 8.dp), color = Palette.Outline)
            StatusColumn(
                label = "Заряд", text = if (power.batteryKnown) "${power.percent} %" else "Нет данных", color = batteryColor,
                expanded = openBattery, modifier = Modifier.weight(1f), onClick = { openBattery = !openBattery },
                below = if (power.batteryKnown) ({
                    Meter(power.percent / 100f, batteryColor, height = 4.dp, segments = 8)
                    Text(
                        if (live) Fmt.batteryRunTime(power) else "Последний замер",
                        color = Palette.TextDim, style = MaterialTheme.typography.labelMedium,
                    )
                }) else null,
            )
        }
        if (openGps) {
            HorizontalDivider(color = Palette.Outline)
            GpsDetails(status, gps)
        }
        if (openBattery) {
            HorizontalDivider(color = Palette.Outline)
            Text(
                if (power.batteryKnown) "${Fmt.num(power.voltage, 2)} В · ${Fmt.num(power.currentMa, 0)} мА" else Fmt.batteryRunTime(power),
                Modifier.padding(4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Text,
            )
        }
    }
}

@Composable
private fun StatusColumn(
    label: String,
    text: String,
    color: Color,
    expanded: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    lamp: Color? = null,
    below: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxHeight().heightIn(min = 48.dp).quietClick(
            onClickLabel = if (expanded) "Свернуть: $label" else "Подробнее: $label",
            onClick = onClick,
        ).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                null, Modifier.size(16.dp), tint = Palette.TextDim,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (lamp != null) SignalLamp(lamp, lit = true)
            Text(text, style = MaterialTheme.typography.labelLarge, color = color)
        }
        below?.invoke()
    }
}

private data class GpsReadout(
    val status: String,
    val detail: String? = null,
    val lamp: Color? = null,
    val textColor: Color? = null,
)

private fun gpsReadout(status: DeviceStatus, live: Boolean, paused: Boolean): GpsReadout {
    val gps = status.gps
    if (!live) return GpsReadout("Нет свежих данных", "Данные GPS относятся к последнему замеру.", textColor = Palette.TextDim)
    if (paused) return GpsReadout("На паузе", "Координаты обновятся после возобновления измерений.", textColor = Palette.TextDim)
    if (gps.recovering && gps.fix != GpsFix.OFF) return GpsReadout(
        "Проверка позиции",
        if (gps.gpsPolicy >= 2) "Координаты пока не подтверждены. Шаги и показания датчиков записываются." else
            "Сигнал появился. Ждём устойчивые координаты. Шаги продолжают считаться.",
        Palette.Warn, Palette.Warn,
    )
    if (gps.spoof) return GpsReadout(
        "Риск подмены", "Подозрение на подмену GPS. Координаты не прошли проверку и не включены в маршрут.",
        Palette.Bad, Palette.BadText,
    )
    return when {
        gps.fix == GpsFix.OFF -> GpsReadout(
            "Выключен",
            if (status.recording) "Приёмник отключён для экономии заряда." else "Приёмник сейчас выключен.",
            textColor = Palette.TextDim,
        )
        gps.fix == GpsFix.SEARCHING -> GpsReadout(
            "Поиск спутников", "Координат пока нет.", Palette.Warn, Palette.Warn,
        )
        status.positionSource != PositionSource.GPS -> GpsReadout(
            "Проверка позиции", "Проверяем качество и свежесть координат. Шаги и показания датчиков записываются.",
            Palette.Warn, Palette.Warn,
        )
        else -> GpsReadout("Есть позиция", lamp = Palette.Good)
    }
}

@Composable
private fun GpsDetails(status: DeviceStatus, info: GpsReadout) {
    val gps = status.gps
    Column(
        Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (info.detail != null) Text(info.detail, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        if (gps.fix != GpsFix.OFF) {
            val summary = buildList {
                if (gps.fix != GpsFix.SEARCHING) add(gps.fix.title)
                if (gps.satsUsed > 0) add("В решении · ${gps.solutionCount()}")
                else if (gps.satsInView > 0) add("Видно · ${gps.satsInView}")
                if (gps.hdop.isFinite()) add("HDOP ${Fmt.num(gps.hdop)}")
            }
            Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        }
        Text("Позиция: ${status.positionSource.title}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        if (gps.spoof) {
            val reasons = SpoofReason.fromMask(gps.spoofMask).joinToString(" · ") { it.title.lowercase() }
            if (reasons.isNotEmpty()) Text("Причины: $reasons", style = MaterialTheme.typography.labelMedium, color = Palette.BadText)
        }
        if (gps.satellites.isNotEmpty()) {
            Text("Сила сигнала", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            SnrBars(gps.satellites, Modifier.fillMaxWidth().height(36.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("■ GPS", color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
                Text("■ BeiDou", color = Palette.Cold, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
