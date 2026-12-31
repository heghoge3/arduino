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
import com.vabugeode.app.ota.OTA_WAITING
import com.vabugeode.app.ota.OtaUi
import com.vabugeode.app.ota.startupCheck
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import kotlinx.coroutines.delay

internal enum class UpdateGate(val message: String) {
    DISCONNECTED("Подключите прибор для проверки обновления"),
    CONNECTING("Подключаемся к прибору…"),
    BACKGROUND("Ожидаем возвращения в приложение"),
    SYNC("Идёт синхронизация похода. Дождитесь её завершения"),
    ARCHIVE("Идёт синхронизация архива. Дождитесь её завершения"),
    STATUS("Подключено. Ожидаем свежие показания"),
    INFO("Подключено. Ожидаем сведения о прошивке"),
    HIKE("Подключено. Уточняем состояние похода"),
    ACTIVE("Для обновления завершите и сохраните поход"),
    BUSY("Прибор выполняет команду. Дождитесь её завершения"),
    READY(""),
}

internal fun updateGate(
    link: LinkState, visible: Boolean, fresh: Boolean, info: Boolean, hikeFresh: Boolean,
    phase: Int?, pending: Boolean, syncing: Boolean, archive: Boolean, busy: Boolean,
): UpdateGate = when {
    link == LinkState.DISCONNECTED -> UpdateGate.DISCONNECTED
    link == LinkState.CONNECTING -> UpdateGate.CONNECTING
    !visible -> UpdateGate.BACKGROUND
    syncing -> UpdateGate.SYNC
    archive -> UpdateGate.ARCHIVE
    busy -> UpdateGate.BUSY
    !fresh -> UpdateGate.STATUS
    !info -> UpdateGate.INFO
    !hikeFresh || pending || phase == null -> UpdateGate.HIKE
    phase != HikeStateMsg.IDLE && phase != HikeStateMsg.ENDED -> UpdateGate.ACTIVE
    else -> UpdateGate.READY
}

@Composable
private fun updateGate(vm: AppViewModel): UpdateGate {
    val repo = vm.repo
    val link by repo.link.collectAsStateWithLifecycle()
    val visible by repo.appVisible.collectAsStateWithLifecycle()
    val fresh by repo.statusFresh.collectAsStateWithLifecycle()
    val info by repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val hike by repo.lifecycle.collectAsStateWithLifecycle()
    val hikeFresh by repo.lifecycleFresh.collectAsStateWithLifecycle()
    val pending by repo.lifecyclePending.collectAsStateWithLifecycle()
    val stats by repo.stats.collectAsStateWithLifecycle()
    val archive by repo.archiveProgress.collectAsStateWithLifecycle()
    val hikeBusy by repo.hikeBusy.collectAsStateWithLifecycle()
    val settingBusy by repo.settingBusy.collectAsStateWithLifecycle()
    return updateGate(link, visible, fresh, info, hikeFresh, hike?.phase, pending,
        stats.syncing, archive.active, hikeBusy || settingBusy)
}

@Composable
internal fun FirmwareUpdates(vm: AppViewModel, canPrompt: Boolean) {
    val repo = vm.repo
    val ready = updateGate(vm) == UpdateGate.READY
    // INFO can arrive before the first STATUS or before the archive finishes.
    // Ask again once the connection has settled. No periodic polling or background service.
    var settled by remember(ready, repo.currentTransport.key) { mutableStateOf(false) }
    LaunchedEffect(ready, repo.currentTransport.key) {
        if (ready) {
            delay(1500)
            if (repo.foreground) repo.ota.checkIfNeeded()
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
private fun UpdateStatus(state: OtaUi, gate: UpdateGate = UpdateGate.READY) {
    if (!state.busy && !state.awaitingBoot && gate != UpdateGate.READY) {
        Text(gate.message)
        // Keep specific errors and the result of a completed transfer visible.
        if (state.text != OTA_WAITING && !state.canUpdate) Text(state.text)
    } else Text(state.text)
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
    val gate = updateGate(vm)
    val canUpdate = gate == UpdateGate.READY && state.canUpdate && !state.busy && !state.awaitingBoot
    var confirm by remember(state.caps?.deviceId, state.caps?.release, state.target, canUpdate) {
        mutableStateOf(false)
    }
    if (confirm) UpdateConfirmation(state, onLater = { confirm = false }) {
        confirm = false
        vm.repo.ota.start(state)
    }
    val refreshDevice = state.caps?.takeIf {
        gate == UpdateGate.READY && !state.busy && !state.awaitingBoot &&
            it.startupCheck()?.recheck == true
    }?.deviceId
    // A QUERY can precede the firmware's three-second self-check. Refresh once,
    // only while this panel is visible. A new reply for the same device is not a new timer.
    LaunchedEffect(refreshDevice) {
        if (refreshDevice != null) {
            delay(4500)
            if (vm.repo.foreground && vm.repo.ota.state.value.caps?.deviceId == refreshDevice)
                vm.repo.ota.check()
        }
    }
    OtaStatusCard(state, gate, canUpdate, { vm.repo.refreshLive() },
        { vm.repo.ota.check() }, { confirm = true })
}

@Composable
internal fun OtaStatusCard(
    state: OtaUi, gate: UpdateGate, canUpdate: Boolean,
    onLive: () -> Unit, onCheck: () -> Unit, onOffer: () -> Unit,
) {
    Panel {
        SectionLabel("Прошивка прибора")
        Spacer(Modifier.height(8.dp))
        UpdateStatus(state, gate)
        if (!state.busy && !canUpdate) state.caps?.let { caps ->
            val check = caps.startupCheck()
            if (check == null || state.awaitingBoot) {
                Text("На приборе ${caps.version}")
            } else {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Palette.TextDim.copy(alpha = 0.24f))
                Spacer(Modifier.height(8.dp))
                val small = MaterialTheme.typography.bodySmall
                Text("На приборе  ${check.installed}", style = small)
                Text("Запись OTA  ${check.recorded}", style = small)
                Text("Код  ${check.code}", style = small, color = Palette.TextDim)
                Spacer(Modifier.height(8.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (gate == UpdateGate.STATUS && !state.busy && !state.awaitingBoot) {
                OutlinedButton(onClick = onLive) { Text("Запросить показания") }
            } else {
                OutlinedButton(enabled = !state.busy && gate == UpdateGate.READY,
                    onClick = onCheck) { Text("Проверить") }
            }
            if (canUpdate) Button(onClick = onOffer) { Text("Обновить") }
        }
    }
}
