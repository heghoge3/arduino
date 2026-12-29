package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vabugeode.app.data.HikePace
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToLong

/** Use the same whole metre count as STATUS, including after a floating point km conversion. */
internal data class KilometreStep(val metres: Long) {
    val nextKm get() = metres / 1000 + 1
    val left get() = 1000 - (metres % 1000).toInt()
    val distance get() = "${metres / 1000},${(metres % 1000).toString().padStart(3, '0')}"
}

internal fun nextKilometre(distanceKm: Double?): KilometreStep? {
    if (distanceKm == null || distanceKm !in 0.0..(0xffff_ffffL / 1000.0)) return null
    return KilometreStep((distanceKm * 1000.0).roundToLong())
}

@Composable
internal fun glanceAction(
    device: String?, start: Long?, liveRecording: Boolean, distanceKm: Double?,
    elapsed: Long?, stopped: Long?, pace: HikePace?,
): Modifier {
    val step = if (liveRecording && start != null && start > 0) nextKilometre(distanceKm) else null
    // Do not reopen over a new hike or after a pause, lost link, or critical device warning.
    var show by remember(device, start, step != null) { mutableStateOf(false) }
    if (step == null) return Modifier
    if (show) KilometreGlance(step, elapsed, stopped, pace) { show = false }
    return Modifier.frameAction(Palette.Geo, "Крупно · до следующего километра") { show = true }
}

@Composable
private fun KilometreGlance(
    step: KilometreStep, elapsed: Long?, stopped: Long?, pace: HikePace?, close: () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth().readingPanelSurface()
                .verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("На ходу", style = MaterialTheme.typography.titleLarge, color = Palette.Text,
                    modifier = Modifier.weight(1f).padding(start = 6.dp))
                IconButton(onClick = close, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, "Закрыть крупные показания", tint = Palette.Geo)
                }
            }
            Column(
                Modifier.fillMaxWidth().recessedDisplay().padding(horizontal = 18.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("До ${step.nextKm} км", color = Palette.Text, style = MaterialTheme.typography.titleLarge)
                BigDistance(step.left)
                Canvas(Modifier.fillMaxWidth().height(9.dp)) {
                    val gap = 2.dp.toPx()
                    val stride = (size.width + gap) / 20
                    repeat(20) { i ->
                        val full = (stride - gap).coerceAtLeast(0f)
                        val filled = ((1000 - step.left) / 50f - i).coerceIn(0f, 1f)
                        val at = Offset(i * stride, 0f)
                        drawRect(Palette.Geo.copy(alpha = .14f), at, Size(full, size.height))
                        if (filled > 0) drawRect(Palette.Good, at, Size(full * filled, size.height))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                @Composable fun Distance() = Reading("Пройдено · км", step.distance, Palette.Geo)
                @Composable fun Other() {
                    when {
                        stopped != null -> Reading("Стоянка", Fmt.hikeClock(stopped), Palette.Warn)
                        pace != null -> Reading("Темп · мин/км", Fmt.pace(pace.secondsPerKm), Palette.Text)
                        elapsed != null -> Reading("В походе", Fmt.hikeClock(elapsed), Palette.Text)
                    }
                }
                if (maxWidth / LocalDensity.current.fontScale < 280.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Distance(); Other() }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Distance() }
                        Box(Modifier.weight(1f)) { Other() }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigDistance(left: Int) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            val size = with(LocalDensity.current) { 168.dp.toSp() }
            val large = MaterialTheme.typography.displayLarge.copy(fontSize = size, lineHeight = size)
            val fitted = fittedLabel("1000", large, constraints.maxWidth)
            Text(left.toString(), color = Palette.Good, style = fitted.copy(lineHeight = fitted.fontSize))
        }
        Text(" м", color = Palette.Good, style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
private fun Reading(title: String, value: String, tint: Color) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val size = with(LocalDensity.current) { 68.dp.toSp() }
            val style = MaterialTheme.typography.displayLarge.copy(fontSize = size)
            val fitted = fittedLabel(value, style, constraints.maxWidth)
            Text(value, color = tint, style = fitted.copy(lineHeight = fitted.fontSize))
        }
    }
}
