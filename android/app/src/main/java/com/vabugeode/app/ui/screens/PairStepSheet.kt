package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

@Composable
internal fun PairStepSheet(leg: GoalLeg, rate: Int, onRate: (Int) -> Unit, back: () -> Unit) {
    val pairs = walkingPairs(leg.direction.metres, rate) ?: return
    val large = LocalDensity.current.fontScale > 1.3f
    HikeConfirmationSheet(onDismiss = back) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "К участку", tint = Palette.Geo)
            }
            Text("Пары шагов", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${leg.from.label} → ${leg.to.label}", style = MaterialTheme.typography.titleMedium)
            Text(leg.direction.description(), color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
            HorizontalDivider(color = Palette.Outline)
            SectionLabel("Оценка в парах")
            BigValue(pairs.toString(), "", Palette.Geo, if (large && pairs >= 100000) 24.sp else 40.sp)
            if (pairs >= 50) Text("${pairs / 50} × 50" + if (pairs % 50 == 0) "" else " + ${pairs % 50}",
                style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        }
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp)) {
            Text("Пар на 100 м", color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = rate > MIN_PAIRS, onClick = { if (rate > MIN_PAIRS) onRate(rate - 1) }) {
                    Icon(Icons.Filled.Remove, "На одну пару меньше")
                }
                Text(rate.toString(), style = MaterialTheme.typography.titleLarge, color = Palette.Geo)
                IconButton(enabled = rate < MAX_PAIRS, onClick = { if (rate < MAX_PAIRS) onRate(rate + 1) }) {
                    Icon(Icons.Filled.Add, "На одну пару больше")
                }
            }
            Slider(value = rate.toFloat(), onValueChange = { onRate(it.roundToInt()) },
                valueRange = MIN_PAIRS.toFloat()..MAX_PAIRS.toFloat(),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Пар шагов на 100 метров" },
                colors = SliderDefaults.colors(thumbColor = Palette.Geo, activeTrackColor = Palette.Geo,
                    inactiveTrackColor = Palette.Outline))
        }
        Text("Пройдите 100 м и считайте касания земли одной ногой. Введите свой результат вместо примера 65. На склоне и в снегу шаг меняется.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}
