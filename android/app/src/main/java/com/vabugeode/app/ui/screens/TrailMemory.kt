package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette

internal data class TrailMemory(
    val count: Int, val kilometers: Double, val first: Long, val last: Long,
    val longest: HikeSummary, val cold: Double?, val warm: Double?, val marks: Int,
)

internal fun trailMemory(history: List<HikeSummary>): TrailMemory? {
    val finished = history.filter { !it.demo && it.phase == HikeStateMsg.ENDED && it.points > 0 &&
        it.startMs > 0 && it.km.isFinite() && it.km >= 0.0 }
    val longest = finished.maxByOrNull { it.km } ?: return null
    return TrailMemory(finished.size, finished.sumOf { it.km }, finished.minOf { it.startMs },
        finished.maxOf { it.completedAtMs ?: it.endMs }, longest,
        finished.map { it.tempMin }.filter { it.isFinite() }.minOrNull(),
        finished.map { it.tempMax }.filter { it.isFinite() }.maxOrNull(), finished.sumOf { it.marks })
}

@Composable
internal fun TrailMemoryButton(vm: AppViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Память путешествий  →") }
    if (!open) return
    val history by vm.hikes.collectAsStateWithLifecycle()
    val selection by vm.achievementHikes.collectAsStateWithLifecycle()
    val stats = remember(history, selection) {
        val included = selection.map { it.device to it.hike }.toSet()
        trailMemory(history.orEmpty().filter { (it.device to it.hike) in included })
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Память путешествий") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    history == null -> Text("Читаем записи…")
                    stats == null -> Text("В завершённом походе с прибора выбери «Учитывать в статистике». Учебные походы сюда не попадают.")
                    else -> {
                        Text("${Fmt.num(stats.kilometers)} км", color = Palette.Geo, style = MaterialTheme.typography.headlineMedium)
                        Text("Завершённых походов · ${stats.count}")
                        Text("Первая запись · ${Fmt.dateTime(stats.first)}")
                        Text("Последний финиш · ${Fmt.dateTime(stats.last)}")
                        HorizontalDivider(color = Palette.Outline)
                        Text("Самый длинный поход", color = Palette.Geo)
                        Text("${stats.longest.name ?: Fmt.dateTime(stats.longest.startMs)} · ${Fmt.num(stats.longest.km)} км")
                        if (stats.cold != null && stats.warm != null) {
                            Text("Температура прибора", color = Palette.Geo)
                            Text("${Fmt.signed(stats.cold)} … ${Fmt.signed(stats.warm)} °C")
                        }
                        Text("Метки · ${stats.marks}")
                        Text("Только завершённые походы с замерами, выбранные для статистики.", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } },
    )
}
