package com.vabugeode.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.vabugeode.app.ui.components.LocalAppPermissions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Weather
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Небольшое окошко погоды на Главной: сегодня и завтра для места телефона */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeatherPanel(vm: AppViewModel) {
    val f by vm.weather.collectAsStateWithLifecycle()
    val forecast = f
    val zone = forecast?.zone ?: ZoneId.systemDefault()
    var now by remember(forecast) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(forecast) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = remember(forecast, today) {
        forecast?.days.orEmpty().mapNotNull { day ->
            runCatching { LocalDate.parse(day.date) }.getOrNull()?.let { date -> date to day }
        }.filter { (date, _) -> date == today || date == today.plusDays(1) }.sortedBy { it.first }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
        if (forecast == null || forecast.days.isEmpty()) {
            val permission = LocalAppPermissions.current?.location == false
            if (permission) {
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
                TextButton(onClick = {
                    ask.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION))
                }) { Text("Разрешить геолокацию для прогноза") }
            } else {
                Text("Для прогноза нужны интернет и геопозиция", Modifier.padding(vertical = 14.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            return@Column
        }
        val hasPlace = forecast.hasRecentLocation(now)
        val day = days.firstOrNull()?.second
        val title = when {
            day == null -> "Прогноз устарел"
            expanded -> "Прогноз"
            !hasPlace -> "Прогноз для последнего места"
            days.first().first != today -> "Завтра"
            else -> Weather.describe(day.code).replaceFirstChar { it.uppercase() }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).testTag("home-forecast")
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Свернуть прогноз" else "Подробнее о погоде") {
                    expanded = !expanded
                }.padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (day != null) {
                Icon(iconOf(day.code), null, Modifier.size(24.dp), tint = colorOf(day.code))
            } else {
                Icon(Icons.Default.Cloud, null, Modifier.size(24.dp), tint = Palette.TextDim)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, Modifier.padding(end = 6.dp), color = if (day == null) Palette.Warn else Palette.Text,
                        style = MaterialTheme.typography.titleMedium)
                    if (day != null && !expanded) {
                        Text(temperatureRange(day), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!expanded) {
                        val label = when {
                            day == null -> forecast.fetchedMs.takeIf { it > 0 }?.let(Fmt::dayMonth)
                            days.first().first == today -> "Сегодня"
                            !hasPlace -> "Завтра"
                            else -> null
                        }
                        if (label != null) Text("$label ·", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                    }
                    Text(forecast.place ?: "Место прогноза не определено",
                        color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                }
            }
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null, Modifier.size(18.dp), tint = Palette.Geo)
        }
        if (expanded) {
            val updated = if (forecast.fetchedMs > 0) Fmt.dateTime(forecast.fetchedMs) else "время неизвестно"
            val origin = if (hasPlace) "По месту телефона" else "По последнему месту телефона"
            Text("$origin · $updated", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            forecast.recentObservation(now)?.let { current ->
                Text("Для эффектов погоды · ${Weather.describe(current.code)}, ${Fmt.time(current.timeMs)}",
                    color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            if (day == null) {
                Text("Нет прогноза на сегодня или завтра", Modifier.padding(top = 6.dp),
                    color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            }
            days.forEach { (date, value) ->
                HorizontalDivider(Modifier.padding(top = 8.dp), color = Palette.Geo.copy(alpha = 0.18f))
                ForecastRow(dayLabel.format(date), value)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

private fun temperatureRange(day: Weather.Day) = "${temp(day.tMin)}…${temp(day.tMax)} °C"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForecastRow(label: String, day: Weather.Day) {
    val color = colorOf(day.code)
    val style = MaterialTheme.typography.labelMedium
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.align(Alignment.CenterVertically),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = style, color = Palette.Text)
            Icon(iconOf(day.code), null, Modifier.size(16.dp), tint = color)
            Text(Weather.describe(day.code).replaceFirstChar { it.uppercase() }, style = style, color = color)
        }
        Text(
            temperatureRange(day),
            Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Text,
        )
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Осадки ${day.precipProb}%", Modifier.padding(end = 6.dp), style = style,
            color = if (color == Palette.Humidity) color else Palette.TextDim)
        val wind = day.windMaxMs.takeIf { it.isFinite() && it >= 0.0 }
        Text(
            wind?.let { "Ветер до ${it.roundToInt()} м/с" } ?: "Ветер —",
            style = style, color = Palette.TextDim,
        )
    }
}

private val dayLabel = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))

private fun temp(v: Double) = if (v.isNaN()) "—" else v.roundToInt().let { if (it > 0) "+$it" else "$it" }

private fun iconOf(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Filled.WbSunny
    2 -> Icons.Filled.WbCloudy
    3, 45, 48 -> Icons.Filled.Cloud
    in 51..67, 80, 81, 82 -> Icons.Filled.WaterDrop
    in 71..77, 85, 86 -> Icons.Filled.AcUnit
    95, 96, 99 -> Icons.Filled.Thunderstorm
    else -> Icons.Filled.Cloud
}

private fun colorOf(code: Int) = when (code) {
    0, 1 -> Palette.Warn
    in 51..67, 80, 81, 82 -> Palette.Humidity
    in 71..77, 85, 86 -> Palette.Text
    95, 96, 99 -> Palette.Bad
    else -> Palette.TextDim
}
