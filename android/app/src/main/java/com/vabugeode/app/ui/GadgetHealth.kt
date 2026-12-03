package com.vabugeode.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.SelfCheck
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay

internal data class GadgetIssue(
    val key: String,
    val title: String,
    val guidance: String,
    val critical: Boolean = false,
    val recordingUncertain: Boolean = false,
) {
    val color get() = if (critical) Palette.Bad else Palette.Warn
}

internal fun gadgetIssues(status: DeviceStatus, checks: List<SelfCheck>): List<GadgetIssue> = buildList {
    val sd = checks.firstOrNull { it.id == 6 }
    if (status.sdOk == false || status.alerts and Proto.AL_SD_ERROR != 0 ||
        status.sdOk == null && sd?.level == CheckLevel.ERROR
    ) {
        add(GadgetIssue("sd", "SD недоступна", "Проверьте карту памяти. Сохранение записи не подтверждается.", critical = true, recordingUncertain = true))
    } else if (sd?.code == 10) {
        add(GadgetIssue("sd-space", "Мало места на SD", "Освободите место после сохранения похода."))
    }

    val power = status.power
    when {
        status.mode == PowerMode.CRITICAL || status.alerts and Proto.AL_CRIT_BATT != 0 ||
            power.batteryKnown && !power.charging && power.percent < 5 -> {
            val remaining = if (power.batteryKnown) "Осталось ${power.percent} %." else "Прибор скоро отключится."
            add(GadgetIssue("battery-critical", "Критический заряд", "$remaining Подключите питание.", critical = true))
        }
        power.batteryKnown && !power.charging &&
            (status.lowBattery || status.alerts and Proto.AL_LOW_BATT != 0 || power.percent < 15) ->
            add(GadgetIssue("battery-low", "Низкий заряд", "Осталось ${power.percent} %. Подготовьте внешний аккумулятор."))
    }

    val gps = status.gps
    val failedGps = gps.fix == GpsFix.SEARCHING && checks.any { it.id == 7 && it.level == CheckLevel.ERROR && it.code == 4 }
    checks.filter { it.id in listOf(1, 2, 3, 4, 5, 9) && it.level == CheckLevel.ERROR && it.code in 1..2 }
        .forEach { check ->
            val title = if (check.code == 2) "${check.name} не распознан" else "${check.name} не отвечает"
            add(GadgetIssue("module-${check.id}", title, "Проверьте питание и подключение модуля.", critical = true))
        }
    when {
        failedGps -> add(GadgetIssue("gps-module", "GPS-модуль не отвечает", "Проверьте питание и подключение GPS.", critical = true))
        gps.fix != GpsFix.OFF && (gps.spoof || status.alerts and Proto.AL_SPOOF != 0) ->
            add(GadgetIssue("gps-spoof", "Координаты GPS под сомнением", "Проверьте своё положение на карте телефона."))
        status.recording && status.mode == PowerMode.MOVING && gps.fix == GpsFix.SEARCHING ->
            add(GadgetIssue("gps-search", "GPS ищет спутники", "На открытом месте прибор быстрее найдёт позицию."))
    }
    if (status.timeSynced != true && checks.any { it.id == 9 && it.code == 11 }) {
        add(GadgetIssue("clock", "Часы требуют сверки", "Дождитесь синхронизации времени с телефоном или GPS."))
    }
}.sortedByDescending { it.critical }

@Composable
internal fun rememberGadgetIssues(repo: ProtocolDeviceRepository): List<GadgetIssue> {
    val status by repo.status.collectAsStateWithLifecycle()
    val info by repo.info.collectAsStateWithLifecycle()
    val link by repo.link.collectAsStateWithLifecycle()
    val fresh by repo.statusFresh.collectAsStateWithLifecycle()
    val confirmed by repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val issues = status?.takeIf { fresh && link == LinkState.CONNECTED }
        ?.let { gadgetIssues(it, if (confirmed) info?.checks.orEmpty() else emptyList()) }.orEmpty()

    val warningKeys = issues.filterNot { it.critical }.map { it.key }.toSet()
    val deviceKey = repo.currentTransport.key
    var visibleWarnings by remember(deviceKey) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(deviceKey, warningKeys) {
        visibleWarnings = visibleWarnings intersect warningKeys
        if (visibleWarnings != warningKeys) {
            delay(12_000L)
            visibleWarnings = warningKeys
        }
    }
    return issues.filter { it.critical || it.key in visibleWarnings }
}
