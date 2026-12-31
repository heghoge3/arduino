package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.round

internal data class MemoryBand(
    val kind: HikeMeasurementKind,
    val colors: List<Color?>,
    val low: Double,
    val high: Double,
) {
    val label: String get() {
        val a = Fmt.num(low, kind.digits)
        val b = Fmt.num(high, kind.digits)
        return (if (a == b) a else "$a…$b") + " " + kind.unit
    }
}

// Read the same points as the time cursor. Missing spans remain cuts in the colour ribbon.
internal fun memoryBand(reading: HikeMeasurement, start: Long, end: Long, width: Int = 144): MemoryBand? {
    if (start >= end || width < 1 || reading.points.size < 2) return null
    val height = when (reading.kind) {
        HikeMeasurementKind.TEMPERATURE -> false
        HikeMeasurementKind.ALTITUDE -> true
        else -> return null
    }
    val values = List(width) { i ->
        val time = start + ((i + .5) / width * (end - start)).toLong()
        chartPointAt(reading.points, time, reading.breaks)?.second?.takeIf { it.isFinite() }
    }
    if (values.none { it != null }) return null
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    for ((time, number) in reading.points) {
        if (time in start..end && number.isFinite()) {
            low = minOf(low, number)
            high = maxOf(high, number)
        }
    }
    if (high < low) return null
    val base = if (height) Color(0xFF4075AB) else Color(0xFF5995FA)
    val mid = if (height) Palette.Humidity else Color(0xFFFFCF8A)
    val top = if (height) Color(0xFFF9F8D4) else Color(0xFFFF7256)
    return MemoryBand(reading.kind, values.map { v ->
        v ?: return@map null
        val ratio = if (high == low) .5f else ((v - low) / (high - low)).toFloat().coerceIn(0f, 1f)
        if (ratio < .5f) lerp(base, mid, ratio * 2f) else lerp(mid, top, ratio * 2f - 1f)
    }, low, high)
}

internal fun DrawScope.drawMemoryBand(band: MemoryBand, stops: List<Pair<Float, Float>>, played: Float) {
    val w = size.width / band.colors.size
    val thickness = 8.dp.toPx()
    for ((i, c) in band.colors.withIndex()) {
        // Whole pixel edges avoid a repeated seam where adjacent translucent samples meet.
        val x = round(w * i)
        val right = round(w * (i + 1))
        if (right <= x) continue
        drawRect(c ?: Palette.Outline, Offset(x, center.y - thickness / 2),
            Size(right - x, thickness), alpha = if (i < band.colors.size * played) 1f else .68f)
    }
    // Leave the original rest markers independent of the sensor colours.
    for ((from, to) in stops) {
        if (from >= played) continue
        val y = size.height - 1.dp.toPx()
        drawLine(Palette.Warn, Offset(size.width * from, y), Offset(size.width * minOf(to, played), y), 2.dp.toPx())
    }
}

@Composable
internal fun MemoryTools(
    bands: List<MemoryBand>, active: MemoryBand?, onSelect: (HikeMeasurementKind) -> Unit,
    speed: Long, changeSpeed: Boolean, onSpeed: (Long) -> Unit,
) {
    if (active == null && !changeSpeed) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (active != null) {
            val kind = active.kind
            val next = bands[(bands.indexOf(active) + 1) % bands.size]
            val description = kind.title + " " + active.label
            Row(Modifier.weight(1f).heightIn(min = 48.dp)
                .then(if (bands.size > 1) Modifier.frameAction(kind.color, next.kind.title) { onSelect(next.kind) } else Modifier)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .padding(start = 4.dp, end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(kind.icon, null, Modifier.size(19.dp), tint = kind.color)
                Column(Modifier.weight(1f, fill = false)) {
                    Text(kind.title, style = MaterialTheme.typography.labelSmall,
                        color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(active.label, style = MaterialTheme.typography.labelMedium,
                        color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (bands.size > 1) Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(16.dp), tint = Palette.TextDim)
            }
        } else {
            Text("Скорость повтора", Modifier.padding(start = 6.dp).weight(1f),
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        if (changeSpeed) {
            var menu by remember { mutableStateOf(false) }
            Box {
                Row(Modifier.testTag("memory-speed").heightIn(min = 48.dp).frameAction(Palette.Geo, "Скорость повтора") { menu = true }
                    .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("×$speed", style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                    Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp), tint = Palette.Geo)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Palette.SurfaceHigh) {
                    for (n in listOf(60L, 150L, 300L, 600L, 1_200L)) {
                        DropdownMenuItem(text = {
                            Text("×$n   ${Fmt.num(n / 60.0, if (n % 60L == 0L) 0 else 1)} мин/с",
                                color = if (speed == n) Palette.Geo else Palette.Text,
                                style = MaterialTheme.typography.bodyMedium)
                        }, onClick = { menu = false; onSpeed(n) })
                    }
                }
            }
        }
    }
}

// A moment is a seek target only when the original review has a known position for it.
// Collapse ties so pressing next can never seek to the same instant.
internal fun memoryChapters(moments: List<HikeMoment>): List<HikeMoment> =
    visibleHikeMoments(moments, expanded = true).filter { it.hasPosition }.groupBy { it.time }.values.map { group ->
        group.firstOrNull { it.kind == MomentKind.START || it.kind == MomentKind.FINISH } ?: group.first()
    }

@Composable
internal fun MemoryChapters(moments: List<HikeMoment>, selected: Long, seek: (Long) -> Unit) {
    val chapters = remember(moments) { memoryChapters(moments) }
    if (chapters.size < 2) return
    val cursor = chapters.binarySearchBy(selected) { it.time }
    val previous = chapters.getOrNull(if (cursor >= 0) cursor - 1 else -cursor - 2)
    val next = chapters.getOrNull(if (cursor >= 0) cursor + 1 else -cursor - 1)
    val current = chapters.getOrNull(cursor) ?: previous ?: next ?: return
    Row(Modifier.fillMaxWidth().testTag("memory-chapters"), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { previous?.let { seek(it.time) } }, enabled = previous != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий момент",
                tint = if (previous != null) Palette.Text else Palette.Outline)
        }
        Row(Modifier.weight(1f).heightIn(min = 48.dp).frameAction(current.kind.color, "К моменту") { seek(current.time) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
            MomentIcon(current.kind, Modifier.size(19.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(current.label, style = MaterialTheme.typography.labelMedium, color = current.kind.color,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val value = current.value.takeIf { it.isNotBlank() && it != Fmt.time(current.time) }
                Text(Fmt.time(current.time) + (value?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelSmall,
                    color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = { next?.let { seek(it.time) } }, enabled = next != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий момент",
                tint = if (next != null) Palette.Text else Palette.Outline)
        }
    }
}
