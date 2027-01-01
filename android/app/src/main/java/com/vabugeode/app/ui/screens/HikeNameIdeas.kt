package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Suggestions use recorded facts only. No addresses, mark names, device IDs or calls to geocoders. */
internal fun hikeNameIdeas(h: HikeSummary, zone: ZoneId): List<String> {
    if (h.points < 1 || h.startMs <= 0 ||
        h.phase != null && h.phase != HikeStateMsg.ENDED) return emptyList()
    val finishMs = h.completedAtMs ?: h.endMs
    if (finishMs < h.startMs) return emptyList()
    val start = Instant.ofEpochMilli(h.startMs).atZone(zone)
    val end = Instant.ofEpochMilli(finishMs).atZone(zone)
    val ru = Locale.forLanguageTag("ru")
    val month = start.month.getDisplayName(TextStyle.FULL_STANDALONE, ru).replaceFirstChar { it.titlecase(ru) }
    val weekday = start.dayOfWeek.getDisplayName(TextStyle.FULL, ru).replaceFirstChar { it.titlecase(ru) }
    val overnight = start.toLocalDate() != end.toLocalDate()
    val span = finishMs - h.startMs
    val temperatures = h.tempMin in -80.0..80.0 && h.tempMax in h.tempMin..80.0
    return buildList {
        when {
            start.year != end.year -> add("На стыке лет")
            overnight && span < 86_400_000 -> add("Через полночь")
            span >= 86_400_000 -> add("День за днём")
        }
        when {
            temperatures && h.tempMin <= -1.0 && h.tempMax >= 1.0 -> add("По обе стороны нуля")
            temperatures && h.tempMax <= -5.0 -> add("По морозу")
            temperatures && h.tempMin >= 25.0 -> add("В тепле")
        }
        val walking = h.km in 0.1..99_999.0
        if (walking) add("$month · ${Fmt.num(h.km)} км")
        if (!overnight) {
            when {
                start.hour < 5 -> add("За полночь")
                start.hour < 8 -> add("Ранний выход")
                start.hour >= 21 -> add("Поздний старт")
            }
        }
        add(if (walking) "$weekday в пути" else "$weekday · $month".lowercase(ru).replaceFirstChar { it.titlecase(ru) })
        add(if (walking) "$month на ходу" else "${start.dayOfMonth} ${start.month.getDisplayName(TextStyle.FULL, ru)}")
    }.filterNot { it == h.name?.trim() }.take(4)
}

@Composable
internal fun NameIdeaButton(
    hike: HikeSummary, value: String, pending: Boolean, before: String?, pick: (String, String?) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val ideas = remember(hike, zone) { hikeNameIdeas(hike, zone) }
    if (ideas.isEmpty()) return
    val index = if (before == null) -1 else ideas.indexOf(value)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            enabled = !pending, modifier = Modifier.weight(1f, fill = false),
            onClick = {
                pick(ideas[(index + 1) % ideas.size], if (index < 0) value else before)
            },
        ) {
            Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (index < 0) "Подобрать" else "Ещё")
        }
        if (index >= 0) {
            Spacer(Modifier.width(6.dp))
            TextButton(
                enabled = !pending, onClick = {
                    pick(before.orEmpty(), null)
                },
            ) { Text("Вернуть") }
        }
    }
}
