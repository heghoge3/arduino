package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun WalkingStagesButton(review: HikeReview, route: HikeReplay?, onMap: ((Long) -> Unit)?) {
    val available = remember(review) {
        review.paceSummarySamples.isEmpty() && review.paceStops.any {
            it.endMs - it.startMs >= 5 * 60_000L && it.meters > 0 && it.meters < review.activity.meters
        }
    }
    if (!available) return
    var show by rememberSaveable(review.startMs) { mutableStateOf(false) }
    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Palette.Outline)
    Row(Modifier.fillMaxWidth().quietClick { show = true }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Между привалами", Modifier.weight(1f), color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.Geo)
    }
    if (show) WalkingStagesSheet(review, route, onMap) { show = false }
}

private const val ROWS = 4
private data class StageResult(val report: WalkingStages?, val locations: Set<Long>)

@Composable
private fun WalkingStagesSheet(
    review: HikeReview, route: HikeReplay?, onMap: ((Long) -> Unit)?, close: () -> Unit,
) {
    var threshold by rememberSaveable(review.startMs) { mutableIntStateOf(15) }
    var page by rememberSaveable(review.startMs, threshold) { mutableIntStateOf(0) }
    // A new threshold invalidates old numbers immediately, even on a long hike.
    val limit = threshold
    val result = key(review, limit, route) {
        produceState<StageResult?>(null) {
            value = withContext(Dispatchers.Default) {
                val stages = review.walkingStages(limit)
                StageResult(stages, stages?.restLocations(route).orEmpty())
            }
        }.value
    }
    HikeConfirmationSheet(onDismiss = close) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Между привалами", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = close) { Icon(Icons.Filled.Close, "Закрыть переходы") }
        }
        Text("Минимальный привал", color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().readingPanelSurface().selectableGroup()) {
            for (minutes in listOf(5, 15, 30)) {
                val active = minutes == threshold
                ConsoleKey(Palette.Geo, { threshold = minutes }, Modifier.weight(1f).heightIn(min = 48.dp), selected = active) {
                    Text("$minutes мин", color = if (active) Palette.Geo else Palette.TextDim,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val report = result?.report
        val longest = report?.longest
        if (longest == null) {
            Text(if (result == null) "Считаем переходы…" else "Для сравнения недостаточно замеров.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            return@HikeConfirmationSheet
        }
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Самый длинный переход")
            BigValue(Fmt.num(longest.metres / 1000.0, 2), "км", Palette.Geo, 32.sp)
            val separator = if (LocalDensity.current.fontScale > 1.25f) "\n" else "   "
            Text("Переходов · ${report.stages.size}${separator}Привалов · ${report.rests}",
                color = Palette.Text, style = MaterialTheme.typography.labelLarge)
            if (report.gaps > 0) Text("Разрывы записи · ${report.gaps}",
                color = Palette.Warn, style = MaterialTheme.typography.labelLarge)
        }
        val lastPage = report.stages.lastIndex / ROWS
        val current = page.coerceIn(0, lastPage)
        val first = current * ROWS
        if (lastPage > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { page = current - 1 }, enabled = current > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущие переходы")
                }
                Text("${current + 1} / ${lastPage + 1}", color = Palette.TextDim)
                IconButton(onClick = { page = current + 1 }, enabled = current < lastPage) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующие переходы")
                }
            }
        }
        val multiday = Fmt.dayMonth(review.startMs) != Fmt.dayMonth(review.endMs)
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            for (index in first until minOf(first + ROWS, report.stages.size)) {
                if (index != first) HorizontalDivider(color = Palette.Outline)
                val stage = report.stages[index]
                val open = if (onMap != null && stage.endMs in result.locations) ({
                    close()
                    onMap(stage.endMs)
                }) else null
                StageLine(index + 1, stage, longest.metres, multiday, open)
            }
        }
        Text("Привалы разделяют переходы. Короткие остановки входят в переход. Время без замеров разрывает его и не считается отдыхом.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StageLine(
    number: Int, stage: WalkingStage, longest: Double, multiday: Boolean, open: (() -> Unit)?,
) {
    val length = if (stage.metres < 999.5) "${stage.metres.roundToInt()} м" else "${Fmt.num(stage.metres / 1000.0, 2)} км"
    fun whenAt(ms: Long) = if (multiday) "${Fmt.dayMonth(ms)} ${Fmt.time(ms)}" else Fmt.time(ms)
    val interval = "${whenAt(stage.startMs)} – ${whenAt(stage.endMs)}"
    val wide = LocalDensity.current.fontScale <= 1.25f && !multiday
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("№$number · $length", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            if (wide) Text(interval, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        if (!wide) Text(interval, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
        Meter((stage.metres / longest).toFloat(), Palette.Geo, height = 5.dp)
        Text("В движении · ${Fmt.activityDuration(stage.movingMs)}", color = Palette.TextDim,
            style = MaterialTheme.typography.labelLarge)
        if (stage.shortStopsMs > 0) Text("Остановки · ${Fmt.activityDuration(stage.shortStopsMs)}",
            color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
        val rest = stage.restAfterMs
        if (stage.gapAfter) Text("Дальше разрыв записи", color = Palette.Warn, style = MaterialTheme.typography.labelLarge)
        if (rest != null) {
            val link = if (open != null) Modifier.quietClick("Показать привал после перехода $number на карте", onClick = open)
                .heightIn(min = 48.dp) else Modifier
            Row(Modifier.fillMaxWidth().then(link), verticalAlignment = Alignment.CenterVertically) {
                Text("Привал · ${Fmt.activityDuration(rest)}", Modifier.weight(1f), color = Palette.Warn,
                    style = MaterialTheme.typography.labelLarge)
                if (open != null) Icon(Icons.Outlined.Place, "Привал на карте", tint = Palette.Geo, modifier = Modifier.size(19.dp))
            }
        }
    }
}
