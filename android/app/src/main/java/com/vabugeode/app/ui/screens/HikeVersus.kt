package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun HikeVersus(
    now: HikeSummary, history: List<HikeSummary>, liveDevice: String, liveHike: Long?,
    paths: @Composable (HikeSummary) -> Unit = {},
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val earlier = remember(now, history, liveDevice, liveHike, expanded) {
        earlierHikes(now, history, liveDevice, liveHike, expanded)
    }
    if (earlier.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp).testTag("hike-versus")) {
        PanelDisclosure("Тогда и сейчас", expanded, {
            expanded = !expanded
            picking = false
        })
        if (!expanded) return@Column
        val matched = selected?.let { requested -> earlier.firstOrNull { it.pairKey() == requested } }
        if (selected != null && matched == null) SideEffect { selected = null }
        val before = matched ?: earlier.first()
        val duplicates = remember(earlier) {
            earlier.groupingBy { it.startMs / 60_000 to it.name }.eachCount().filterValues { it > 1 }.keys
        }
        fun disambiguate(hike: HikeSummary) = (hike.startMs / 60_000 to hike.name) in duplicates
        val rows = remember(before, now) { pairReadings(before, now) }
        HorizontalDivider(color = Palette.Outline)
        val choose = if (earlier.size > 1) Modifier.quietClick("Выбрать другой поход") { picking = !picking }
            else Modifier
        Row(Modifier.fillMaxWidth().then(choose).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            ComparisonHike(before, disambiguate(before), Modifier.weight(1f))
            if (earlier.size > 1) {
                Icon(if (picking) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    "Выбрать другой поход", Modifier.size(22.dp), tint = Palette.Geo)
            }
        }
        if (picking && earlier.size > 1) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 212.dp).testTag("hike-versus-options")) {
                items(earlier.filterNot { it.pairKey() == before.pairKey() }, key = { it.pairKey() }) { option ->
                    HorizontalDivider(color = Palette.Outline)
                    ComparisonHike(option, disambiguate(option), Modifier.fillMaxWidth().quietClick {
                        selected = option.pairKey()
                        picking = false
                    }.heightIn(min = 54.dp))
                }
            }
        } else {
            if (before.preview.isNotEmpty() && now.preview.isNotEmpty()) {
                key(before.device, before.hike, before.contentRevision, now.device, now.hike, now.contentRevision) {
                    paths(before)
                }
            }
            rows.forEach { row ->
                HorizontalDivider(color = Palette.Outline)
                ComparisonLine(row)
            }
        }
    }
}

@Composable
private fun ComparisonHike(hike: HikeSummary, disambiguate: Boolean, modifier: Modifier) {
    val name = hike.name?.takeIf(String::isNotBlank)
    val title = when {
        name != null && disambiguate && hike.number != null -> "№${hike.number} · $name"
        name != null -> name
        else -> hike.number?.let { "Поход $it" } ?: "Поход"
    }
    Column(modifier.padding(vertical = 7.dp)) {
        Text(title,
            color = Palette.Text, style = MaterialTheme.typography.titleMedium,
            maxLines = 4, overflow = TextOverflow.Ellipsis)
        Text(Fmt.dateTime(hike.startMs), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComparisonLine(row: PairReading) {
    val tint = when (row.metric) {
        PairMetric.DISTANCE -> Palette.Geo
        PairMetric.ELAPSED -> Palette.Text
        PairMetric.LOW -> Palette.Cold
        PairMetric.HIGH -> Palette.Temp
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(row.metric.label, Modifier.padding(end = 8.dp), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            Text(buildAnnotatedString {
                val numbers = SpanStyle(fontFamily = Fonts.Pixel, fontWeight = FontWeight.Normal, fontSize = 26.sp)
                row.delta.split(' ').forEachIndexed { index, piece ->
                    if (index > 0) append(" ")
                    if (index % 2 == 0) withStyle(numbers) { append(piece) } else append(piece)
                }
            }, color = tint, style = MaterialTheme.typography.labelLarge)
        }
        FlowRow(Modifier.clearAndSetSemantics {
            contentDescription = "Тогда ${row.before}. Сейчас ${row.now}"
        }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(row.before, color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = Palette.Geo)) { append("→ ") }
                append(row.now)
            }, color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
