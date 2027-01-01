package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeDay
import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.dailyBreakdown
import com.vabugeode.app.data.spansDays
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HikeDaysPanel(
    review: HikeReview, route: HikeReplay, temperatures: List<Pair<Long, Double>>, onMap: (Long) -> Unit,
) {
    if (!review.spansDays()) return
    var expanded by rememberSaveable(review.startMs) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().quietClick { expanded = !expanded }.heightIn(min = 52.dp)
            .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
            .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(21.dp), tint = Palette.Geo)
            Text("По дням", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                null, Modifier.size(20.dp), tint = Palette.Geo)
        }
        if (!expanded) return@Column
        val days = key(review, route, temperatures) {
            produceState<List<HikeDay>?>(null) {
                value = withContext(Dispatchers.Default) { review.dailyBreakdown(temperatures, route) }
            }.value
        }
        if (days.isNullOrEmpty()) {
            Text(if (days == null) "Считаем…" else "Нет данных", Modifier.padding(bottom = 10.dp),
                color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val longest = remember(days) { days.maxOf { it.activity.meters } }
        val format = remember(days) {
            val year = days.first().date.year != days.last().date.year
            DateTimeFormatter.ofPattern(if (year) "d MMM yyyy" else "d MMMM", Locale("ru"))
        }
        // A short trip opens inline. Longer trips keep one scrolling surface
        // and a bounded number of composed rows even at large font sizes.
        var offset by rememberSaveable(review.startMs, review.endMs) { mutableIntStateOf(0) }
        val from = offset.coerceIn(0, days.lastIndex)
        val limit = minOf(from + 7, days.size)
        Column(Modifier.fillMaxWidth().testTag("hike-days")) {
            if (days.size > 7) {
                HorizontalDivider(color = Palette.Outline)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { offset = maxOf(0, from - 7) }, enabled = from > 0) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Предыдущие дни",
                            tint = if (from > 0) Palette.Geo else Palette.TextFaint.copy(alpha = 0.4f))
                    }
                    Text("${from + 1}–$limit из ${days.size}", Modifier.weight(1f), color = Palette.TextDim,
                        style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    IconButton(onClick = { offset = limit }, enabled = limit < days.size) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Следующие дни",
                            tint = if (limit < days.size) Palette.Geo else Palette.TextFaint.copy(alpha = 0.4f))
                    }
                }
            }
            for (i in from until limit) {
                HorizontalDivider(color = Palette.Outline)
                DayRow(days[i], format, longest, onMap)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayRow(day: HikeDay, format: DateTimeFormatter, longest: Double, onMap: (Long) -> Unit) {
    val time = day.gpsTimeMs
    val date = day.date.format(format)
    val action = if (time == null) Modifier else Modifier.quietClick("Открыть на карте · $date") { onMap(time) }
    val activity = day.activity
    val meters = activity.meters
    val accent = if (meters > 0 && meters == longest && day.missingMs == 0L) Palette.Good else Palette.Geo
    val distance = when {
        activity.knownMs == 0L -> null
        meters == 0.0 -> "0 м"
        meters < 1 -> "< 1 м"
        meters < 1000 -> "${meters.toInt()} м"
        else -> Fmt.num(meters / 1000, 2).trimEnd('0').trimEnd(',') + " км"
    }
    Column(Modifier.fillMaxWidth().then(action).testTag("day-${day.date}")
        .heightIn(min = 48.dp).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val large = LocalDensity.current.fontScale > 1.25f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(date, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (!large && distance != null) Text(distance, color = accent, style = MaterialTheme.typography.titleMedium)
            if (time != null) Icon(Icons.Outlined.Place, "На карте", Modifier.size(18.dp), tint = Palette.Geo)
        }
        if (large && distance != null) Text(distance, color = accent, style = MaterialTheme.typography.titleMedium)
        if (longest > 0 && activity.knownMs > 0) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(Palette.Outline)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((meters / longest).toFloat().coerceIn(0f,1f)).background(accent))
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val duration = when {
                activity.movingMs > 0 -> "В пути " + Fmt.activityDuration(activity.movingMs).removeSuffix(" 00 мин")
                activity.stoppedMs > 0 -> "Стоянка " + Fmt.activityDuration(activity.stoppedMs).removeSuffix(" 00 мин")
                else -> "Нет данных о движении"
            }
            Text(duration, Modifier.padding(end = 8.dp), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            if (day.lowC != null && day.highC != null) {
                val low = Fmt.signed(day.lowC)
                val high = Fmt.signed(day.highC)
                Text(if (low == high) "$low °C" else "$low…$high °C", color = Palette.Temp, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (day.missingMs > 0 && activity.knownMs > 0) {
            Text("Без данных о движении · ${Fmt.activityDuration(day.missingMs).removeSuffix(" 00 мин")}",
                color = Palette.Warn, style = MaterialTheme.typography.labelMedium)
        }
    }
}
