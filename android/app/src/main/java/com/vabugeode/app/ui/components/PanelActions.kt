package com.vabugeode.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette

/** Feedback follows the visible frame, independent of the clickable area and selected fill. */
@Composable
internal fun Modifier.frameAction(
    tint: Color,
    label: String? = null,
    shape: Shape = RoundedCornerShape(7.dp),
    selected: Boolean? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val input = if (selected == null) {
        clickable(source, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
    } else {
        selectable(selected, source, indication = null, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    }
    return if (enabled && (pressed || focused)) input.border(1.5.dp, tint, shape) else input
}

// The switch, eyes or chevron already respond to a tap. Keep keyboard focus visible.
@Composable
private fun Modifier.focusOutline(source: MutableInteractionSource): Modifier {
    val focused by source.collectIsFocusedAsState()
    return if (focused) border(1.dp, Palette.Geo, RoundedCornerShape(6.dp)) else this
}

@Composable
internal fun Modifier.quietClick(onClickLabel: String? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return focusOutline(source).clickable(source, indication = null, role = Role.Button,
        onClickLabel = onClickLabel, onClick = onClick)
}

@Composable
internal fun Modifier.quietToggle(checked: Boolean, change: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return focusOutline(source).toggleable(checked, source, indication = null, role = Role.Switch, onValueChange = change)
}

@Composable
internal fun PanelDisclosure(label: String, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, label = "disclosure")
    val tint = if (pressed) Palette.Text else Palette.Geo
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).focusOutline(source)
            .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
            .clickable(source, indication = null, role = Role.Button, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Text(label, Modifier.weight(1f, fill = false), color = tint, style = MaterialTheme.typography.labelLarge)
        Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp).rotate(angle), tint = tint)
    }
}
