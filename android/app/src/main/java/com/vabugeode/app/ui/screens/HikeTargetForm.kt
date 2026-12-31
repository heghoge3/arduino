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
import com.vabugeode.app.data.GOAL_RADIUS_M
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.directionBetween
import com.vabugeode.app.data.valid
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapVert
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
    origin: GoalFix? = null,
) {
    var latitude by rememberSaveable(initialLat) { mutableStateOf(initialLat) }
    var longitude by rememberSaveable(initialLon) { mutableStateOf(initialLon) }
    val local = localName != null
    val lat = coordinate(latitude, 90)
    val lon = coordinate(longitude, 180)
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
        val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.4f
        Row(Modifier.fillMaxWidth().heightIn(min = if (local) 48.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!local || !large) {
                Icon(if (local) Icons.Filled.Place else Icons.Filled.Memory, null, tint = Palette.Geo)
            }
            Text(when {
                local -> "Новая метка"
                active -> "Цель текущего похода"
                else -> "Цель следующего похода"
            }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
            if (local && available && !saving) {
                val oldLat = latitude
                val oldLon = longitude
                val newLat = coordinate(oldLon, 90)
                val newLon = coordinate(oldLat, 180)
                if (newLat != null && newLon != null && newLat != newLon) {
                    IconButton(modifier = Modifier.size(48.dp), onClick = {
                        // Do not overwrite an edit from the same frame. The
                        // previous Save callback checks the pair as well.
                        if (latitude == oldLat && longitude == oldLon) {
                            latitude = oldLon
                            longitude = oldLat
                        }
                    }) {
                        Icon(Icons.Filled.SwapVert, "Поменять широту и долготу местами", tint = Palette.Geo)
                    }
                }
            }
        }
        if (!local) Text(when {
            active -> "Стрелка «Трек» будет вести к этой точке до смены цели или конца похода."
            else -> "На приборе стрелка «Трек» покажет направление по прямой к этой цели."
        }, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        if (localName != null) {
            OutlinedTextField(
                value = localName, onValueChange = { if (it.length <= GOAL_NAME_LIMIT) onNameChange(it) },
                label = { Text(if (large) "Название" else "Название (по желанию)") },
                placeholder = if (large) ({ Text("Необязательно") }) else null,
                singleLine = true, shape = RoundedCornerShape(6.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        CoordinatePairFields(latitude, longitude, !saving, showExamples = true) { a, b ->
            if (a != null) latitude = a
            if (b != null) longitude = b
        }
        if (local && available && lat != null && lon != null && (lat != 0.0 || lon != 0.0) &&
            origin != null && origin.valid && (origin.lat != 0.0 || origin.lon != 0.0)) {
            directionBetween(origin.lat, origin.lon, lat, lon)?.let { direction ->
                val prefix = when {
                    direction.metres <= GOAL_RADIUS_M -> ""
                    large -> "По прямой\n"
                    else -> "По прямой · "
                }
                Text(prefix + direction.description(), color = Palette.Geo,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        if (local && lat == 0.0 && lon == 0.0) {
            Text("Нулевая пара означает отсутствие позиции.", color = Palette.Warn,
                style = MaterialTheme.typography.labelMedium)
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
internal fun CoordinatePairFields(
    latitude: String, longitude: String, enabled: Boolean, showExamples: Boolean = false,
    // A null component means leave it untouched. Two keyboard edits can
    // arrive before recomposition, so never send a captured sibling value.
    onEdit: (String?, String?) -> Unit,
) {
    var rejectedLink by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun update(input: String, north: Boolean) {
        if (!enabled) return
        val point = coordinatePair(input)
        if (point != null) {
            rejectedLink = null
            onEdit(point.first.goalText(), point.second.goalText())
            return
        }
        // Never put an unparsed link (possibly with private parameters)
        // in a saved draft. A failed paste also invalidates the old pin.
        val link = input.contains("://") || input.trimStart().startsWith("geo:", ignoreCase = true)
        rejectedLink = if (link) north else null
        val value = if (link) "" else input.take(128)
        if (north) onEdit(value, null) else onEdit(null, value)
    }
    CoordinateField("Широта", latitude, 90, rejectedLink == true, enabled) { update(it, true) }
    CoordinateField("Долгота", longitude, 180, rejectedLink == false, enabled) { update(it, false) }
    if (showExamples && rejectedLink == null && latitude.isBlank() && longitude.isBlank()) {
        Text("Вставьте пару координат или ссылку на точку.\n59.93, 30.31  ·  59°55′48″N 30°18′36″E\nС прибора · N59°55.800′ E30°18.600′",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}

@Composable
private fun CoordinateField(label: String, value: String, limit: Int, rejectedLink: Boolean,
                            enabled: Boolean, onChange: (String) -> Unit) {
    val error = rejectedLink || value.isNotBlank() && coordinate(value, limit) == null
    OutlinedTextField(
        value, onChange, enabled = enabled, label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(6.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(), isError = error,
        supportingText = if (error) ({
            Text(if (rejectedLink) "Точка не найдена. Вставьте координаты." else "$label от −$limit до $limit°")
        }) else null,
        trailingIcon = {
            TextButton(enabled = enabled, modifier = Modifier.semantics { contentDescription = "Изменить знак · $label" }, onClick = {
                val input = value.trim().replace('−', '-')
                onChange(if (input.startsWith("-")) input.drop(1) else "-" + input.removePrefix("+"))
            }) { Text("±") }
        },
    )
}
