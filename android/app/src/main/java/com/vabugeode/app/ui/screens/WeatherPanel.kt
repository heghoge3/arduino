package com.vabugeode.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import com.vabugeode.app.ui.components.quietClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.data.PhoneLocation
import com.vabugeode.app.data.Weather
import com.vabugeode.app.data.WeatherUpdates
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun WeatherPanel(vm: AppViewModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val forecast by vm.weather.collectAsStateWithLifecycle()
    val update by vm.weatherUpdates.state.collectAsStateWithLifecycle()
    var now by remember(forecast) { mutableStateOf(System.currentTimeMillis()) }
    var allowed by remember { mutableStateOf(PhoneLocation.permitted(context)) }
    var denied by rememberSaveable { mutableStateOf(false) }
    // A permission result can arrive just before RESUMED. Keep at most one retry
    // and let this pane own the work, including cancellation on pause or removal.
    val manual = remember(vm, lifecycle) { Channel<Unit>(Channel.CONFLATED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        denied = !granted
        if (granted) manual.trySend(Unit)
    }
    LaunchedEffect(vm, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                for (request in manual) {
                    if (PhoneLocation.permitted(context)) launch { vm.weatherUpdates.refresh(manual = true) }
                }
            }
            var minutes = 0
            while (true) {
                now = System.currentTimeMillis()
                allowed = PhoneLocation.permitted(context)
                if (allowed) denied = false
                if (allowed && minutes % 5 == 0) launch { vm.weatherUpdates.refreshVisible() }
                delay(60_000L)
                minutes++
            }
        }
    }
    val busy = update == WeatherUpdates.State.UPDATING
    val needsSettings = denied && !allowed
    val refresh: () -> Unit = {
        if (PhoneLocation.permitted(context)) manual.trySend(Unit)
        else if (needsSettings) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)))
        else ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val f = forecast
    val today = f?.today(now)
    val days = remember(f, today) {
        if (today == null) emptyList() else f.upcoming(today)
    }
    val day = days.firstOrNull()?.takeIf { it.first == today }?.second
    var expanded by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { BringIntoViewRequester() }
    var revealOnTap by remember { mutableStateOf(false) }
    LaunchedEffect(revealOnTap) {
        if (revealOnTap) {
            withFrameNanos { }
            reveal.bringIntoView()
            revealOnTap = false
        }
    }
    val hint = when {
        busy -> null
        needsSettings -> "Геолокация отключена"
        update == WeatherUpdates.State.NO_LOCATION -> if (f == null) "Для прогноза нужна геопозиция" else null
        update == WeatherUpdates.State.FAILED -> "Не удалось обновить"
        else -> null
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(reveal).clip(RoundedCornerShape(7.dp))
        .readingPanelSurface().padding(start = 12.dp, end = 4.dp)) {
        if (f == null && !allowed) {
            TextButton(onClick = refresh) {
                Text(if (needsSettings) "Открыть настройки геолокации" else "Разрешить геолокацию для прогноза")
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val header = Modifier.weight(1f).heightIn(min = 60.dp).testTag("home-forecast")
            val action = if (f == null) header else header
                .semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
                .quietClick(onClickLabel = if (expanded) "Свернуть прогноз" else "Подробнее о погоде") {
                    expanded = !expanded
                    revealOnTap = expanded
                }
            // With large fonts, give the location and any warning the space
            // under both icons too. Keep this line inside the expand action.
            val wideDetails = LocalDensity.current.fontScale > 1.3f
            val details: @Composable () -> Unit = {
                if (f != null) {
                    val location = f.place ?: "Место прогноза не определено"
                    val line = when {
                        busy -> "$location · обновляем…"
                        update == WeatherUpdates.State.NO_LOCATION && f.fetchedMs > 0 -> {
                            val date = if (f.today(f.fetchedMs) == today) "" else Fmt.dayMonth(f.fetchedMs) + " "
                            val prefix = if (expanded) "обновлено" else "обн."
                            "$location · $prefix $date" + Fmt.time(f.fetchedMs)
                        }
                        else -> location
                    }
                    Text(line, color = Palette.TextDim,
                        style = MaterialTheme.typography.labelMedium)
                }
                if (hint != null) Text(hint, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            Column(action.padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(iconOf(day?.code ?: -1), null, Modifier.size(22.dp), tint = day?.let { colorOf(it.code) } ?: Palette.TextDim)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val title = when {
                            f == null -> if (busy) "Обновляем прогноз" else "Погода"
                            day == null -> "Прогноз устарел"
                            !f.hasRecentLocation(now) -> "Прогноз для последнего места"
                            now - f.fetchedMs !in 0..3_600_000L -> "Сохранённый прогноз"
                            expanded -> "Прогноз"
                            else -> Weather.describe(day.code).replaceFirstChar { it.uppercase() }
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(title, Modifier.padding(end = 5.dp), color = if (day == null && f != null) Palette.Warn else Palette.Text,
                                style = MaterialTheme.typography.titleMedium)
                            if (day != null && !expanded) {
                                Text(temperatureRange(day), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        if (!wideDetails) details()
                    }
                    if (f != null) Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        null, Modifier.size(18.dp), tint = Palette.Geo)
                }
                if (wideDetails) details()
            }
            IconButton(onClick = refresh, enabled = !busy, modifier = Modifier.size(48.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = Palette.Geo, strokeWidth = 2.dp)
                else if (needsSettings) Icon(Icons.Filled.Settings, "Настройки геолокации", Modifier.size(19.dp), tint = Palette.Geo)
                else Icon(Icons.Filled.Refresh, "Обновить прогноз", Modifier.size(19.dp), tint = Palette.Geo)
            }
        }
        if (expanded && f != null) {
            Column(Modifier.padding(end = 8.dp)) {
                if (days.isEmpty()) Text("Нет актуального прогноза", color = Palette.TextDim,
                    style = MaterialTheme.typography.bodyMedium)
                days.forEach { (date, value) ->
                    HorizontalDivider(Modifier.padding(top = 6.dp), color = Palette.Geo.copy(alpha = .18f))
                    ForecastRow(when (date) {
                        today -> "Сегодня"
                        today?.plusDays(1) -> "Завтра"
                        else -> dayLabel.format(date).replaceFirstChar { it.uppercase() }
                    }, value)
                }
                Spacer(Modifier.height(10.dp))
            }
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
        Text(if (day.precipProb in 0..100) "Осадки ${day.precipProb}%" else "Осадки —", Modifier.padding(end = 6.dp), style = style,
            color = if (color == Palette.Humidity) color else Palette.TextDim)
        val wind = day.windMaxMs.takeIf { it.isFinite() && it >= 0.0 }
        Text(
            wind?.let { "Ветер до ${it.roundToInt()} м/с" } ?: "Ветер —",
            style = style, color = Palette.TextDim,
        )
    }
}

private val dayLabel = DateTimeFormatter.ofPattern("EEEE", Locale.forLanguageTag("ru"))

private fun temp(v: Double) = if (!v.isFinite()) "—" else v.roundToInt().let { if (it > 0) "+$it" else "$it" }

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
