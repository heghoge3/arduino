package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun HikeTargetForm(
    initialLat: String,
    initialLon: String,
    available: Boolean,
    onCancel: () -> Unit,
    onMap: () -> Unit,
    onConfirm: (Double, Double) -> Unit,
    onClearTarget: () -> Unit,
) {
    var latitude by rememberSaveable(initialLat) { mutableStateOf(initialLat) }
    var longitude by rememberSaveable(initialLon) { mutableStateOf(initialLon) }
    fun coordinate(input: String, limit: Double) = input.trim().replace(',', '.').replace('−', '-')
        .toDoubleOrNull()?.takeIf { it in -limit..limit }
    val lat = coordinate(latitude, 90.0)
    val lon = coordinate(longitude, 180.0)
    var confirmClear by remember(available) { mutableStateOf(false) }
    if (confirmClear && available) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Убрать цель следующего похода?") },
            text = { Text("Точки маршрута на телефоне сохранятся.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearTarget()
                }) { Text("Убрать с прибора", color = Palette.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
        )
    }
    Panel(accent = Palette.Geo) {
        SectionLabel("Цель следующего похода")
        Text(
            "На приборе стрелка «Трек» покажет направление по прямой к этой цели.",
            color = Palette.TextDim,
        )
        CoordinateField("Широта", latitude, 90, lat == null) { latitude = it }
        CoordinateField("Долгота", longitude, 180, lon == null) { longitude = it }
        TextButton(onClick=onMap) { Text("Выбрать на карте") }
        TextButton(onClick = { confirmClear = true }, enabled = available) { Text("Убрать цель") }
        Row {
            TextButton(onClick=onCancel) { Text("Отмена") }
            TextButton(enabled=available&&lat!=null&&lon!=null,onClick={onConfirm(lat!!,lon!!)}) { Text("Сохранить на устройстве") }
        }
        if (!available) Text(
            "Подключите устройство и дождитесь подтверждения состояния перед стартом.",
            color = Palette.TextDim,
        )
    }
}

@Composable
private fun CoordinateField(label: String, value: String, limit: Int, invalid: Boolean, onChange: (String) -> Unit) {
    val error = invalid && value.isNotBlank()
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(), isError = error,
        supportingText = if (error) ({ Text("$label от −$limit до $limit°") }) else null,
        trailingIcon = {
            TextButton(onClick = {
                val input = value.trim().replace('−', '-')
                onChange(if (input.startsWith("-")) input.drop(1) else "-" + input.removePrefix("+"))
            }) { Text("±") }
        },
    )
}
