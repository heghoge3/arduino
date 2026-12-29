package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.BleTransport
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.VIRTUAL_DEVICE_NAME
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.LinkDisplay
import com.vabugeode.app.ui.linkDisplay
import com.vabugeode.app.ui.gadgetDisplayName
import com.vabugeode.app.ui.components.BluetoothGate
import com.vabugeode.app.ui.components.IconBadge
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.theme.Palette

/** Выбранный гаджет, управление связью и поиск. */
@Composable
internal fun LinkPanel(vm: AppViewModel, showIndicators: Boolean = false) {
    val source by vm.link.source.collectAsStateWithLifecycle()
    if (source == Source.GADGET) {
        BluetoothGate(onReady = { vm.link.restartScan() }) { LinkContent(vm, showIndicators) }
    } else {
        LinkContent(vm, showIndicators)
    }
}

@Composable
private fun LinkContent(vm: AppViewModel, showIndicators: Boolean) {
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val transfer by vm.repo.transfer.collectAsStateWithLifecycle()
    val archive by vm.repo.archiveProgress.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
    val selectedName by vm.link.selectedName.collectAsStateWithLifecycle()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val found by scanner.found.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()
    val scanError by scanner.error.collectAsStateWithLifecycle()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val showSearch = selectedId == null || searchOpen
    val display = linkDisplay(link, fresh, transfer != null || archive.active)
    val color = display.lamp ?: Palette.TextDim

    Panel(accent = if (showIndicators) null else color, fill = if (showIndicators) Palette.Surface else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(if (source == Source.EMULATOR) Icons.Filled.Memory else Icons.Filled.Bluetooth, color, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val name = if (source == Source.EMULATOR) VIRTUAL_DEVICE_NAME else selectedName
                Text(
                    name?.let { gadgetDisplayName(it) } ?: "Устройство не выбрано",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Text,
                )
                if (selectedId != null && !showIndicators) {
                    Text(display.title, style = MaterialTheme.typography.labelMedium, color = color)
                }
            }
            val device = selectedId
            if (showIndicators && source == Source.GADGET && link == LinkState.CONNECTED &&
                device != null && device == vm.repo.currentTransport.key) {
                val confirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
                val visible by vm.repo.appVisible.collectAsStateWithLifecycle()
                if (confirmed && visible && vm.repo.supportsEconomy()) {
                    val session = vm.repo.targetSession
                    androidx.compose.runtime.key(device, session) {
                        DeviceSignalButton { vm.repo.ringConnectedDevice(device, session) }
                    }
                }
            }
        }
        if (showIndicators) {
            val status by vm.repo.status.collectAsStateWithLifecycle()
            Spacer(Modifier.height(12.dp))
            val phase by vm.repo.lifecycle.collectAsStateWithLifecycle()
            val phaseFresh by vm.repo.lifecycleFresh.collectAsStateWithLifecycle()
            val paused = phaseFresh && phase?.phase == com.vabugeode.app.protocol.HikeStateMsg.ACTIVE &&
                vm.repo.supportsFullPause() && status?.recording == false
            DeviceIndicators(display, status.takeIf { fresh && link == LinkState.CONNECTED }, paused)
            if (link == LinkState.CONNECTED && !fresh) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Ждём свежие показания прибора, чтобы проверить запись и карту SD.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
        }
        if (selectedId != null && link == LinkState.DISCONNECTED) {
            Spacer(Modifier.height(6.dp))
            val powered by vm.demo.powered.collectAsStateWithLifecycle()
            val restartDemo = source == Source.EMULATOR && !powered
            Button(onClick = {
                if (restartDemo) vm.demo.reboot()
                vm.link.connectNow()
            }, shape = RoundedCornerShape(6.dp)) {
                Text(if (restartDemo) "Включить эмулятор" else "Подключить")
            }
        }
        // Почему не подключилось — от настоящего Bluetooth
        val bleError = (vm.repo.currentTransport as? BleTransport)?.lastError?.collectAsStateWithLifecycle()?.value
        if (bleError != null) {
            Spacer(Modifier.height(6.dp))
            Text(bleError, style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
        }
    }

    if (source == Source.GADGET && selectedId != null) {
        TextButton(onClick = {
            searchOpen = !searchOpen
        }) { Text(if (showSearch) "Скрыть поиск" else "Найти другое устройство") }
    }
    if (source == Source.GADGET && showSearch) {
        DisposableEffect(vm.link) {
            val release = vm.link.requestDiscovery()
            onDispose(release)
        }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.AutoMirrored.Filled.BluetoothSearching, if (scanning) Palette.Geo else Palette.TextDim)
                Spacer(Modifier.width(10.dp))
                SectionLabel(if (scanning) "Ищем устройства рядом…" else "Поиск остановлен", Modifier.weight(1f))
                TextButton(onClick = { vm.link.restartScan() }) { Text("Обновить") }
            }
            scanError?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, color = Palette.Warn, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(6.dp))
            val candidates = found.values.sortedByDescending { it.seenAtMs }
            if (candidates.none { it.id != selectedId }) {
                Text(
                    "Разбудите экран прибора. С главного экрана нажмите ▲, выберите «Телефон» кнопкой ▼ " +
                        "и откройте его кнопкой ▲. Нажмите ▼ «Добавить», затем удерживайте ▼ 1,5 с.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
                )
            }
            candidates.forEach { g ->
                FoundRow(g, selected = g.id == selectedId, onChoose = {
                    vm.link.choose(g)
                    searchOpen = false
                })
            }
            if (selectedId != null) {
                TextButton(onClick = { vm.link.forget() }) { Text("Забыть выбранное устройство", color = Palette.TextDim) }
            }
        }
    }
}

