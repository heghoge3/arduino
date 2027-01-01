package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.data.MAX_SAMPLE_GAP_MS
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.launch

@Composable
internal fun RecordingIntervals(vm: AppViewModel) {
    val options by vm.repo.deviceOptions.collectAsStateWithLifecycle()
    val confirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val capable by vm.repo.strideOnlyAvailable.collectAsStateWithLifecycle()
    val busy by vm.repo.settingBusy.collectAsStateWithLifecycle()
    Panel {
        val current = options
        if (current == null || !confirmed) {
            KeyValue("Интервалы", when {
                !confirmed -> "Нет связи"
                capable -> "Ждём ответ"
                else -> "На приборе"
            })
            return@Panel
        }
        // Never replay an edit after the instrument changed the intervals or reconnected.
        val session = vm.repo.targetSession
        key(session, current.movingSec, current.campSec) {
            var editing by remember { mutableStateOf(false) }
            Disclosure("Интервалы записи", editing) { if (!busy) editing = !editing }
            if (!editing) {
                KeyValue("В движении", "${current.movingSec} с", Palette.Geo)
                KeyValue("На стоянке", "${current.campSec} с", Palette.Geo)
                LongIntervalWarning(current.movingSec, current.campSec)
            } else {
                var moving by remember { mutableStateOf(current.movingSec.toString()) }
                var parked by remember { mutableStateOf(current.campSec.toString()) }
                val move = moving.toSecondsOrNull()
                val camp = parked.toSecondsOrNull()
                IntervalField("В движении", moving, !busy, "interval-moving") { moving = it }
                Spacer(Modifier.height(8.dp))
                IntervalField("На стоянке", parked, !busy, "interval-camp") { parked = it }
                if (move == null || camp == null) {
                    Text("От 1 до 3600 секунд", color = Palette.Bad, style = MaterialTheme.typography.labelMedium)
                } else {
                    LongIntervalWarning(move, camp)
                }
                Spacer(Modifier.height(8.dp))
                HikeActionButton(
                    "Сохранить", Icons.Filled.Check, Palette.Good,
                    !busy && move != null && camp != null &&
                        (move != current.movingSec || camp != current.campSec),
                    Modifier.fillMaxWidth().testTag("interval-save"),
                ) {
                    if (move != null && camp != null) vm.viewModelScope.launch {
                        vm.repo.changeIntervals(move, camp, current, session)
                    }
                }
            }
        }
    }
}

@Composable
private fun LongIntervalWarning(moving: Int, camp: Int) {
    val limit = MAX_SAMPLE_GAP_MS / 1_000
    if (maxOf(moving, camp) > limit) {
        Text(
            "При интервале больше $limit с часть пути может не войти в расчёт расстояния.",
            color = Palette.Warn, style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun String.toSecondsOrNull() = toIntOrNull()?.takeIf { it in 1..3600 }

@Composable
private fun IntervalField(title: String, text: String, enabled: Boolean, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = { onChange(it.trim()) },
        label = { Text("$title, с") },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = text.toSecondsOrNull() == null,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
