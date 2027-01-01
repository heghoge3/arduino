package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun PositionQrDialog(lat: Double, lon: Double, close: () -> Unit) {
    val code = remember(lat, lon) { PositionQr.at(lat, lon) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(12.dp).widthIn(max = 356.dp).fillMaxWidth()
                .readingPanelSurface().verticalScroll(rememberScrollState()).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Координаты", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, "Закрыть QR-код", tint = Palette.Geo)
                }
            }
            if (code == null) {
                Text("Нет координат", color = Palette.Warn)
            } else {
                val limit = (LocalConfiguration.current.screenHeightDp * 0.53f).dp.coerceAtLeast(148.dp)
                Canvas(
                    Modifier.widthIn(max = limit).fillMaxWidth().aspectRatio(1f)
                        .semantics { contentDescription = "QR-код координат" },
                ) {
                    // Draw square modules on whole physical pixels. Include four white modules on each side.
                    val pitch = (size.minDimension / (PositionQr.SIZE + 2 * PositionQr.MARGIN)).toInt()
                    if (pitch < 1) return@Canvas
                    val origin = ((size.minDimension.toInt() - PositionQr.SIZE * pitch) / 2).toFloat()
                    drawRect(Color.White)
                    for (y in 0 until PositionQr.SIZE) for (x in 0 until PositionQr.SIZE) {
                        if (code[x, y]) drawRect(
                            Color.Black, Offset(origin + pitch * x, origin + pitch * y),
                            Size(pitch.toFloat(), pitch.toFloat()),
                        )
                    }
                }
                val coords = code.uri.removePrefix("geo:").replace(",", ", ")
                Text(coords, color = Palette.Geo, style = MaterialTheme.typography.titleMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}
