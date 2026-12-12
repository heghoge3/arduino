package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.distanceM
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.*

internal data class ReturnBearing(val meters: Double, val degrees: Int?)

// Use recorded fixes only. A replay may contain gaps interpolated from step counts.
internal fun returnAnchor(track: List<TrackPoint>, startMs: Long): TrackPoint? =
    track.firstOrNull {
        it.tsUtcMs >= startMs && it.isRoutePoint() && !it.spoof &&
            (it.src == PositionSource.START || (it.src == PositionSource.GPS && it.hdop > 0 && it.hdop <= 5))
    }

internal fun returnBearing(anchor: TrackPoint, current: DeviceStatus, live: Boolean): ReturnBearing? {
    val gps = current.gps
    if (!live || !current.recording || current.timeUtcMs < anchor.tsUtcMs ||
        current.positionSource != PositionSource.GPS || gps.spoof || gps.recovering ||
        gps.fix !in listOf(GpsFix.FIX_2D, GpsFix.FIX_3D) || !(gps.hdop > 0 && gps.hdop <= 5)
    ) return null
    val lat = current.lat?.takeIf { it in -90.0..90.0 } ?: return null
    val lon = current.lon?.takeIf { it in -180.0..180.0 } ?: return null
    val meters = distanceM(lat, lon, anchor.lat, anchor.lon)
    // Suppress unstable bearings near the target, at a pole and near the antipode.
    if (meters < 25 || abs(lat) == 90.0 || PI * 6_371_000 - meters < 25) return ReturnBearing(meters, null)
    val from = Math.toRadians(lat)
    val to = Math.toRadians(anchor.lat)
    val delta = Math.toRadians(anchor.lon - lon)
    val y = sin(delta) * cos(to)
    val x = cos(from) * sin(to) - sin(from) * cos(to) * cos(delta)
    return ReturnBearing(meters, (Math.toDegrees(atan2(y, x)).roundToInt() + 360) % 360)
}

@Composable
internal fun ReturnBearingDialog(
    anchor: TrackPoint?,
    status: DeviceStatus?,
    live: Boolean,
    syncing: Boolean,
    onClose: () -> Unit,
) {
    val result = if (anchor != null && status != null && !syncing) returnBearing(anchor, status, live) else null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("К старту по прямой") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    syncing -> Text("Загружаем начало трека…")
                    anchor == null -> Text("В записи пока нет надёжной точки старта.")
                    else -> {
                        if (result != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                val angle = result.degrees
                                if (angle != null) NorthUpDial(angle)
                                Column(Modifier.weight(1f)) {
                                    if (result.meters < 1000) BigValue(Fmt.num(result.meters, 0), "м", Palette.Geo)
                                    else BigValue(Fmt.num(result.meters / 1000, 2), "км", Palette.Geo)
                                    if (angle != null) Text("$angle° · ${Fmt.compass(angle.toDouble())}", style = MaterialTheme.typography.titleMedium)
                                    else Text(if (result.meters < 25) "Ближе 25 м · азимут скрыт" else "Азимут недоступен")
                                }
                            }
                            if (result.degrees != null) {
                                Text("Вверху истинный север. Поворот телефона не меняет стрелку.", color = Palette.TextDim)
                            }
                        } else {
                            Text(when {
                                !live -> "Нет свежих данных с прибора."
                                status?.recording == false -> "Запись на паузе. Позиция не обновляется."
                                else -> "Для расчёта нужна надёжная позиция GPS."
                            }, color = Palette.Warn)
                        }
                        val label = if (anchor.src == PositionSource.START) "Заданный старт" else "Первая точка GPS"
                        Text("$label · ${Fmt.time(anchor.tsUtcMs)}\n${Fmt.coord(anchor.lat, anchor.lon)}", color = Palette.Geo)
                        if (anchor.src == PositionSource.GPS) {
                            Text("Начало GPS-трека может отличаться от места выхода.", color = Palette.TextDim)
                        }
                        Text("Расчёт по прямой не учитывает тропы и препятствия.", color = Palette.TextDim)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Закрыть") } },
    )
}

@Composable
private fun NorthUpDial(degrees: Int) {
    Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(64.dp)) {
            val r = size.minDimension / 2
            repeat(36) { tick ->
                rotate(tick * 10f) {
                    val major = tick % 9 == 0
                    drawLine(if (major) Palette.Text else Palette.TextFaint,
                        Offset(r, 0f), Offset(r, r * if (major) .19f else .09f), 1.dp.toPx())
                }
            }
            rotate(degrees.toFloat()) {
                drawPath(Path().apply {
                    moveTo(r, r * .27f)
                    lineTo(r * 1.32f, r * 1.46f)
                    lineTo(r, r * 1.2f)
                    lineTo(r * .68f, r * 1.46f)
                    close()
                }, Palette.Geo)
            }
        }
    }
}
