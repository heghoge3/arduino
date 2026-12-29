package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.data.HikeGoal
import com.vabugeode.app.data.pointAt
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun BearingPointSheet(
    origin: HikeGoal, onBack: () -> Unit, originNumber: Int? = null, openDraft: (Double, Double) -> Unit,
) {
    val input = remember { Saver<String, String>(save = { it.takeIf { text -> text.length <= 128 } }, restore = { it }) }
    var angle by rememberSaveable(origin, stateSaver = input) { mutableStateOf("") }
    var distance by rememberSaveable(origin, stateSaver = input) { mutableStateOf("") }
    fun digits(text: String) = text.takeIf { it.all { c -> c in '0'..'9' } }?.toIntOrNull()
    val heading = digits(angle)?.takeIf { it in 0..360 }
    val metres = digits(distance)?.takeIf { it in 1..99_999 }
    val result = if (heading != null && metres != null) origin.pointAt(heading, metres) else null
    val large = LocalDensity.current.fontScale > 1.35f
    HikeConfirmationSheet(onDismiss = onBack) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "К списку точек", tint = Palette.Geo) }
            Text("Точка по азимуту", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.fillMaxWidth().recessedDisplay().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel(if (originNumber == null) "От ориентира" else "От точки $originNumber")
                if (origin.name.isNotEmpty()) Text(origin.name, color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                if (heading == null) Text("Истинный север", color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
                else BigValue("${heading % 360}°", Fmt.compass((heading % 360).toDouble()), Palette.Geo, 32.sp)
            }
            if (!large) BearingDial(heading)
        }
        @Composable fun Entry(title: String, input: String, problem: String?, modifier: Modifier, edit: (String) -> Unit) {
            OutlinedTextField(input, edit, modifier = modifier, singleLine = true, label = { Text(title) },
                shape = RoundedCornerShape(6.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = problem != null, supportingText = problem?.let { { Text(it) } })
        }
        val angleError = if (angle.isNotEmpty() && heading == null) "От 0 до 360°" else null
        val rangeError = if (distance.isNotEmpty() && metres == null) "От 1 до 99 999 м" else null
        if (large) {
            Entry("Азимут, °", angle, angleError, Modifier.fillMaxWidth()) { angle = it }
            Entry("Расстояние, м", distance, rangeError, Modifier.fillMaxWidth()) { distance = it }
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry("Азимут, °", angle, angleError, Modifier.weight(1f)) { angle = it }
            Entry("Расстояние, м", distance, rangeError, Modifier.weight(1f)) { distance = it }
        }
        if (result != null) {
            Column(Modifier.fillMaxWidth().readingPanelSurface().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel("Новая точка")
                Text(Fmt.coord(result.first, result.second), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            }
        } else if (heading != null && metres != null) {
            Text("Не удалось определить направление у полюса.", color = Palette.Warn)
        }
        HikeActionButton("Проверить точку", Icons.Filled.AddLocationAlt, Palette.Geo, result != null,
            Modifier.fillMaxWidth()) { result?.let { openDraft(it.first, it.second) } }
        Text("Отсчёт от истинного севера по часовой стрелке. Дальность по прямой. Сохранение на следующем шаге.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
    }
}

// A fixed north-up diagram of the typed angle. No magnetometer or permissions.
@Composable
private fun BearingDial(heading: Int?) {
    Canvas(Modifier.size(84.dp)) {
        val radius = size.minDimension / 2
        for (i in 0 until 36) rotate(i * 10f) {
            val major = i % 9 == 0
            drawLine(if (i == 0) Palette.SunsetSun else if (major) Palette.Text else Palette.TextDim,
                Offset(center.x, 0f), Offset(center.x, radius * if (major) .21f else .09f),
                if (major) 2.dp.toPx() else 1.dp.toPx())
        }
        if (heading != null) rotate(heading.toFloat()) {
            val arrow = Path().apply {
                moveTo(center.x, radius * .26f)
                lineTo(center.x + radius * .27f, center.y + radius * .53f)
                lineTo(center.x, center.y + radius * .26f)
                lineTo(center.x - radius * .27f, center.y + radius * .53f)
                close()
            }
            drawPath(arrow, Palette.Geo)
        } else drawCircle(Palette.TextDim, 2.dp.toPx())
    }
}
