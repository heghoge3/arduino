package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette

@Composable
fun CompassPanel(vm: AppViewModel) {
    val settings by vm.pdrSettings.collectAsStateWithLifecycle()
    val nav by vm.repo.navigationState.collectAsStateWithLifecycle()
    val busy by vm.repo.settingBusy.collectAsStateWithLifecycle()
    val confirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val separate by vm.repo.strideOnlyAvailable.collectAsStateWithLifecycle()
    var advanced by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable(settings.strideCm) { mutableStateOf(settings.strideCm.toString()) }
    val cm = text.toIntOrNull()?.takeIf { it in 30..150 }
    var confirmLegacy by remember(confirmed, separate, settings.strideCm) { mutableStateOf(false) }
    if (confirmLegacy && cm != null) {
        AlertDialog(
            onDismissRequest = { confirmLegacy = false },
            title = { Text("Сохранить шаг $cm см?") },
            text = { Text("Старая прошивка вместе с шагом меняет поправку и инверсию компаса. " +
                "Если они настроены на приборе, сначала обновите прошивку.") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmLegacy = false
                    vm.setPdrSettings(cm, settings.headingOffset10, settings.inverted)
                }) { Text("Подтвердить") }
            },
            dismissButton = { TextButton(onClick = { confirmLegacy = false }) { Text("Отмена") } },
        )
    }
    Panel(accent = Palette.Pdr) {
        SectionLabel("GPS и шаги", color = Palette.Pdr)
        Spacer(Modifier.height(6.dp))
        Text(
            "Без GPS расстояние считаем по шагам. На карте этот участок отмечен пунктиром.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        if (nav != null && nav != 19) Text("Для этого режима нужна прошивка 0.1.16 или новее.", color = Palette.Pdr)
        Disclosure("Шаг · ${settings.strideCm} см", advanced) { advanced = !advanced }
        if (advanced) {
            OutlinedTextField(
                value = text,
                onValueChange = { input -> text = input.trim() },
                label = { Text("Шаг, см") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = !busy,
                singleLine = true,
                isError = cm == null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (cm == null) {
                Text("Введите от 30 до 150 см", color = Palette.Bad, style = MaterialTheme.typography.labelMedium)
            } else if (!confirmed) {
                Text("Отправим при подключении", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(6.dp))
            HikeActionButton(
                "Сохранить", Icons.Filled.Check, Palette.Good,
                enabled = !busy && cm != null && cm != settings.strideCm,
                onClick = {
                    if (separate && confirmed) vm.changeStride(checkNotNull(cm))
                    else confirmLegacy = true
                },
                modifier = Modifier.fillMaxWidth().testTag("step-save"),
            )
        }
    }
}
