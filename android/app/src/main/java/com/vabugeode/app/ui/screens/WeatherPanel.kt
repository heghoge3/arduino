package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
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
    val age = forecast?.let { System.currentTimeMillis() - it.fetchedMs }
    val updated = when {
        forecast == null -> null
        age!! < 3 * 60 * 60_000 -> "обновлено ${Fmt.time(forecast.fetchedMs)}"
        else -> "от ${Fmt.dayMonth(forecast.fetchedMs)} ${Fmt.time(forecast.fetchedMs)}"
    }
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel("Погода", Modifier.weight(1f))
            if (updated != null) {
                Text(updated, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, textAlign = TextAlign.End)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (forecast == null || days.isEmpty()) {
            Text(
                "Прогноз появится, когда у телефона будут интернет и позиция",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
            return@Column
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            days.forEachIndexed { i, (date, d) ->
                if (i == 1) VerticalDivider(Modifier.fillMaxHeight(), color = Palette.Geo.copy(alpha = 0.22f))
                Column(Modifier.weight(1f)) {
                    val label = when (date) {
                        today -> "СЕГОДНЯ"
                        today.plusDays(1) -> "ЗАВТРА"
                        null -> "Дата неизвестна"
                        else -> dayLabel.format(date)
                    }
                    Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(iconOf(d.code), null, tint = colorOf(d.code), modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${temp(d.tMin)}…${temp(d.tMax)} °C",
                            style = MaterialTheme.typography.titleMedium, color = Palette.Text,
                        )
                    }
                    Text(Weather.describe(d.code), style = MaterialTheme.typography.labelMedium, color = colorOf(d.code))
                    Text("осадки ${d.precipProb}%", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    val wind = d.windMaxMs.takeIf { it.isFinite() && it >= 0.0 }
                    Text(
                        wind?.let { "ветер до ${it.roundToInt()}\u00A0м/с" } ?: "ветер —",
                        style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Place, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                forecast.place ?: "Место прогноза не определено",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        }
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
