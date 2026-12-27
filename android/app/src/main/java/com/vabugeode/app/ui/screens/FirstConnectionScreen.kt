package com.vabugeode.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.delay

private fun FoundGadget.recent() = System.currentTimeMillis() - seenAtMs in 0..5000
private fun FoundGadget.readyForPairing() = recent() && beacon.flags and Proto.B_WINDOW != 0

@Composable
internal fun FirstConnectionScreen(
    vm: AppViewModel,
    permissions: AppPermissions,
    onStartPairing: () -> Unit,
    onArchive: () -> Unit,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val found by scanner.found.collectAsStateWithLifecycle()
    val error by scanner.error.collectAsStateWithLifecycle()
    val selected by vm.link.selectedId.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val canScan = permissions.bluetooth && (Build.VERSION.SDK_INT >= 31 || permissions.location)
    val bluetooth = canScan && bluetoothOn(context)
    val searching = selected == null && bluetooth && error == null
    var manual by rememberSaveable { mutableStateOf(false) }
    // A cached beacon can outlive the pairing window by two minutes. Expire even a silent scanner.
    var nearby by remember(scanner) { mutableStateOf(emptyList<FoundGadget>()) }
    LaunchedEffect(found, searching, lifecycle) {
        nearby = if (searching && lifecycle == Lifecycle.State.RESUMED) found.values.filter { it.recent() } else emptyList()
        while (nearby.isNotEmpty()) {
            delay((nearby.minOf { it.seenAtMs } + 5001 - System.currentTimeMillis()).coerceIn(1L, 5001L))
            nearby = nearby.filter { it.recent() }
        }
    }
    val ready = nearby.filter { it.readyForPairing() }
    val candidate = ready.singleOrNull()?.id
    LaunchedEffect(scanner, candidate, searching, manual, lifecycle) {
        if (candidate == null || !searching || manual || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        delay(850) // Allow nearby devices to advertise before choosing automatically.
        if (vm.link.source.value != Source.GADGET || vm.link.scanner.value !== scanner ||
            vm.link.selectedId.value != null || scanner.error.value != null || !bluetoothOn(context)
        ) return@LaunchedEffect
        val current = scanner.found.value.values.filter { it.readyForPairing() }
        current.singleOrNull()?.takeIf { it.id == candidate }?.let(vm.link::choose)
    }

    val connected = selected != null && link == LinkState.CONNECTED
    val choosing = searching && (ready.size > 1 || (manual && ready.isNotEmpty()))
    var slow by remember(selected, link) { mutableStateOf(false) }
    LaunchedEffect(selected, link, fresh) {
        slow = false
        if (selected != null && !fresh) {
            delay(10_000)
            slow = true
        }
    }
    val problem = when {
        !canScan -> "Разрешите поиск устройств"
        !bluetooth -> "Включите Bluetooth"
        !connected && error != null -> "Поиск прерван"
        else -> null
    }
    ConnectionIntro(
        detected = searching && nearby.isNotEmpty(),
        ready = connected && fresh && status != null && lifecycle == Lifecycle.State.RESUMED,
        inProgress = selected != null || choosing,
        title = when {
            problem != null -> problem
            choosing -> "Выберите ПОЛИМЕР"
            slow -> "Нет свежих данных"
            connected -> "Получаем показания…"
            selected != null -> if (link == LinkState.DISCONNECTED) "Ищем прибор…" else "Подключаемся…"
            else -> null
        },
        onStartPairing = onStartPairing,
        onFinished = onFinished,
        onArchive = onArchive.takeIf { selected == null },
    ) {
        when {
            !canScan -> IntroAction("Настройки") {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)))
            }
            !bluetooth -> IntroAction("Настройки") {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            problem != null -> IntroAction("Повторить поиск") { vm.link.restartScan() }
            choosing -> ready.sortedBy { it.id }.forEach { device ->
                IntroAction("ПОЛИМЕР · ${device.id.takeLast(5)}") {
                    scanner.found.value[device.id]?.takeIf { it.readyForPairing() }?.let(vm.link::choose)
                }
            }
            slow -> IntroAction("Повторить") { vm.link.connectNow() }
        }
        if (selected != null) IntroAction("Отмена", secondary = true) {
            manual = true
            vm.link.forget()
        }
    }
}
