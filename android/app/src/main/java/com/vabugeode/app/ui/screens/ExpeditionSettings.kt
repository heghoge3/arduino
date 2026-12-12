package com.vabugeode.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun ExpeditionSettings(vm: AppViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) "Свернуть" else "Развернуть") { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Оформление и отклик", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
                Text("Стекло, спутник, звук, журнал", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Palette.Geo)
        }
    }
    if (open) {
        GlassSettings()
        PocketSettings(vm)
        CueSettings()
        Panel(title = "Журнал путешествий") {
            JournalSettings()

            PatchSwitch()
        }
    }
}
