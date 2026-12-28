package com.vabugeode.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WalkingStagesButton(review: HikeReview, route: HikeReplay?, onMap: ((Long) -> Unit)?) {
    if (review.paceStops.isEmpty() || review.paceSummarySamples.isNotEmpty()) return
    var expanded by rememberSaveable(review.startMs) { mutableStateOf(false) }
    val report = key(review) {
        produceState<WalkingStages?>(null) {
            value = withContext(Dispatchers.Default) { review.walkingStages() }
        }.value
    } ?: return
    if (report.rests == 0) return
    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Palette.Outline)
    Row(Modifier.fillMaxWidth().quietClick { expanded = !expanded }.heightIn(min = 48.dp)
        .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Между привалами", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.labelLarge)
        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            null, Modifier.size(18.dp), tint = Palette.Geo)
    }
    if (!expanded) return
    val locations = key(report, route, onMap != null) {
        produceState<Set<Long>>(emptySet()) {
            if (onMap != null) value = withContext(Dispatchers.Default) { report.restLocations(route) }
        }.value
    }
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        requester.bringIntoView()
    }
    // Let the page keep scrolling at the edges of a long sequence of rests.
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).padding(horizontal = 12.dp)
        .bringIntoViewRequester(requester).testTag("walking-stages")) {
        items(report.stages.size) { index ->
            val stage = report.stages[index]
            val distance = when {
                stage.metres < 1 -> "< 1 м"
                stage.metres < 1000 -> "${stage.metres.toInt()} м"
                else -> Fmt.num(stage.metres / 1000.0, 2).trimEnd('0').trimEnd(',') + " км"
            }
            val open = if (onMap != null && stage.endMs in locations) {
                { onMap(stage.endMs) }
            } else null
            HorizontalDivider(color = Palette.Outline)
            Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(18.dp), tint = Palette.Geo)
                Text("Пройдено", Modifier.weight(1f), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                Text(distance, color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
            }
            if (stage.restAfterMs != null) {
                val target = if (open != null) Modifier.quietClick("Открыть привал на карте", onClick = open) else Modifier
                Row(Modifier.fillMaxWidth().then(target).heightIn(min = 48.dp).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Icon(Icons.Outlined.Pause, null, Modifier.size(18.dp), tint = Palette.Warn)
                    Text("Привал · ${Fmt.activityDuration(stage.restAfterMs)}", Modifier.weight(1f),
                        color = Palette.Warn, style = MaterialTheme.typography.labelLarge)
                    if (open != null) Icon(Icons.Outlined.Place, "Привал на карте", Modifier.size(18.dp), tint = Palette.Geo)
                }
            } else if (stage.gapAfter) {
                Text("Разрыв записи", Modifier.padding(start = 27.dp, bottom = 8.dp),
                    color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
