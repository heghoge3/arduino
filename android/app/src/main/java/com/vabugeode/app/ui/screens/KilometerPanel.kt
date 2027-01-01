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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.vabugeode.app.data.KilometerPace
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.KilometerReview
import com.vabugeode.app.data.KilometerSplit
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KilometerPanel(
    startMs: Long,
    intervals: List<KilometerPace>,
    report: KilometerReview?,
    fastest: Int?,
    legacy: Boolean,
    onMap: ((Long) -> Unit)?,
) {
    var expanded by rememberSaveable(startMs) { mutableStateOf(report != null) }
    var medianMode by rememberSaveable(startMs) { mutableStateOf(false) }
    val median = report?.median
    val requester = remember { BringIntoViewRequester() }
    var reveal by remember { mutableStateOf(false) }
    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Palette.Outline)
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester)) {
        Row(
            Modifier.fillMaxWidth().quietClick {
                expanded = !expanded
                reveal = expanded
            }.heightIn(min = 48.dp)
                .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Все интервалы (${intervals.size})", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, color = Palette.Text)
            Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                null, Modifier.size(18.dp), tint = Palette.Geo)
        }
        if (!expanded) return@Column
        // Opening the list by hand may scroll it into view. Never move the page as data loads.
        LaunchedEffect(reveal) {
            if (reveal) {
                withFrameNanos { }
                requester.bringIntoView()
                reveal = false
            }
        }
        if (median != null) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelationKey("К прошлому", !medianMode, Modifier.weight(1f)) { medianMode = false }
                RelationKey("К медиане", medianMode, Modifier.weight(1f)) { medianMode = true }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = (maxWidth - 24.dp) / LocalDensity.current.fontScale < 254.dp
            PaceHoursList(Modifier.fillMaxWidth().heightIn(max = 240.dp).testTag("pace-intervals")) {
                items(intervals.size) { index ->
                    val interval = intervals[index]
                    val split = report?.interval(index)
                    val partial = report != null && index == report.splits.size
                    SplitLine(
                        interval.intervalLabel(index, legacy), interval.seconds, split, index == fastest,
                        interrupted = interval.interrupted,
                        compare = median != null && !partial, reserveDelta = partial && median != null,
                        median = median.takeIf { medianMode },
                        compact = compact, onMap = onMap,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KilometersHeader(report: KilometerReview) {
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
    label: String, seconds: Int?, split: KilometerSplit?, best: Boolean, interrupted: Boolean, compare: Boolean,
    reserveDelta: Boolean, median: Int?, compact: Boolean, onMap: ((Long) -> Unit)?,
) {
    val delta = if (median != null && seconds != null) seconds - median else split?.previousDelta
    val color = when {
        delta == null || delta == 0 -> Palette.TextDim
        delta < 0 -> Palette.Good
        else -> Palette.Warn
    }
    val time = split?.gpsTimeMs
    val link = if (time != null && onMap != null) "Открыть на карте · ${label.replaceFirstChar { it.lowercase() }}" else null
    val target = if (link != null && time != null && onMap != null) {
        Modifier.quietClick(link) { onMap(time) }
    } else Modifier
    @Composable fun Name(modifier: Modifier) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = if (best) Palette.Good else Palette.TextDim,
                style = if (label.length > 7) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium)
            if (best) Icon(Icons.Outlined.Star, "Лучший темп", Modifier.size(15.dp), tint = Palette.Good)
        }
    }
    @Composable fun Pace() {
        if (seconds == null) {
            Text(if (interrupted) "Разрыв записи" else "Нет темпа", color = Palette.Warn,
                style = MaterialTheme.typography.labelMedium)
        } else {
            Text(buildAnnotatedString {
                append(Fmt.pace(seconds))
                withStyle(SpanStyle(fontSize = 11.sp, color = if (best) Palette.Good else Palette.TextDim)) {
                    append(" мин/км")
                }
            }, color = if (best) Palette.Good else Palette.Text, style = MaterialTheme.typography.titleMedium)
        }
    }
    @Composable fun Pin() {
        if (link != null) Icon(Icons.Outlined.Place, link, Modifier.size(18.dp), tint = Palette.Geo)
        else if (onMap != null) Spacer(Modifier.size(18.dp))
    }
    Column(Modifier.fillMaxWidth().then(target).heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
        HorizontalDivider(color = Palette.Outline)
        Column(Modifier.fillMaxWidth().heightIn(min = 47.dp).padding(vertical = 6.dp),
            verticalArrangement = Arrangement.Center) {
            if (split?.breakBefore == true) Text("После разрыва", color = Palette.Warn, style = MaterialTheme.typography.labelMedium)
            if (compact) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Name(Modifier.weight(1f))
                    Pin()
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Pace()
                    if (compare && seconds != null) DeltaReading(delta, color, Modifier.weight(1f))
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Name(Modifier.weight(1f))
                    Pace()
                    if (compare && seconds != null) DeltaReading(delta, color, Modifier.weight(.72f))
                    else if (reserveDelta && seconds != null) Spacer(Modifier.weight(.72f))
                    Pin()
                }
            }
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
