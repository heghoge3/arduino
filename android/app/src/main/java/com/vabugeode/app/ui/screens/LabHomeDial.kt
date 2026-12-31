package com.vabugeode.app.ui.screens

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.altitudeFromStart
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.theme.Palette

internal val homeDialSensors = listOf(Metric.TEMP, Metric.ALTITUDE, Metric.PRESSURE, Metric.HUMIDITY)

internal fun Metric.homeValue(st: DeviceStatus, startPressure: Double?): Double = when (this) {
    Metric.TEMP -> st.env.tempRaw
    Metric.ALTITUDE -> st.env.relativeAltitudeM ?: altitudeFromStart(st.env.pressureHpa, startPressure)
    Metric.PRESSURE -> st.env.pressureHpa
    Metric.HUMIDITY -> st.env.humidity
    Metric.BATTERY -> Double.NaN
}

/** One-tap opening stays on the chart. Only a horizontal drag takes over the glass. */
internal class HomeLens {
    private val cursor = mutableStateOf<Float?>(null)
    fun time(start: Long, end: Long) = cursor.value?.let { start + ((end - start) * it.toDouble()).toLong() }

    fun input() = Modifier.testTag("lab-home-lens").pointerInput(this) {
        val pad = 3.dp.toPx() // LineChart with RecentChartScale
        fun move(x: Float) {
            cursor.value = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        try {
            detectHorizontalDragGestures(
                onDragStart = { move(it.x) },
                onDragEnd = { cursor.value = null },
                onDragCancel = { cursor.value = null },
            ) { change, _ -> move(change.position.x) }
        } finally { cursor.value = null }
    }
}

internal fun Modifier.homeChartDescription(metric: Metric, lens: Boolean): Modifier =
    if (!lens && metric == Metric.TEMP) this
    else clearAndSetSemantics {
        contentDescription = "График · " + metric.title + if (lens) ". Проведи по графику, чтобы увидеть замер" else ""
    }

@Composable
internal fun LabHomeDial(
    metric: Metric, amount: Double, accent: Color, live: Boolean,
    animate: Boolean, inspecting: Long?, onRotate: (() -> Unit)?,
) {
    val action = if (onRotate == null) Modifier else Modifier.testTag("lab-home-dial")
        .frameAction(accent, "Сменить показатель", onClick = onRotate)
    Column(Modifier.fillMaxWidth().then(action)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth / LocalDensity.current.fontScale
            val icon = when (metric) {
                Metric.TEMP -> Icons.Filled.Thermostat
                Metric.ALTITUDE -> Icons.Filled.Terrain
                Metric.PRESSURE -> Icons.Filled.Speed
                Metric.HUMIDITY -> Icons.Filled.WaterDrop
                Metric.BATTERY -> Icons.Filled.BatteryFull
            }
            val label = when {
                inspecting != null -> Fmt.time(inspecting)
                metric == Metric.TEMP -> if (width < 117.dp) "Датчик" else "На приборе"
                metric == Metric.ALTITUDE -> "Высота"
                else -> metric.title
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (width >= 110.dp) Icon(icon, metric.title, Modifier.size(16.dp), tint = accent)
                Text(label.uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.sp, color = if (inspecting == null) Palette.TextDim else accent)
                if (onRotate != null && inspecting == null && width >= 90.dp) {
                    Icon(Icons.Filled.SwapHoriz, null, Modifier.size(16.dp), tint = Palette.TextDim)
                }
            }
        }
        val value = when {
            !amount.isFinite() -> "—"
            metric == Metric.TEMP -> Fmt.signed(amount).removePrefix("+") + "°"
            metric == Metric.ALTITUDE -> Fmt.signed(amount, 0)
            else -> Fmt.num(amount, metric.digits)
        }
        val unit = if (!amount.isFinite() || metric == Metric.TEMP) "" else metric.unit
        val reserve = when (metric) {
            Metric.TEMP -> "−00,0°"
            Metric.ALTITUDE -> "−000"
            Metric.PRESSURE -> "0000,0"
            else -> "000"
        }
        // Avoid animating between unrelated units or between historical samples.
        key(metric) {
            HikeDisplayValue(value, reserve, animate = animate && inspecting == null, stale = !live, unit = unit)
        }
    }
}
