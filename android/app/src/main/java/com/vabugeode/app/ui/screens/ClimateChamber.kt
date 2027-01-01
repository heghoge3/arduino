package com.vabugeode.app.ui.screens

import com.vabugeode.app.ui.components.quietClick
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

internal enum class Precipitation(val label: String) { NONE("Без осадков"), RAIN("Дождь"), SNOW("Снег") }

// A display-only overlay. No simulated data is sent to the device or written to the track.
internal data class Climate(
    val temperature: Int = -20,
    val light: GlassLight = GlassLight.DAWN,
    val humidity: Int = 75,
    val wind: Int = 4,
    val clouds: Int = 15,
    val precipitation: Precipitation = Precipitation.NONE,
    val intensity: Int = 70,
    val fog: Int = 0,
    val storm: Boolean = false,
) {
    fun scene(): GlassScene {
        val air = Air(
            rain = if (precipitation == Precipitation.RAIN) intensity / 100f else 0f,
            snow = if (precipitation == Precipitation.SNOW) intensity / 100f else 0f,
            fog = fog / 100f, wind = (wind / 20f).coerceAtMost(1f),
            clouds = clouds / 100f, storm = storm, heat = heatLevel(temperature.toDouble()),
        )
        return GlassScene(light, air = air)
    }
}

internal val climates = linkedMapOf(
    "Мороз" to Climate(),
    "Метель" to Climate(-20, GlassLight.NIGHT, 92, 20, 92, Precipitation.SNOW, 100),
    "Гроза" to Climate(18, GlassLight.SUNSET, 96, 13, 85, Precipitation.RAIN, 95, 10, true),
    "Туман" to Climate(4, GlassLight.DAWN, 99, 1, 45, fog = 95),
    "Жара" to Climate(41, GlassLight.DAY, 25, 2, 0),
    "Морось" to Climate(12, GlassLight.NIGHT, 89, 5, 65, Precipitation.RAIN, 25),
)

@Composable
internal fun ClimateChamber(vm: AppViewModel, initiallyExpanded: Boolean = false) {
    val state by vm.climate.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Panel {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).quietClick { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically) {
            Text("Климатическая камера", Modifier.weight(1f), color = Palette.Geo)
            Text(if (expanded) "−" else "+", color = Palette.TextDim)
        }
        if (expanded || state != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Показать на главной", Modifier.weight(1f), color = Palette.Text)
                Switch(state != null, { vm.climate.value = if (it) vm.lastClimate else null })
            }
        }
        if (expanded) {
            var draft by remember { mutableStateOf(state ?: vm.lastClimate) }
            ClimateEditor(draft) {
                draft = it
                vm.lastClimate = it
                if (state != null) vm.climate.value = it
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClimateEditor(c: Climate, change: (Climate) -> Unit) {
    Text("Только оформление эмулятора. Замеры и запись похода не меняются.",
        color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(135.dp).recessedDisplay().then(chamberGlass(c)),
        contentAlignment = Alignment.Center) {
        Text("${c.temperature} °C", color = Palette.Text, style = MaterialTheme.typography.headlineMedium)
    }
    Text("Проведи по стеклу вбок, чтобы протереть его.", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        climates.forEach { (name, preset) -> TermButton(name, Palette.Geo, selected = c == preset) { change(preset) } }
    }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(GlassLight.DAWN to "Восход", GlassLight.DAY to "День", GlassLight.SUNSET to "Закат",
            GlassLight.NIGHT to "Ночь").forEach { (light, label) ->
            TermButton(label, Palette.Warn, selected = light == c.light) { change(c.copy(light = light)) }
        }
    }
    Spacer(Modifier.height(12.dp))
    ClimateSlider("Температура", c.temperature, -40..50, "°C") { change(c.copy(temperature = it)) }
    ClimateSlider("Влажность", c.humidity) { change(c.copy(humidity = it)) }
    ClimateSlider("Ветер", c.wind, 0..25, "м/с") { change(c.copy(wind = it)) }
    ClimateSlider("Облачность", c.clouds) { change(c.copy(clouds = it)) }
    ClimateSlider("Туман", c.fog) { change(c.copy(fog = it)) }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Precipitation.entries.forEach { p ->
            TermButton(p.label, Palette.Geo, selected = p == c.precipitation) { change(c.copy(precipitation = p)) }
        }
    }
    if (c.precipitation != Precipitation.NONE) {
        ClimateSlider("Интенсивность", c.intensity, 1..100) { change(c.copy(intensity = it)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Отблески грозы", Modifier.weight(1f), color = Palette.Text)
        Switch(c.storm, { change(c.copy(storm = it)) })
    }
}

@Composable
private fun ClimateSlider(label: String, value: Int, range: IntRange = 0..100, unit: String = "%", change: (Int) -> Unit) {
    Row {
        Text(label, Modifier.weight(1f), color = Palette.Text)
        Text("$value $unit", color = Palette.Geo)
    }
    Slider(value.toFloat(), { change(it.roundToInt()) }, valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(thumbColor = Palette.Geo, activeTrackColor = Palette.Geo))
}
