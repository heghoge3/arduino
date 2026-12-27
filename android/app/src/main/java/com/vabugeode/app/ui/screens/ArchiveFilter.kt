package com.vabugeode.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The map preview contains an actual route, never a bridge across a gap. */
internal enum class ArchiveFilter(val title: String) {
    ALL("Все"), MARKS("С метками"), TRACK("С треком"), FINISHED("Завершены"),
    INTERRUPTED("Прерваны"), LOCAL("Только на телефоне");

    fun accepts(row: HikeSummary) = when (this) {
        ALL -> true
        MARKS -> row.marks > 0
        TRACK -> row.preview.isNotEmpty()
        FINISHED -> row.phase == HikeStateMsg.ENDED
        INTERRUPTED -> row.phase == HikeStateMsg.RECOVERY
        LOCAL -> row.localOnly
    }
}

@Composable
internal fun ArchiveFilters(selected: ArchiveFilter, change: (ArchiveFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        for (filter in ArchiveFilter.entries) {
            val active = filter == selected
            Row(
                Modifier.frameAction(Palette.Geo, selected = active) {
                    change(if (active) ArchiveFilter.ALL else filter)
                }.heightIn(min = 48.dp).widthIn(min = 64.dp).padding(vertical = 5.dp)
                    .readingPanelSurface(if (active) Palette.Geo else Palette.Outline)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SignalLamp(Palette.Geo, lit = active)
                Text(filter.title, style = MaterialTheme.typography.labelLarge,
                    color = if (active) Palette.Geo else Palette.TextDim)
            }
        }
    }
}

private val compactDate = Regex("""(\d{1,2})[./](\d{1,2})(?:[./](\d{4}))?""")
private val printedDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))
private val month = DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))
internal fun String.archiveText() = trim().lowercase(Locale.ROOT).replace('ё', 'е')

/** Numeric dates may fall on any day of a multi-day hike, in the same zone as its heading. */
internal class ArchiveQuery(text: String, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val needle = text.archiveText()
    private val numeric = compactDate.matchEntire(needle)?.destructured
    private val day = numeric?.let { (d, m, _) -> runCatching { MonthDay.of(m.toInt(), d.toInt()) }.getOrNull() }
    private val year = numeric?.component3()?.toIntOrNull()
    private val iso = if (needle.length == 10 && needle[4] == '-') {
        runCatching { LocalDate.parse(needle) }.getOrNull()
    } else null

    fun matches(row: HikeSummary, title: String): Boolean {
        if (needle.isEmpty() || needle in title.archiveText()) return true
        val start = Instant.ofEpochMilli(row.startMs).atZone(zone).toLocalDate()
        if (needle in printedDate.format(start).archiveText() || needle in month.format(start).archiveText()) return true
        if (day == null && iso == null) return false
        val end = Instant.ofEpochMilli((row.completedAtMs ?: row.endMs).coerceAtLeast(row.startMs))
            .atZone(zone).toLocalDate()
        if (iso != null) return iso in start..end
        if (day == null) return false
        if (year != null) return day.isValidYear(year) && day.atYear(year) in start..end
        // At most eight years between two leap days. Do not iterate over untrusted timestamps.
        return (start.year..minOf(end.year, start.year + 8)).any {
            day.isValidYear(it) && day.atYear(it) in start..end
        }
    }
}
