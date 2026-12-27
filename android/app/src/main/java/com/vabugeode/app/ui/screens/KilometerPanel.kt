package com.vabugeode.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.KilometerReview
import com.vabugeode.app.data.KilometerSplit
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

private const val PAGE_SIZE = 5

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KilometerPanel(startMs: Long, report: KilometerReview, onMap: ((Long) -> Unit)?) {
    var expanded by rememberSaveable(startMs) { mutableStateOf(false) }
    var medianMode by rememberSaveable(startMs) { mutableStateOf(false) }
    var page by rememberSaveable(startMs) { mutableIntStateOf(0) }
    val lastPage = report.splits.lastIndex / PAGE_SIZE
    val current = page.coerceIn(0, lastPage)
    val requester = remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        HorizontalDivider(color = Palette.Outline)
        Column(Modifier.bringIntoViewRequester(requester)) {
            PanelDisclosure("Разбор километров", expanded, { expanded = !expanded })
            if (expanded) {
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    requester.bringIntoView()
                }
                KilometersHeader(report)
            }
        }
        if (!expanded) return@Column
        val median = report.median
        if (median != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelationKey("К прошлому", !medianMode, Modifier.weight(1f)) { medianMode = false }
                RelationKey("К медиане", medianMode, Modifier.weight(1f)) { medianMode = true }
            }
        }
        Spacer(Modifier.height(8.dp))
        val first = current * PAGE_SIZE
        val end = minOf(first + PAGE_SIZE, report.splits.size)
        val rows = report.splits.subList(first, end)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth / LocalDensity.current.fontScale < 222.dp
            Column {
                for (row in rows) {
                    SplitLine(row, report, if (medianMode) median else null, compact, onMap)
                    HorizontalDivider(color = Palette.Outline)
                }
            }
        }
        if (lastPage > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(enabled = current > 0, onClick = { page = current - 1 }) {
                    Icon(Icons.Outlined.ChevronLeft, "Предыдущие километры",
                        tint = if (current > 0) Palette.Geo else Palette.TextFaint.copy(alpha = .45f))
                }
                Text("${first + 1}–$end из ${report.splits.size}", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge, color = Palette.Geo, textAlign = TextAlign.Center)
                IconButton(enabled = current < lastPage, onClick = { page = current + 1 }) {
                    Icon(Icons.Outlined.ChevronRight, "Следующие километры",
                        tint = if (current < lastPage) Palette.Geo else Palette.TextFaint.copy(alpha = .45f))
                }
            }
        }
        val tail = report.remainingMeters
        val hint = buildList {
            if (median != null) add("Минус — быстрее, плюс — медленнее.")
            if (tail > 0.0) {
                val remainder = if (tail < 1.0) "меньше 1" else tail.toInt().toString()
                add("Вне сравнения · $remainder м")
            }
        }
        if (hint.isNotEmpty()) Text(hint.joinToString("\n"), Modifier.padding(vertical = 8.dp),
            color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KilometersHeader(report: KilometerReview) {
    val fastest = report.fastest
    if (fastest == null) {
        Text("Нет полных километров с непрерывной записью", color = Palette.Warn,
            style = MaterialTheme.typography.bodyMedium)
        return
    }
    Column(Modifier.fillMaxWidth().recessedDisplay().padding(horizontal = 12.dp, vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (LocalDensity.current.fontScale > 1.4f) "Темп · мин/км" else "В движении · мин/км", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PaceStat("Лучший №${fastest.number}", checkNotNull(fastest.seconds), Palette.Good)
            report.median?.let { PaceStat("Медиана", it, Palette.Geo) }
            report.spread?.let { PaceStat("Разброс", it, Palette.Text) }
        }
        if (report.counted < report.splits.size) {
            Text("В расчёте · ${report.counted} из ${report.splits.size}", color = Palette.Warn,
                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PaceStat(label: String, seconds: Int, tint: Color) {
    Column(Modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Fmt.pace(seconds), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = Fonts.Pixel,
            fontSize = 30.sp), color = tint)
        Text(label, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun RelationKey(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (active) Palette.Geo else Palette.TextDim
    val shape = RoundedCornerShape(6.dp)
    ConsoleKey(color, onClick, modifier.border(1.dp, if (active) color else Palette.Outline, shape)
        .clip(shape), selected = active) {
        Text(text, Modifier.padding(6.dp), color = color, style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun SplitLine(
    row: KilometerSplit, report: KilometerReview, median: Int?, compact: Boolean, onMap: ((Long) -> Unit)?,
) {
    val seconds = row.seconds
    val best = seconds != null && seconds == report.fastest?.seconds
    val delta = if (median != null && seconds != null) seconds - median else row.previousDelta
    val color = when {
        delta == null || delta == 0 -> Palette.TextDim
        delta < 0 -> Palette.Good
        else -> Palette.Warn
    }
    val time = row.gpsTimeMs
    val link = if (time != null && onMap != null) "Открыть на карте · км ${row.number}" else null
    val target = if (time != null && onMap != null) {
        Modifier.quietClick(link) { onMap(time) }.heightIn(min = 48.dp)
    } else Modifier
    Column(Modifier.fillMaxWidth().then(target).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        if (row.breakBefore) Text("После разрыва", color = Palette.Warn, style = MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Км ${row.number}", color = if (best) Palette.Good else Palette.TextDim,
                    style = MaterialTheme.typography.bodyMedium)
                if (best) Icon(Icons.Outlined.Star, "Лучший темп", Modifier.size(15.dp), tint = Palette.Good)
            }
            if (seconds == null) {
                Text(if (row.interrupted) "Разрыв записи" else "Нет темпа", color = Palette.Warn,
                    style = MaterialTheme.typography.labelMedium)
            } else {
                Text(Fmt.pace(seconds), color = if (best) Palette.Good else Palette.Text,
                    style = MaterialTheme.typography.titleMedium)
                if (!compact && report.median != null) {
                    DeltaReading(delta, color, Modifier.weight(1f))
                }
                if (link != null) Icon(Icons.Outlined.Place, link, Modifier.size(17.dp), tint = Palette.Geo)
            }
        }
        if (seconds != null && report.median != null && compact) {
            DeltaReading(delta, color, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DeltaReading(delta: Int?, color: Color, modifier: Modifier) {
    val text = when {
        delta == null -> "—"
        delta == 0 -> "0:00"
        else -> (if (delta < 0) "−" else "+") + Fmt.pace(abs(delta))
    }
    Text(text, modifier, style = MaterialTheme.typography.labelLarge, color = color, textAlign = TextAlign.End)
}
