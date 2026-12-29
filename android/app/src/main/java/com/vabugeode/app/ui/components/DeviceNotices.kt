package com.vabugeode.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A badge can wait for an operation result. Never queue obsolete status messages. */
internal class DeviceMessageQueue(private val scope: CoroutineScope) {
    val host = SnackbarHostState()
    private var current: Job? = null
    private var priority = false
    private var pendingBadge: String? = null

    fun show(message: String, badge: Boolean = false) {
        if (badge && priority && current?.isActive == true) {
            pendingBadge = message
            return
        }
        current?.cancel()
        priority = !badge
        current = scope.launch {
            var next = message
            while (true) {
                host.showSnackbar(
                    next,
                    withDismissAction = true,
                    duration = if (next.length > 54) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                next = pendingBadge ?: break
                pendingBadge = null
                priority = false
            }
        }
    }
}

@Composable
internal fun DeviceNotices(host: SnackbarHostState) {
    // Keep Material's live region, accessibility timeout and dismiss semantics.
    SnackbarHost(host) { notice ->
        val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.46f).dp.coerceAtLeast(92.dp)
        Surface(
            modifier = Modifier.fillMaxWidth().padding(10.dp).readingPanelSurface(),
            color = Color.Transparent,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    notice.visuals.message,
                    Modifier.weight(1f).heightIn(max = maxHeight)
                        .verticalScroll(rememberScrollState()).padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                    color = Palette.Text,
                    style = MaterialTheme.typography.labelLarge,
                )
                IconButton(onClick = notice::dismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, "Закрыть сообщение", tint = Palette.Geo)
                }
            }
        }
    }
}
