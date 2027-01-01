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
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.PairedPolimer
import com.vabugeode.app.transport.hasScanAccess
import com.vabugeode.app.transport.pairedPolimers
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.AppPermissions
import com.vabugeode.app.ui.components.bluetoothOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun FoundGadget.recent() = System.currentTimeMillis() - seenAtMs in 0..5000
private fun FoundGadget.readyForPairing() = recent() && beacon.flags and Proto.B_WINDOW != 0

@Composable
internal fun FirstConnectionScreen(
    vm: AppViewModel,
    permissions: AppPermissions,
    onStartPairing: () -> Unit,
    onArchive: () -> Unit,
    readPaired: suspend (android.content.Context) -> List<PairedPolimer>? = { ctx ->
        withContext(Dispatchers.IO) { pairedPolimers(ctx) }
    },
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateAsState()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val found by scanner.found.collectAsStateWithLifecycle()
    val error by scanner.error.collectAsStateWithLifecycle()
    val selected by vm.link.selectedId.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val canScan = permissions.bluetooth && (Build.VERSION.SDK_INT >= 31 || permissions.location)
    val bluetooth = canScan && bluetoothOn(context)
    // The Android lookup or the beacon timer can finish before the next Compose frame.
    fun stillChoosing() = owner.lifecycle.currentState == Lifecycle.State.RESUMED &&
        vm.link.canChooseFirst && vm.link.scanner.value === scanner && hasScanAccess(context) && bluetoothOn(context)
    // A slow Android bond lookup is not evidence that this is a new phone.
    // Wait for this visit's result before automatically choosing a nearby beacon.
    var bondResult by remember(bluetooth, selected, lifecycle) {
        mutableStateOf<List<PairedPolimer>?>(null)
    }
    val paired = bondResult.orEmpty()
    var discoverOther by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var requested by remember { mutableStateOf<PairedPolimer?>(null) }
    LaunchedEffect(owner, lifecycle, bluetooth, scanner, selected, requested) {
        if (lifecycle != Lifecycle.State.RESUMED || !bluetooth || selected != null) {
            requested = null
            return@LaunchedEffect
        }
        val choice = requested
        val current = readPaired(context) ?: run {
            // The saved Polimer may still exist. Continue discovery with an explicit choice.
            manual = true
            emptyList()
        }
        if (requested != choice) return@LaunchedEffect
        if (choice != null) requested = null
        if (!stillChoosing()) return@LaunchedEffect
        bondResult = current
        if (choice != null) {
            // Losing the chosen bond must not grant permission to select another beacon.
            if (choice in current) vm.link.choosePaired(choice) else manual = true
        }
    }
    val offerPaired = selected == null && bluetooth && !discoverOther && paired.isNotEmpty()
    val searching = selected == null && bluetooth && error == null && !offerPaired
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
    val candidate = ready.singleOrNull()?.id?.takeIf { bondResult != null || discoverOther }
    LaunchedEffect(owner, scanner, candidate, searching, manual, lifecycle) {
        if (candidate == null || !searching || manual || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        delay(850) // Allow nearby devices to advertise before choosing automatically.
        if (!stillChoosing() || manual || requested != null || scanner.error.value != null) return@LaunchedEffect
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
        selected == null && !offerPaired && error != null -> "Поиск прерван"
        else -> null
    }
    ConnectionIntro(
        detected = searching && nearby.isNotEmpty(),
        ready = connected && fresh && status != null && lifecycle == Lifecycle.State.RESUMED,
        inProgress = selected != null || choosing,
        title = when {
            problem != null -> problem
            offerPaired && paired.size == 1 -> "Прибор уже сопряжён"
            offerPaired || choosing -> "Выберите ПОЛИМЕР"
            slow -> "Нет свежих данных"
            connected -> "Получаем показания…"
            selected != null -> if (link == LinkState.DISCONNECTED) "Ищем прибор…" else "Подключаемся…"
            else -> null
        },
        onStartPairing = {
            discoverOther = false
            onStartPairing()
        },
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
            offerPaired -> {
                paired.forEach { device ->
                    IntroAction("Подключить · " + device.address.takeLast(5)) {
                        if (requested == null) requested = device
                    }
                }
                IntroAction("Искать другой прибор", secondary = true) {
                    requested = null
                    discoverOther = true
                }
            }
            problem != null -> IntroAction("Повторить поиск") { vm.link.restartScan() }
            choosing -> ready.sortedBy { it.id }.forEach { device ->
                IntroAction("ПОЛИМЕР · ${device.id.takeLast(5)}") {
                    if (stillChoosing() && scanner.error.value == null) {
                        scanner.found.value[device.id]?.takeIf { it.readyForPairing() }?.let(vm.link::choose)
                    }
                }
            }
            slow -> IntroAction("Повторить") { vm.link.connectNow() }
        }
        if (selected != null) IntroAction("Отмена", secondary = true) {
            manual = true
            discoverOther = false
            vm.link.forget()
        }
    }
}
