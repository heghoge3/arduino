package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.components.fittedLabel
import kotlin.math.roundToInt

@Stable
internal class MapRuler {
    var active by mutableStateOf(false)
        private set
    var points by mutableStateOf(emptyList<RulerPoint>())
        private set

    fun start() { active = true }
    fun close() {
        active = false
        points = emptyList()
    }
    fun undo() {
        if (points.isNotEmpty()) points = points.dropLast(1)
    }
    fun tap(lat: Double, lon: Double) {
        if (!active || points.size >= RULER_LIMIT) return
        val point = rulerPoint(lat, lon) ?: return
        val last = points.lastOrNull()
        if (last == null || distanceM(last.lat, last.lon, point.lat, point.lon) >= 0.5) points = points + point
    }

    companion object {
        val saver = Saver<MapRuler, DoubleArray>(
            save = { ruler -> if (ruler.active) ruler.points.flatMap { listOf(it.lat, it.lon) }.toDoubleArray() else null },
            restore = { coordinates ->
                MapRuler().apply {
                    start()
                    for (i in 0 until coordinates.lastIndex step 2) tap(coordinates[i], coordinates[i + 1])
                }
            },
        )
    }
}

@Composable
internal fun rememberRuler() = rememberSaveable(saver = MapRuler.saver) { MapRuler() }

@Composable
internal fun RulerButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.Filled.Straighten, "Линейка", Modifier.size(23.dp), tint = Palette.Geo)
    }
}

@Composable
internal fun RulerBar(ruler: MapRuler, modifier: Modifier = Modifier) {
    val pins = ruler.points
    val meters = remember(pins) { rulerMeters(pins) }
    val label = when {
        pins.isEmpty() -> "Коснитесь карты"
        pins.size == 1 -> "Ещё одна точка"
        meters < 999.5 -> "${meters.roundToInt()} м"
        else -> "${Fmt.num(meters / 1000, if (meters < 10_000) 2 else 1)} км"
    }
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 5.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            if (pins.size < 2) Text(label, color = Palette.Text, style = MaterialTheme.typography.labelLarge)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Straighten, "Измерено", Modifier.size(22.dp), tint = Palette.Warn)
                Spacer(Modifier.width(8.dp))
                BoxWithConstraints(Modifier.weight(1f)) {
                    Text(label, color = Palette.Warn, maxLines = 1,
                        style = fittedLabel(label, MaterialTheme.typography.titleMedium, constraints.maxWidth))
                }
            }
            if (pins.size == RULER_LIMIT) Text("До $RULER_LIMIT точек", color = Palette.Warn,
                style = MaterialTheme.typography.labelSmall)
        }
        IconButton(onClick = ruler::undo, enabled = pins.isNotEmpty()) {
            Icon(Icons.AutoMirrored.Filled.Undo, "Убрать последнюю точку", tint =
                if (pins.isNotEmpty()) Palette.Geo else Palette.TextFaint)
        }
        IconButton(onClick = ruler::close) {
            Icon(Icons.Filled.Close, "Закрыть линейку", tint = Palette.Text)
        }
    }
}
