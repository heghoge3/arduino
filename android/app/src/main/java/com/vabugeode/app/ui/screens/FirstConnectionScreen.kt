package com.vabugeode.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.AppPermissions
import com.vabugeode.app.ui.components.bluetoothOn
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay

private fun FoundGadget.readyForPairing() =
    beacon.flags and Proto.B_WINDOW != 0 && System.currentTimeMillis() - seenAtMs in 0..5000

@Composable
internal fun FirstConnectionScreen(
    vm: AppViewModel,
    permissions: AppPermissions,
    onArchive: () -> Unit,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val found by scanner.found.collectAsStateWithLifecycle()
    val error by scanner.error.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val selected by vm.link.selectedId.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val canScan = permissions.bluetooth && (Build.VERSION.SDK_INT >= 31 || permissions.location)
    var manual by remember { mutableStateOf(false) }
    // A cached beacon can outlive the pairing window by two minutes.
    val ready = found.values.filter { it.readyForPairing() }
    val candidate = ready.singleOrNull()?.id
    LaunchedEffect(candidate, selected, canScan, manual, error, lifecycle) {
        if (selected != null || candidate == null || !canScan || manual || error != null) return@LaunchedEffect
        delay(850) // Allow nearby devices to advertise before choosing automatically.
        if (lifecycle != Lifecycle.State.RESUMED || vm.link.selectedId.value != null) return@LaunchedEffect
        val current = scanner.found.value.values.filter { it.readyForPairing() }
        current.singleOrNull()?.takeIf { it.id == candidate }?.let(vm.link::choose)
    }

    ConnectionIntro(
        connected = selected != null && link == LinkState.CONNECTED,
        onFinished = onFinished,
        onEmulate = {
            if (!vm.demo.powered.value) vm.demo.reboot()
            vm.link.setSource(Source.EMULATOR)
        },
    ) {
        if (source == Source.GADGET && selected == null) {
            androidx.compose.material3.TextButton(onClick = onArchive) {
                Text("Походы и копии без прибора", textAlign = TextAlign.Center)
            }
        }
        fun settingsIntent() = if (!canScan) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        } else Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        when {
            source == Source.EMULATOR -> Text("Подключаем эмулятор…", color = Palette.Geo)
            !canScan -> IntroAction("Разрешите поиск Bluetooth в настройках") { context.startActivity(settingsIntent()) }
            !bluetoothOn(context) -> IntroAction("Включите Bluetooth в настройках") { context.startActivity(settingsIntent()) }
            error != null -> IntroAction("Повторить поиск Bluetooth") { vm.link.restartScan() }
            selected != null -> IntroAction(if (link == LinkState.CONNECTING) "Подключаемся… Отмена" else "Выбрать другой прибор") {
                manual = true
                vm.link.forget()
            }
            ready.size > 1 || (manual && ready.isNotEmpty()) -> ready.forEach { device ->
                IntroAction("Подключить ПОЛИМЕР · ${device.id.takeLast(5)}") { vm.link.choose(device) }
            }
            found.isNotEmpty() && ready.isEmpty() -> Text(
                "Удерживайте B и выберите «Подключить телефон» на приборе",
                color = Palette.Geo, textAlign = TextAlign.Center,
            )
            else -> Text("Ищем ПОЛИМЕР по Bluetooth…", color = Palette.Geo)
        }
    }
}

@Composable
private fun IntroAction(label: String, onClick: () -> Unit) {
    Text(label, Modifier.clickable(onClick = onClick).padding(vertical = 10.dp),
        color = Palette.Geo, textAlign = TextAlign.Center)
}
