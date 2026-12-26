package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ota.OtaClient
import com.vabugeode.app.ota.OtaUi
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import kotlinx.coroutines.delay

@Composable
internal fun FirmwareUpdates(vm: AppViewModel, canPrompt: Boolean) {
    val repo = vm.repo
    val link by repo.link.collectAsStateWithLifecycle()
    val fresh by repo.statusFresh.collectAsStateWithLifecycle()
    val info by repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val hike by repo.lifecycle.collectAsStateWithLifecycle()
    val hikeFresh by repo.lifecycleFresh.collectAsStateWithLifecycle()
    val pending by repo.lifecyclePending.collectAsStateWithLifecycle()
    val stats by repo.stats.collectAsStateWithLifecycle()
    val archive by repo.archiveProgress.collectAsStateWithLifecycle()
    val hikeBusy by repo.hikeBusy.collectAsStateWithLifecycle()
    val settingBusy by repo.settingBusy.collectAsStateWithLifecycle()
    val ready = link == LinkState.CONNECTED && fresh && info && hikeFresh && !pending &&
        hike?.phase in listOf(HikeStateMsg.IDLE, HikeStateMsg.ENDED) &&
        !stats.syncing && !archive.active && !hikeBusy && !settingBusy
    // INFO can arrive before the first STATUS or before the archive finishes.
    // Ask again once the connection has settled. No periodic polling or background service.
    var settled by remember(ready, repo.currentTransport.key) { mutableStateOf(false) }
    LaunchedEffect(ready, repo.currentTransport.key) {
        if (ready) {
            delay(1500)
            if (repo.foreground && !repo.ota.busy && !repo.ota.state.value.canUpdate) repo.ota.check()
            settled = true
        }
    }
    val state by repo.ota.state.collectAsStateWithLifecycle()
    if (state.busy) {
        val view = LocalView.current
        DisposableEffect(view) {
            val wasOn = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = wasOn }
        }
    }
    UpdateOffer(state, settled && canPrompt) { approved -> repo.ota.start(approved) }
}

@Composable
internal fun UpdateOffer(state: OtaUi, allowed: Boolean, start: (OtaUi) -> Unit) {
    var deferred by rememberSaveable { mutableStateOf<String?>(null) }
    var watching by rememberSaveable { mutableStateOf(false) }
    val caps = state.caps
    val key = "${caps?.deviceId}|${state.target}"
    if (watching) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) watching = false },
            title = { Text("Прошивка прибора") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { UpdateStatus(state) } },
            confirmButton = {
                if (!state.busy) TextButton(onClick = { watching = false }) { Text("Закрыть") }
            },
        )
    } else if (allowed && caps != null && state.target != null && state.offer && state.canUpdate &&
        !state.busy && !state.awaitingBoot && deferred != key) {
        UpdateConfirmation(state, onLater = { deferred = key }) {
            deferred = key
            watching = true
            start(state)
        }
    }
}

@Composable
private fun UpdateConfirmation(state: OtaUi, onLater: () -> Unit, onUpdate: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Обновить прошивку Полимера?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("На приборе ${state.caps?.version}  →  ${state.target}", style = MaterialTheme.typography.titleMedium)
                Text("Держите Полимер рядом с телефоном. Не выключайте прибор и оставьте приложение открытым до конца проверки.")
                Text("После установки Полимер перезапустится. Приложение проверит, что новая прошивка запустилась.")
            }
        },
        confirmButton = { Button(onClick = onUpdate) { Text("Обновить") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Позже") } },
    )
}

@Composable
private fun UpdateStatus(state: OtaUi) {
    Text(state.text)
    if (state.busy) {
        if (state.progress == 100) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Передано ${state.progress}%")
        }
    }
}

@Composable
fun OtaPanel(vm: AppViewModel) {
    val state by vm.repo.ota.state.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    var confirm by remember(state.caps?.deviceId, state.caps?.release, state.target, state.canUpdate) {
        mutableStateOf(false)
    }
    if (confirm) UpdateConfirmation(state, onLater = { confirm = false }) {
        confirm = false
        vm.repo.ota.start(state)
    }
    Panel {
        SectionLabel("Прошивка прибора")
        Spacer(Modifier.height(8.dp))
        UpdateStatus(state)
        if (!state.busy && !state.canUpdate) state.caps?.let { Text("На приборе ${it.version}") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !state.busy && link == LinkState.CONNECTED,
                onClick = { vm.repo.ota.check() }) { Text("Проверить") }
            if (state.canUpdate) Button(enabled = !state.busy, onClick = { confirm = true }) { Text("Обновить") }
        }
    }
}
