package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.format.DateTimeFormatter
import java.util.Locale

private val calendarMonthName = DateTimeFormatter.ofPattern("LLLL", Locale("ru"))

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.startCalendar(
    years: List<ArchiveStartYear>,
    expanded: String?,
    select: (String?) -> Unit,
    trips: LazyListScope.(List<HikeSummary>) -> Unit,
) {
    for (year in years) {
        item("year-${year.year}") {
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) { heading() },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(year.year.toString(), Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Text("Дни старта ·\u00a0${year.days}", Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
            }
        }
        for (row in year.rows) {
            val id = "days-${row.first().date}"
            val active = row.firstOrNull { expanded == "$id:${it.date}" && it.hikes.isNotEmpty() }
            item(id) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (month in row) {
                        MonthGrid(month, active == month, Modifier.weight(1f)) {
                            select(if (active == month) null else "$id:${month.date}")
                        }
                    }
                }
            }
            if (active != null) trips(active.hikes)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarTripCaption(date: String, time: String, km: Double?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("$date, $time", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        Text(archiveDistanceLabel(km), style = MaterialTheme.typography.labelMedium,
            color = if (km == null) Palette.TextDim else Palette.Geo)
    }
}

@Composable
private fun MonthGrid(month: ArchiveStartMonth, expanded: Boolean, modifier: Modifier, toggle: () -> Unit) {
    val color = ArchiveSeason.from(month.date.month).accent
    val empty = month.days == 0
    val name = month.date.format(calendarMonthName).replaceFirstChar { it.uppercase() }
    val title = "$name ${month.date.year}"
    val action = if (empty) Modifier else Modifier
        .frameAction(color, if (expanded) "Скрыть походы" else "Показать походы", onClick = toggle)
        .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
    Column(
        modifier.then(action)
            .then(if (expanded) Modifier.border(1.dp, color, RoundedCornerShape(7.dp)) else Modifier)
            .readingPanelSurface(if (expanded) color else Palette.Outline)
            .semantics(mergeDescendants = true) {
                contentDescription = if (empty) "$title. Нет походов"
                else "$title. Дней со стартом ${month.days}. Походов ${month.hikes.size}"
            }.padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(name.take(3), Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelLarge,
            color = if (empty) Palette.TextFaint else color)
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            val step = minOf(size.width / 7f, size.height / 6f)
            val left = (size.width - step * 7) / 2
            val top = (size.height - step * 6) / 2
            val dim = lerp(Palette.Outline, Palette.TextDim, if (empty) .07f else .24f)
            for (day in 1..month.date.lengthOfMonth()) {
                val index = month.firstCell + day - 1
                val x = left + (index % 7 + .5f) * step
                val y = top + (index / 7 + .5f) * step
                if (month.startedOn(day)) {
                    val half = step * .39f
                    drawRoundRect(color, Offset(x - half, y - half), Size(half * 2, half * 2),
                        CornerRadius(step * .12f))
                } else drawCircle(dim, step * .22f, Offset(x, y))
            }
        }
    }
}
