package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette

/** Старый одиночный поход дождётся первого открытия. Время загрузки не равно времени финиша. */
internal fun autoReview(
    rows: List<HikeSummary>, device: String, phase: Int?, nowMs: Long,
): Boolean {
    if (phase != HikeStateMsg.IDLE && phase != HikeStateMsg.ENDED) return false
    if (rows.any { it.device != device || it.phase != HikeStateMsg.ENDED }) return false
    if (rows.size > 1) return true
    val hike = rows.singleOrNull() ?: return false
    val end = hike.completedAtMs ?: return false
    return end > 0 && end >= hike.startMs && end <= nowMs && nowMs - end <= 3_600_000L
}

@Composable
internal fun ArchiveReview(hikes: List<HikeSummary>) {
    val stage = LocalFinishStage.current
    val showingEyes = stage == FinishStage.JOY || stage == FinishStage.BLINK
    val reveal by animateFloatAsState(if (showingEyes) 0f else 1f, tween(420), label = "Архив")
    val distance = hikes.sumOf { it.km.takeIf(Double::isFinite) ?: 0.0 }
    val elapsed = hikes.sumOf { ((it.completedAtMs ?: it.endMs) - it.startMs).coerceAtLeast(0) }
    Box(
        Modifier.fillMaxWidth().recessedDisplay().padding(20.dp).heightIn(min = 128.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (showingEyes) FinishEyes(Modifier.matchParentSize())
        Column(
            Modifier.graphicsLayer { alpha = reveal },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Новых походов · ${hikes.size}", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            BigValue(Fmt.num(distance), "км", Palette.Geo)
            Text("${Fmt.duration(elapsed)}  ·  Меток ${hikes.sumOf { it.marks }}", color = Palette.TextDim)
        }
    }
}
