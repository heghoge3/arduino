package com.vabugeode.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.BleTransport
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.BluetoothGate
import com.vabugeode.app.ui.components.PolimerModel
import com.vabugeode.app.ui.components.hasBlePermissions
import com.vabugeode.app.ui.components.LocalAppPermissions
import com.vabugeode.app.ui.gadgetDisplayName
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun FirstConnectionScreen(vm: AppViewModel, contentPadding: PaddingValues) {
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
    val selectedName by vm.link.selectedName.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val found by scanner.found.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()
    val scanError by scanner.error.collectAsStateWithLifecycle()
    val bleError = (vm.repo.currentTransport as? BleTransport)?.lastError?.collectAsStateWithLifecycle()?.value
    var search by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val context = LocalContext.current
    val permissions = LocalAppPermissions.current
    val canScan = permissions?.let { it.bluetooth && (Build.VERSION.SDK_INT >= 31 || it.location) }
        ?: hasBlePermissions(context)

    BackHandler(enabled = search && selectedId == null) { search = false }

    BoxWithConstraints(Modifier.fillMaxSize().padding(contentPadding)) {
        val modelHeight = (maxHeight * if (!search && selectedId == null) .52f else .38f)
            .coerceIn(150.dp, 380.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("first-connection").padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                "Ваш ПОЛИМЕР", color = Palette.Text,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            PolimerModel(Modifier.fillMaxWidth().height(modelHeight))
            Text(
                "Проведите по модели, чтобы повернуть",
                color = Palette.TextDim, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            if (selectedId != null) {
                val caption = when (link) {
                    LinkState.CONNECTING -> "Подключаемся…"
                    LinkState.CONNECTED -> "Получаем данные…"
                    LinkState.DISCONNECTED -> "Устройство пока не подключилось"
                }
                if (link != LinkState.DISCONNECTED) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 12.dp), color = Palette.Geo)
                }
                selectedName?.let {
                    Text(gadgetDisplayName(it), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    caption, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = Palette.Geo, textAlign = TextAlign.Center,
                )
                if (link == LinkState.DISCONNECTED) {
                    bleError?.let {
                        Text(it, color = Palette.Warn, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                    }
                    PairingInstructions()
                    Button(onClick = vm.link::connectNow, shape = shape) { Text("Подключить снова") }
                }
                TextButton(onClick = { search = true; vm.link.forget() }) { Text("Выбрать другое устройство") }
            } else if (!search) {
                Text(
                    "Включите устройство и положите его рядом.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { search = true },
                    shape = shape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Geo, contentColor = Palette.Bg),
                ) {
                    Icon(Icons.Filled.Bluetooth, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Найти устройство", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { vm.link.setSource(Source.EMULATOR) }) {
                    Text("Посмотреть демо", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
                }
            } else if (!canScan) {
                Text("Разрешите поиск устройств по Bluetooth в настройках приложения.", textAlign = TextAlign.Center, color = Palette.TextDim)
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text("Открыть настройки приложения") }
                TextButton(onClick = { search = false }) { Text("Назад") }
            } else {
                BluetoothGate(onReady = vm.link::restartScan) {
                    LaunchedEffect(scanner) { scanner.start() }
                    Text(
                        when {
                            found.isNotEmpty() -> "Выберите свой ПОЛИМЕР"
                            scanning -> "Ищем устройства рядом…"
                            else -> "Поиск остановлен"
                        },
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = Palette.Geo, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                    if (found.isEmpty() && scanning) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp), color = Palette.Geo)
                    }
                    scanError?.let { Text(it, color = Palette.Warn, textAlign = TextAlign.Center) }
                    val candidates = found.values.sortedWith(
                        compareByDescending<FoundGadget> { it.beacon.flags and Proto.B_WINDOW != 0 }
                            .thenByDescending { it.seenAtMs },
                    )
                    candidates.forEach { device ->
                        val ready = device.beacon.flags and Proto.B_WINDOW != 0
                        FoundRow(device, selected = false, caption = if (ready) "Готово к подключению" else "Рядом",
                            onChoose = { vm.link.choose(device) })
                    }
                    PairingInstructions()
                    if (!scanning) TextButton(onClick = vm.link::restartScan) { Text("Повторить поиск") }
                }
                TextButton(onClick = { search = false }) { Text("Назад") }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PairingInstructions() {
    Text(
        "Разбудите экран устройства, удерживайте кнопку B и выберите «Подключить телефон».",
        Modifier.padding(vertical = 10.dp), color = Palette.TextDim,
        style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
    )
}
