package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vabugeode.app.data.GOAL_NAME_LIMIT
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Place
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HikeTargetForm(
    initialLat: String,
    initialLon: String,
    available: Boolean,
    onCancel: () -> Unit = {},
    onMap: (Pair<String, String>) -> Unit = {},
    onConfirm: (Double, Double) -> Unit,
    onClearTarget: () -> Unit,
    active: Boolean = false,
    localName: String? = null,
    onNameChange: (String) -> Unit = {},
    saving: Boolean = false,
) {
    var latitude by rememberSaveable(initialLat) { mutableStateOf(initialLat) }
    var longitude by rememberSaveable(initialLon) { mutableStateOf(initialLon) }
    val local = localName != null
    val lat = coordinate(latitude, 90)
    val lon = coordinate(longitude, 180)
    fun update(input: String, north: Boolean) {
        val pair = coordinatePair(input)
        if (pair != null) {
            latitude = pair.first.goalText()
            longitude = pair.second.goalText()
        } else if (north) latitude = input.take(128) else longitude = input.take(128)
    }
    var confirmClear by remember(available) { mutableStateOf(false) }
    if (confirmClear && available) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(if (active) "Убрать цель текущего похода?" else "Убрать цель следующего похода?") },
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
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (local) Icons.Filled.Place else Icons.Filled.Memory, null, tint = Palette.Geo)
            Text(when {
                local -> "Новая метка"
                active -> "Цель текущего похода"
                else -> "Цель следующего похода"
            }, style = MaterialTheme.typography.titleLarge, color = Palette.Text)
        }
        Text(when {
            local -> "После сохранения метку можно выбрать целью."
            active -> "Стрелка «Трек» будет вести к этой точке до смены цели или конца похода."
            else -> "На приборе стрелка «Трек» покажет направление по прямой к этой цели."
        }, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        if (localName != null) {
            OutlinedTextField(
                value = localName, onValueChange = { if (it.length <= GOAL_NAME_LIMIT) onNameChange(it) },
                label = { Text("Название (по желанию)") }, singleLine = true, shape = RoundedCornerShape(6.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        CoordinateField("Широта", latitude, 90, lat == null, enabled = !saving) { update(it, true) }
        CoordinateField("Долгота", longitude, 180, lon == null, enabled = !saving) { update(it, false) }
        if (local && lat == 0.0 && lon == 0.0) {
            Text("Нулевая пара означает отсутствие позиции.", color = Palette.Warn,
                style = MaterialTheme.typography.labelMedium)
        }
        if (latitude.isBlank() && longitude.isBlank()) {
            Text("В одно поле · пара координат или ссылка geo:\n59.93, 30.31  ·  59°55′48″N 30°18′36″E\nС прибора · N59°55.800′ E30°18.600′",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        if (!local) CompactHikeButton("Выбрать на карте", Icons.Filled.Map, Palette.Geo, !saving, false,
            Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onMap(latitude to longitude) }
        HikeActionButton(
            text = when {
                saving -> "Ждём подтверждение…"
                local -> "Сохранить на телефоне"
                else -> "Сохранить на устройстве"
            },
            icon = Icons.Filled.Check, color = Palette.Good,
            enabled = available && !saving && lat != null && lon != null && !(local && lat == 0.0 && lon == 0.0),
            onClick = {
                // Both text changes and an earlier button event can arrive before the next frame.
                if (lat != null && lon != null && lat == coordinate(latitude, 90) && lon == coordinate(longitude, 180)) {
                    onConfirm(lat, lon)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (!local) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onCancel, enabled = !saving) { Text("Отмена") }
            TextButton(onClick = { confirmClear = true }, enabled = available && !saving) {
                Text("Убрать цель", color = Palette.Bad)
            }
        }
        if (!available && !saving) Text(when {
            local -> "Этот поход больше не активен."
            active -> "Проверьте связь и заново откройте цель текущего похода."
            else -> "Подключите устройство и дождитесь подтверждения состояния перед стартом."
        }, color = Palette.TextDim)
    }
}

@Composable
internal fun CoordinateField(label: String, value: String, limit: Int, invalid: Boolean, enabled: Boolean, onChange: (String) -> Unit) {
    val error = invalid && value.isNotBlank()
    OutlinedTextField(
        value, onChange, enabled = enabled, label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(6.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(), isError = error,
        supportingText = if (error) ({ Text("$label от −$limit до $limit°") }) else null,
        trailingIcon = {
            TextButton(enabled = enabled, modifier = Modifier.semantics { contentDescription = "Изменить знак · $label" }, onClick = {
                val input = value.trim().replace('−', '-')
                onChange(if (input.startsWith("-")) input.drop(1) else "-" + input.removePrefix("+"))
            }) { Text("±") }
        },
    )
}
