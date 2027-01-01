package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One explicit confirmation, scoped to this connection and this visible page. */
@Composable
internal fun DeviceSignalButton(send: suspend () -> Boolean) {
    var asking by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { asking = false }
    val label = when {
        waiting -> "Ждём ответ прибора"
        accepted -> "Прибор принял команду"
        else -> "Найти по звуку"
    }
    IconButton(
        onClick = { asking = true },
        enabled = !waiting && !accepted,
        modifier = Modifier.size(48.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = label
        },
    ) {
        if (waiting) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Geo, strokeWidth = 2.dp)
        } else {
            Icon(if (accepted) Icons.Filled.Check else Icons.AutoMirrored.Filled.VolumeUp,
                null, tint = if (accepted) Palette.Good else Palette.Geo)
        }
    }
    if (asking) {
        HikeConfirmationSheet(onDismiss = { asking = false }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Найти по звуку", Modifier.weight(1f), color = Palette.Text,
                    style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { asking = false }) { Icon(Icons.Filled.Close, "Закрыть", tint = Palette.Geo) }
            }
            Text("Сигнал на 4 секунды даже в тихом режиме.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            HikeActionButton("Подать сигнал", Icons.AutoMirrored.Filled.VolumeUp, Palette.Geo,
                !waiting, Modifier.fillMaxWidth()) {
                if (!asking || waiting || accepted) return@HikeActionButton
                asking = false
                waiting = true
                scope.launch {
                    try {
                        accepted = send()
                        waiting = false
                        if (accepted) delay(4_000)
                    } finally {
                        waiting = false
                        accepted = false
                    }
                }
            }
        }
    }
}
