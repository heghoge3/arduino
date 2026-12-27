package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.Source
import com.vabugeode.app.data.navigationFix
import com.vabugeode.app.model.*
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.gadgetIssues
import com.vabugeode.app.ui.theme.Palette

internal data class Departure(
    val power: String, val sd: String, val gps: String, val recording: String,
    val issues: List<GadgetIssue>,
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
    return Departure(power, sd, gps, if (status.recording) "Идёт запись" else "Запись не идёт", issues)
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
        Panel {
            Text("Нет свежих показаний", Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            Text(if (demo) "Дождитесь данных эмулятора." else "Проверьте подключение и дождитесь ответа прибора.",
                color = Palette.TextDim)
            if (!demo) DepartureAction(SettingsPage.CONNECTION, open)
        }
    } else {
        Panel(fill = Palette.Surface) {
            DepartureRow("Аккумулятор", state.power)
            DepartureRow("Карта памяти", state.sd)
            DepartureRow("GPS", state.gps)
            DepartureRow("Поход", state.recording)
            for (issue in state.issues.sortedByDescending { it.critical }) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Palette.Outline)
                Text(issue.title, color = issue.color, style = MaterialTheme.typography.titleMedium)
                Text(issue.guidance, color = Palette.Text)
            }
        }
    }
    SectionLabel("На телефоне")
    Panel(fill = Palette.Surface) {
        Text(phone.maps, color = Palette.Text)
        Text("До выхода проверьте, что карта покрывает весь маршрут.", Modifier.padding(top = 5.dp), color = Palette.TextDim,
            style = MaterialTheme.typography.bodyMedium)
        DepartureAction(SettingsPage.MAPS, open)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Palette.Outline)
        Text(phone.copies, color = Palette.Text)
        DepartureAction(SettingsPage.BACKUPS, open)
    }
}

@Composable
private fun DepartureRow(label: String, value: String) {
    Column(Modifier.padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) {
        Text(label, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
        Text(value, color = Palette.Text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun DepartureAction(page: SettingsPage, open: (SettingsPage) -> Unit) {
    OutlinedButton(onClick = { open(page) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
        Text(page.title)
    }
}
