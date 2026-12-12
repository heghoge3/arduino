package com.vabugeode.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Weather
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.SectionLabel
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
    var today by remember(zone) { mutableStateOf(LocalDate.now(zone)) }
    LaunchedEffect(zone) {
        while (true) {
            today = LocalDate.now(zone)
            delay(60_000)
        }
    }
    val days = remember(forecast, today) {
        val dated = forecast?.days.orEmpty().map { day ->
            runCatching { LocalDate.parse(day.date) }.getOrNull() to day
        }
        dated.filter { (date, _) -> date != null && date >= today }.ifEmpty { dated }.take(2)
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val toggle = if (days.isEmpty()) Modifier else Modifier.clickable(
        role = Role.Button,
        onClickLabel = if (expanded) "Свернуть прогноз" else "Показать осадки и ветер",
    ) { expanded = !expanded }
    Column(Modifier.fillMaxWidth().readingPanelSurface().then(toggle).padding(horizontal = 11.dp, vertical = 7.dp)) {
        if (forecast == null || days.isEmpty()) {
            SectionLabel("Погода")
            Spacer(Modifier.height(8.dp))
            Text(
                "Прогноз появится, когда у телефона будут интернет и позиция",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
            if (LocalAppPermissions.current?.location == false) {
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
                TextButton(onClick = {
                    ask.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION))
                }) { Text("Разрешить геолокацию") }
            }
            return@Column
        }
        val fresh = System.currentTimeMillis() - forecast.fetchedMs < 3 * 60 * 60_000L
        val time = Fmt.time(forecast.fetchedMs)
        val updated = if (fresh) time else "от ${Fmt.dayMonth(forecast.fetchedMs)} $time"
        FlowRow(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                Modifier.padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Place, "Место прогноза", Modifier.size(13.dp), tint = Palette.TextDim)
                Text(
                    forecast.place ?: "Место прогноза не определено",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Refresh, "Обновление прогноза", Modifier.size(13.dp), tint = Palette.TextDim)
                Text(updated, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    null, Modifier.size(16.dp), tint = Palette.Geo)
            }
        }
        days.forEachIndexed { index, (date, day) ->
            HorizontalDivider(color = Palette.Geo.copy(alpha = 0.18f))
            val label = when (date) {
                today -> "Сегодня"
                today.plusDays(1) -> "Завтра"
                null -> "Дата неизвестна"
                else -> dayLabel.format(date)
            }
            ForecastRow(label, day, expanded)
            if (index < days.lastIndex) Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForecastRow(label: String, day: Weather.Day, expanded: Boolean) {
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
            "${temp(day.tMin)}…${temp(day.tMax)} °C",
            Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Text,
        )
    }
    if (!expanded) return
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
