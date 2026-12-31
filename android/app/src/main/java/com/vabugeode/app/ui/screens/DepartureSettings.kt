package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.Meter
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.quietClick
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import com.vabugeode.app.ui.components.PanelDisclosure
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.data.navigationFix
import com.vabugeode.app.model.*
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.gadgetIssues
import com.vabugeode.app.ui.theme.Palette

internal data class Departure(
    val power: String, val sd: String, val gps: String, val recording: String,
    val issues: List<GadgetIssue>, val percent: Int? = null, val charging: Boolean = false,
    val outlook: List<ChargeAt> = emptyList(),
    val toReserveMinutes: Int? = null,
) {
    val summary get() = issues.firstOrNull { it.critical }?.title ?: issues.firstOrNull()?.title
        ?: "$power · $sd"
}

internal fun departure(
    link: LinkState, fresh: Boolean, status: DeviceStatus?, checks: List<SelfCheck>,
): Departure? {
    if (link != LinkState.CONNECTED || !fresh || status == null) return null
    val issues = gadgetIssues(status, checks)
    val battery = status.power
    val power = when {
        !battery.batteryKnown || battery.percent !in 0..100 -> "Заряд неизвестен"
        battery.charging -> "${battery.percent} % · зарядка"
        else -> "${battery.percent} %"
    }
    val card = checks.firstOrNull { it.id == 6 }
    val sd = when {
        issues.any { it.key == "sd" } -> "SD недоступна"
        issues.any { it.key == "sd-space" } -> "Мало места на SD"
        card?.level == CheckLevel.ERROR -> "Проверьте SD"
        status.sdOk == true -> "SD доступна"
        else -> "Нет данных об SD"
    }
    val gps = when {
        issues.any { it.key == "gps-module" } -> "Модуль не отвечает"
        issues.any { it.key == "gps-spoof" } -> "Координаты под сомнением"
        status.gps.fix == GpsFix.OFF -> "Выключен"
        status.gps.recovering -> "Проверка координат"
        status.positionSource == PositionSource.PDR -> "По шагам · нет позиции GPS"
        status.navigationFix() != null -> "${status.gps.fix.title} · спутников ${status.gps.satsUsed}"
        status.gps.fix == GpsFix.SEARCHING -> "Поиск спутников"
        else -> "Нет проверенной позиции"
    }
    return Departure(power, sd, gps, if (status.recording) "Идёт запись" else "Запись не идёт", issues,
        battery.percent.takeIf { battery.batteryKnown && it in 0..100 }, battery.charging,
        if (issues.any { it.key.startsWith("battery-") && it.critical }) emptyList() else battery.chargeOutlook(),
        if (issues.any { it.key.startsWith("battery-") }) null else battery.toReserveMinutes())
}

@Composable
internal fun rememberDeparture(vm: AppViewModel): Departure? {
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val info by vm.repo.info.collectAsStateWithLifecycle()
    val confirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    return remember(link, fresh, status, info, confirmed) {
        departure(link, fresh, status, if (confirmed) info?.checks.orEmpty() else emptyList())
    }
}

@Composable
internal fun DepartureSettings(vm: AppViewModel, source: Source, open: (SettingsPage) -> Unit) {
    DeparturePanel(rememberDeparture(vm), rememberPhoneFiles(), source, open)
}

@Composable
internal fun DeparturePanel(state: Departure?, phone: PhoneFiles, source: Source, open: (SettingsPage) -> Unit) {
    val demo = source == Source.EMULATOR
    SectionLabel(if (demo) "Эмулятор · учебные данные" else "Прибор")
    if (state == null) {
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!demo) Icon(Icons.Filled.BluetoothDisabled, null, Modifier.size(20.dp), tint = Palette.TextDim)
                Text("Нет свежих показаний", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            }
            Text(if (demo) "Дождитесь данных эмулятора." else "Проверьте подключение и дождитесь ответа прибора.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            if (!demo) CompactHikeButton(SettingsPage.CONNECTION.title, SettingsPage.CONNECTION.icon,
                Palette.Geo, true, false, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { open(SettingsPage.CONNECTION) }
        }
    } else {
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(14.dp)) {
            val tint = state.issues.firstOrNull { it.key.startsWith("battery-") }?.color ?: Palette.Battery
            if (state.percent != null) {
                SectionLabel(if (state.charging) "Идёт зарядка" else "Аккумулятор")
                BigValue(state.percent.toString(), "%", tint, 38.sp)
                Meter(state.percent / 100f, tint)
                Spacer(Modifier.height(10.dp))
            } else DepartureRow("Аккумулятор", state.power)
            if (state.outlook.isNotEmpty()) ChargePreview(state.outlook, state.toReserveMinutes)
            DepartureRow("Карта памяти", state.sd)
            DepartureRow("GPS", state.gps)
            DepartureRow("Поход", state.recording)
            for (issue in state.issues.sortedByDescending { it.critical }) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Palette.Outline)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = issue.color)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(issue.title, color = issue.color, style = MaterialTheme.typography.titleMedium)
                        Text(issue.guidance, color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    SectionLabel("На телефоне")
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 14.dp)) {
        DepartureAction(SettingsPage.MAPS, phone.maps, open)
        HorizontalDivider(color = Palette.Outline)
        DepartureAction(SettingsPage.BACKUPS, phone.copies, open)
    }
    Text("До выхода проверьте, что карта покрывает весь маршрут.", color = Palette.TextDim,
        style = MaterialTheme.typography.bodyMedium)
}

// Coarse intervals avoid promising the last minute before the reserve.
internal fun reserveLabel(minutes: Int): String = when {
    minutes < 15 -> "< 15 мин"
    minutes < 60 -> "≈ ${minutes / 15 * 15} мин"
    minutes < 12 * 60 && minutes % 60 >= 30 -> "≈ ${minutes / 60} ч 30 мин"
    else -> "≈ ${minutes / 60} ч"
}

@Composable
private fun ChargePreview(outlook: List<ChargeAt>, toReserveMinutes: Int?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    PanelDisclosure("Прогноз заряда", expanded, { expanded = !expanded })
    if (!expanded) return
    Text("При прежнем расходе", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
    if (toReserveMinutes != null) {
        DepartureRow("До 15 %", reserveLabel(toReserveMinutes),
            if (toReserveMinutes < 60) Palette.Warn else Palette.Geo)
    }
    for ((hours, percent) in outlook) {
        DepartureRow("Через $hours ч", if (percent < 5) "Меньше 5 %" else "≈ $percent %", when {
            percent < 5 -> Palette.Bad
            percent < 15 -> Palette.Warn
            else -> Palette.Battery
        })
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Palette.Outline)
}

@Composable
private fun DepartureRow(label: String, value: String, tint: Color = Palette.Text) {
    val modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}
    if (LocalDensity.current.fontScale > 1.25f) {
        Column(modifier) {
            Text(label, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
            Text(value, color = tint, style = MaterialTheme.typography.titleMedium)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, Modifier.weight(.42f), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            Text(value, Modifier.weight(.58f), color = tint, style = MaterialTheme.typography.bodyMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

@Composable
private fun DepartureAction(page: SettingsPage, value: String, open: (SettingsPage) -> Unit) {
    Row(Modifier.fillMaxWidth().quietClick { open(page) }.heightIn(min = 64.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(page.icon, null, Modifier.size(20.dp), tint = Palette.Geo)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(page.title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            Text(value, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
    }
}