private data class IndicatorState(val text: String, val color: Color, val lit: Boolean = true)

@Composable
private fun DeviceIndicators(display: LinkDisplay, status: DeviceStatus?, paused: Boolean) {
    val unknown = IndicatorState("Нет данных", Palette.TextDim, lit = false)
    val connection = IndicatorState(display.title, display.lamp ?: Palette.TextDim, lit = display.lamp != null)
    val recording = when {
        status == null -> unknown
        status.sdOk == false -> IndicatorState("Сбой SD", Palette.Bad)
        paused -> IndicatorState("На паузе", Palette.Warn)
        !status.recording -> IndicatorState("Выключена", Palette.TextDim, lit = false)
        else -> IndicatorState("Идёт", Palette.Good)
    }
    val card = when (status?.sdOk) {
        true -> IndicatorState("Готова", Palette.Good)
        false -> IndicatorState("Недоступна", Palette.Bad)
        null -> unknown
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Palette.Bg)
            .border(1.dp, Palette.Outline)
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Indicator("Связь", connection, pulsing = display == LinkDisplay.CONNECTING, flashOnLight = true)
        HorizontalDivider(color = Palette.Outline)
        Indicator("Запись", recording, flashOnLight = true)
        HorizontalDivider(color = Palette.Outline)
        Indicator("SD", card)
    }
}

@Composable
private fun Indicator(
    label: String,
    state: IndicatorState,
    pulsing: Boolean = false,
    flashOnLight: Boolean = false,
) {
    val stacked = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <
        96 + 184 * androidx.compose.ui.platform.LocalDensity.current.fontScale
    val modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
    @Composable fun Name(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            SignalLamp(state.color, state.lit, pulsing = pulsing, flashOnLight = flashOnLight)
            SectionLabel(label)
        }
    }
    if (stacked) {
        Column(modifier) {
            Name(Modifier)
            Text(state.text, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.labelMedium, color = state.color)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Name(Modifier.weight(1f))
            Text(state.text, Modifier.weight(1.3f), style = MaterialTheme.typography.labelMedium,
                color = state.color, textAlign = TextAlign.End)
        }
    }
}

@Composable
internal fun FoundRow(g: FoundGadget, selected: Boolean, onChoose: () -> Unit, caption: String = beaconReadingsCaption(g.beacon)) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Palette.SurfaceHigh)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(gadgetDisplayName(g.name), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            Text(caption, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text(
                "${g.id}${g.rssi?.let { " | $it дБм" } ?: ""}",
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Palette.TextFaint,
            )
        }
        if (selected) Text("выбран", color = Palette.Good, style = MaterialTheme.typography.labelMedium)
        else Button(onClick = onChoose, shape = RoundedCornerShape(2.dp)) { Text("Выбрать") }
    }
}

/** Краткие показания из последнего сигнала, без подключения. */
private fun beaconReadingsCaption(b: BeaconMsg): String = listOfNotNull(
    b.tempCorr?.let { "${Fmt.num(it)} °C" },
    b.battPct.takeIf { it in 0..100 }?.let { "Заряд $it %" },
).joinToString(" · ").ifEmpty { "Показаний пока нет" }

fun beaconSummary(b: BeaconMsg): String = buildList {
    add(beaconReadingsCaption(b))
    add(when {
        b.flags and Proto.B_SPOOF != 0 -> "GPS не подтверждён"
        b.flags and Proto.B_FIX != 0 -> "GPS ${b.satsUsed} сп."
        else -> "Нет позиции GPS"
    })
    PowerMode.entries.getOrNull(b.mode)?.let { add(it.title) }
    if (b.flags and Proto.B_WINDOW != 0) add("Доступен для подключения")
}.joinToString(" · ")

@Composable
internal fun BeaconReadings(b: BeaconMsg) {
    KeyValue("Температура", b.tempCorr?.let { "${Fmt.num(it)} °C" } ?: "—")
    KeyValue("Заряд", if (b.battPct in 0..100) "${b.battPct} %" else "—")
    val spoof = b.flags and Proto.B_SPOOF != 0
    val gps = when {
        spoof -> "Позиция не подтверждена"
        b.flags and Proto.B_FIX != 0 -> "Есть позиция"
        else -> "Нет позиции"
    }
    KeyValue("GPS", gps, if (spoof) Palette.Warn else Palette.Text)
    PowerMode.entries.getOrNull(b.mode)?.let { KeyValue("Режим", it.title) }
    if (b.flags and Proto.B_WINDOW != 0) {
        Text("Устройство доступно для подключения", style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
    }
}
