package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.data.blockingRadiusFromDiameterKm
import com.vabugeode.app.BuildConfig
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.demo.EmulatorRestMode
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Logo
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, contentPadding: PaddingValues) {
    val blacklist by vm.repo.blacklist.collectAsStateWithLifecycle()
    var editIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var diameter by rememberSaveable { mutableStateOf("") }
    editIndex?.let { index ->
        val point = blacklist.getOrNull(index)
        if (point != null) {
            val radius = blockingRadiusFromDiameterKm(diameter)
            AlertDialog(
                onDismissRequest = { editIndex = null },
                title = { Text("Диаметр области наблюдения") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(point.note)
                        OutlinedTextField(value = diameter, onValueChange = { diameter = it },
                            label = { Text("Диаметр, км") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            isError = radius == null,
                            supportingText = { Text("От 0,2 до 100 км. Радиус — половина диаметра.") })
                        Text("С версии 0.1.25 прибор помечает координаты в этой области для проверки. Старые прошивки их блокируют.")
                    }
                },
                confirmButton = { TextButton(enabled = radius != null, onClick = {
                    radius?.let { vm.setBlacklistRadius(index, it) }
                    editIndex = null
                }) { Text("Сохранить") } },
                dismissButton = { TextButton(onClick = { editIndex = null }) { Text("Отмена") } },
            )
        }
    }
    var guide by rememberSaveable { mutableStateOf(false) }
    if (guide) {
        XosGuide(contentPadding) { guide = false }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        val source by vm.link.source.collectAsStateWithLifecycle()
        val ota by vm.repo.ota.state.collectAsStateWithLifecycle()
        Panel {
            SectionLabel("Источник данных")
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Source.entries.forEachIndexed { index, s ->
                    SegmentedButton(
                        selected = source == s,
                        enabled = !ota.busy,
                        onClick = { vm.link.setSource(s) },
                        shape = SegmentedButtonDefaults.itemShape(index, Source.entries.size),
                    ) { Text(s.title) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    ota.busy -> "Дождитесь окончания обновления прошивки."
                    source == Source.GADGET -> "Связь с прибором по Bluetooth."
                    else -> "Учебный поход без прибора. Достижения не начисляются."
                },
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
        }
        ExpeditionSettings(vm)
        if (source == Source.GADGET) {
            LinkPanel(vm)
        } else {
            ClimateChamber(vm)
            EmulatorPanel(vm)
        }
        OfflineMapsPanel()
        BackupPanel()

        if (source == Source.GADGET) {
            WatchPanel(vm) { guide = true }
            CompassPanel(vm)
            OtaPanel(vm)
        }

        Panel {
            var showAreas by rememberSaveable { mutableStateOf(false) }
            Disclosure("Аномалии GPS", showAreas) { showAreas = !showAreas }
            if (!showAreas) return@Panel
            Spacer(Modifier.height(4.dp))
            Text(
                "В этих областях прибор проверяет координаты на возможную подмену.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
            Spacer(Modifier.height(6.dp))
            blacklist.forEachIndexed { i, b ->
                if (i > 0) HorizontalDivider(color = Palette.Outline)
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(b.note, color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
                    Row {
                        Text(Fmt.coord(b.lat, b.lon), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.TextDim)
                        Spacer(Modifier.weight(1f))
                        Text("диаметр ${Fmt.num(b.radiusM / 500.0, 3).trimEnd('0').trimEnd(',')} км", fontSize = 12.sp, color = Palette.TextDim)
                    }
                    OutlinedButton(onClick = {
                        diameter = Fmt.num(b.radiusM / 500.0, 3).trimEnd('0').trimEnd(',')
                        editIndex = i
                    }) { Text("Изменить диаметр") }
                }
            }
            Text("Изменения сохраняются в телефоне и передаются прибору при подключении.", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        }

        if (source == Source.GADGET) Panel {
            SectionLabel("Запись")
            Spacer(Modifier.height(6.dp))
            KeyValue("Интервал в движении", "10 с")
            KeyValue("Интервал на стоянке", "60 с")
        }

        Panel {
            Logo(size = 18.sp)
            Spacer(Modifier.height(4.dp))
            Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text("Карта: © OpenStreetMap, Protomaps, OpenFreeMap", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text("Шрифты: VT323, IBM Plex Mono, Press Start 2P (OFL)", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmulatorPanel(vm: AppViewModel) {
    val speed by vm.demo.speed.collectAsStateWithLifecycle()
    val walkingKmh by vm.demo.walkingSpeedKmh.collectAsStateWithLifecycle()
    val restMode by vm.demo.restMode.collectAsStateWithLifecycle()
    Panel(accent = Palette.Geo) {
        SectionLabel("Эмулятор V2", color = Palette.Geo)
        Spacer(Modifier.height(8.dp))
        Text("Скорость времени", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        Spacer(Modifier.height(6.dp))
        val options = listOf(1, 10, 30, 120)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, v ->
                SegmentedButton(
                    selected = speed == v,
                    onClick = { vm.demo.speed.value = v },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text("${v}×") }
            }
        }
        Spacer(Modifier.height(12.dp))
        KeyValue("Скорость ходьбы", "${Fmt.num(walkingKmh)} км/ч")
        Slider(
            value = walkingKmh.toFloat(),
            onValueChange = { vm.demo.setWalkingSpeedKmh(it.toDouble()) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Скорость ходьбы эмулятора" },
            valueRange = DemoDevice.MIN_WALKING_KMH.toFloat()..DemoDevice.MAX_WALKING_KMH.toFloat(),
            steps = 69,
            colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            onValueChangeFinished = vm::saveEmulatorMovementSettings,
        )
        Text("Движение и привал", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        Spacer(Modifier.height(6.dp))
        val modes = listOf(
            EmulatorRestMode.SCENARIO to "По сценарию",
            EmulatorRestMode.WALK to "Идти",
            EmulatorRestMode.REST to "Привал",
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            modes.forEachIndexed { index, (mode, label) ->
                SegmentedButton(
                    selected = restMode == mode,
                    onClick = {
                        vm.demo.setRestMode(mode)
                        vm.saveEmulatorMovementSettings()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                    icon = {},
                ) { Text(label, style = MaterialTheme.typography.labelMedium) }
            }
        }
        Spacer(Modifier.height(10.dp))
        val sdFailed by vm.demo.sdFailed.collectAsStateWithLifecycle()
        val powered by vm.demo.powered.collectAsStateWithLifecycle()
        val lost by vm.demo.loseNextReply.collectAsStateWithLifecycle()
        var expanded by rememberSaveable { mutableStateOf(false) }
        HorizontalDivider(color = Palette.Outline)
        Disclosure("Проверка сбоев", expanded) { expanded = !expanded }
        if (!powered || sdFailed || lost) {
            val active = listOfNotNull(
                "прибор выключен".takeIf { !powered },
                "ошибка SD".takeIf { sdFailed },
                "потеря ответа".takeIf { lost },
            )
            Text(active.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
        }
        if (!expanded) return@Panel
        Text(
            "Только для эмулятора. При отключении запись учебного похода прервётся.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
        )
        var confirmFinish by rememberSaveable { mutableStateOf(false) }
        var failed by rememberSaveable { mutableStateOf(false) }
        if (confirmFinish) {
            AlertDialog(
                onDismissRequest = { confirmFinish = false },
                title = { Text("Завершить учебный поход?") },
                text = { Text("Эмулятор сохранит поход и выключится.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmFinish = false
                        failed = !vm.demo.shutdown(true)
                    }) { Text("Завершить и выключить") }
                },
                dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Отмена") } },
            )
        }
        OutlinedButton(
            onClick = {
                failed = false
                vm.demo.reboot()
                vm.repo.connect()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (powered) "Сбой и перезапуск прибора" else "Включить виртуальный прибор") }
        OutlinedButton(
            onClick = {
                failed = false
                vm.demo.setSdFailure(!sdFailed)
                vm.repo.refreshInfo()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (sdFailed) "Восстановить SD" else "Смоделировать ошибку SD") }
        OutlinedButton(
            onClick = { vm.demo.loseNextReply.value = !lost }, modifier = Modifier.fillMaxWidth(),
        ) { Text(if (lost) "Потеря ответа включена — отменить" else "Потерять ответ следующей команды похода") }
        OutlinedButton(onClick = { vm.repo.disconnect() }, enabled = powered, modifier = Modifier.fillMaxWidth()) {
            Text("Разорвать связь с телефоном")
        }
        OutlinedButton(onClick = { vm.demo.losePower() }, enabled = powered, modifier = Modifier.fillMaxWidth()) {
            Text("Внезапное отключение / разрядка")
        }
        OutlinedButton(
            onClick = { failed = !vm.demo.shutdown(false) }, enabled = powered, modifier = Modifier.fillMaxWidth(),
        ) { Text("Выключить, оставив поход незавершённым") }
        OutlinedButton(
            onClick = { confirmFinish = true }, enabled = powered, modifier = Modifier.fillMaxWidth(),
        ) { Text("Завершить поход и выключить") }
        if (failed) {
            Text("Не удалось сохранить поход. Проверьте SD эмулятора.", color = Palette.Warn)
        }
    }
}

/** Один переключатель на всю строку, включая стрелку. */
@Composable
internal fun Disclosure(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
            .clickable(role = Role.Button, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Palette.Geo)
    }
}
