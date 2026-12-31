package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.abs

@Composable
internal fun TerrainChoice(
    options: List<String>,
    active: Int,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Geo,
    tag: String,
    select: (Int) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, text ->
            val selected = index == active
            Box(Modifier.weight(1f).testTag("lab-terrain-$tag-$index").clip(RoundedCornerShape(6.dp))
                .selectable(selected, role = Role.Tab) { select(index) }
                .heightIn(min = 46.dp).padding(vertical = 5.dp)
                .background(if (selected) accent.copy(alpha = .14f) else Palette.SurfaceHigh, RoundedCornerShape(5.dp))
                .heightIn(min = 36.dp).padding(2.dp), contentAlignment = Alignment.Center) {
                Text(text, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    color = if (selected) accent else Palette.TextDim)
            }
        }
    }
}

/** Ignore vertical scrolling. Resolve against the latest snapshot during live recording. */
@Composable
internal fun Modifier.scrubTerrain(onPick: (Offset, IntSize) -> Unit): Modifier {
    val pick by rememberUpdatedState(onPick)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var moving = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull() ?: break
                if (change.isConsumed) break
                val delta = change.position - down.position
                if (!moving && delta.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(delta.y) > abs(delta.x)) break
                    moving = true
                }
                if (moving || !change.pressed) {
                    pick(change.position, size)
                    change.consume()
                }
                if (!change.pressed) break
            }
        }
    }
}
