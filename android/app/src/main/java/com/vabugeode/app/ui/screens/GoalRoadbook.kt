package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeGoal
import com.vabugeode.app.data.directionBetween
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

@Composable
internal fun LegDistance(from: HikeGoal, to: HikeGoal) {
    val metres = directionBetween(from.lat, from.lon, to.lat, to.lon)?.metres ?: return
    val label = if (metres < 999.5) "${metres.roundToInt()} м" else "${Fmt.num(metres / 1000, 2)} км"
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("leg-${from.id}-${to.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(Modifier.weight(1f), color = Palette.Outline)
        Text(label, style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
        HorizontalDivider(Modifier.weight(1f), color = Palette.Outline)
    }
}
