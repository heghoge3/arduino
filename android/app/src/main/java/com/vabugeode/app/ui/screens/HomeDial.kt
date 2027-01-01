package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.PACE_MINUTES
import com.vabugeode.app.data.altitudeFromStart
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.HeaderLabel
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.theme.Palette

internal val homeDialSensors = listOf(Metric.TEMP, Metric.PACE, Metric.ALTITUDE, Metric.PRESSURE, Metric.HUMIDITY)

internal fun Metric.homeValue(st: DeviceStatus, startPressure: Double?): Double = when (this) {
    Metric.TEMP -> st.env.tempRaw
    Metric.ALTITUDE -> st.env.relativeAltitudeM ?: altitudeFromStart(st.env.pressureHpa, startPressure)
    Metric.PRESSURE -> st.env.pressureHpa
    Metric.HUMIDITY -> st.env.humidity
    Metric.PACE, Metric.BATTERY -> Double.NaN
}

internal fun savedDial(name: String?) = homeDialSensors.find { it.name == name } ?: Metric.TEMP

internal fun nextDial(current: Metric) = homeDialSensors[(homeDialSensors.indexOf(current) + 1) % homeDialSensors.size]

@Composable
internal fun HomeDial(
    metric: Metric, amount: Double, accent: Color, live: Boolean,
    animate: Boolean, onRotate: () -> Unit,
) {
    val action = Modifier.testTag("home-dial")
        .quietClick("Сменить показатель", onClick = onRotate)
    Column(Modifier.fillMaxWidth().then(action)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth / LocalDensity.current.fontScale
            val icon = when (metric) {
                Metric.PACE -> Icons.Filled.Timer
                Metric.TEMP -> Icons.Filled.Thermostat
                Metric.ALTITUDE -> Icons.Filled.Terrain
                Metric.PRESSURE -> Icons.Filled.Speed
                Metric.HUMIDITY -> Icons.Filled.WaterDrop
                Metric.BATTERY -> Icons.Filled.BatteryFull
            }
            val label = when {
                metric == Metric.TEMP -> if (width < 117.dp) "Датчик" else "На приборе"
                metric == Metric.PACE && width >= 115.dp -> "Темп · $PACE_MINUTES мин"
                metric == Metric.ALTITUDE -> "Высота"
                else -> metric.title
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (width >= 110.dp) Icon(icon, metric.title, Modifier.size(16.dp), tint = accent)
                val text = Modifier.weight(1f)
                HeaderLabel(label.uppercase(), MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                    Palette.TextDim, if (width < 110.dp) text.semantics { contentDescription = metric.title } else text)
                if (width >= 90.dp) {
                    Icon(Icons.Filled.SwapHoriz, null, Modifier.size(16.dp), tint = Palette.TextDim)
                }
            }
        }
        val value = when {
            !amount.isFinite() -> "—"
            metric == Metric.PACE -> metric.reading(amount)
            metric == Metric.TEMP -> Fmt.signed(amount).removePrefix("+") + "°"
            metric == Metric.ALTITUDE -> Fmt.signed(amount, 0)
            else -> Fmt.num(amount, metric.digits)
        }
        val unit = if (!amount.isFinite() || metric == Metric.TEMP) "" else metric.unit
        val reserve = when (metric) {
            Metric.TEMP -> "−00,0°"
            Metric.ALTITUDE -> "−000"
            Metric.PACE -> "00:00"
            Metric.PRESSURE -> "0000,0"
            else -> "000"
        }
        // Avoid animating between unrelated units.
        key(metric) {
            HikeDisplayValue(value, reserve, animate = animate, stale = !live, unit = unit)
        }
    }
}
