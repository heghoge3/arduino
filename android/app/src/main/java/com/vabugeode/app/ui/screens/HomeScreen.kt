package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.altitudeFromStart
import com.vabugeode.app.data.hikeStartPressure
import com.vabugeode.app.data.movingPace
import com.vabugeode.app.data.stoppedDurationMs
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleButton
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.gadgetDisplayName
import com.vabugeode.app.ui.theme.Palette

@Composable
fun HomeScreen(
    vm: AppViewModel,
    contentPadding: PaddingValues,
) {
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val track by vm.repo.track.collectAsStateWithLifecycle()
    val sun by vm.sun.collectAsStateWithLifecycle()
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val firmwareConfirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val pending by vm.repo.lifecyclePending.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val scanner by vm.link.scanner.collectAsStateWithLifecycle()
    val scanError by scanner.error.collectAsStateWithLifecycle()
    val lifecycle by vm.repo.lifecycle.collectAsStateWithLifecycle()
    val pdrSettings by vm.pdrSettings.collectAsStateWithLifecycle()
    val startPressure = remember(track, start) { hikeStartPressure(track, start) }
    val live = fresh && link == LinkState.CONNECTED
    val st = status

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        if (!live) {
            ReadingsNotice(link, st.timeUtcMs, canConnect = selectedId != null) {
                if (link == LinkState.DISCONNECTED) vm.link.connectNow()
                else vm.repo.refreshReadings()
            }
        }
        if (live || pending || busy || firmwareConfirmed && link == LinkState.CONNECTED) {
            HikeControls(vm.repo, onHome = true)
        }
        HomeReadouts(st, track, sun)
        HomeStatus(st, live, paused)
        WeatherPanel(vm)
        SensorReadouts(st, startPressure)
        if (live && firmwareConfirmed && !vm.repo.supportsGpsPolicy2()) {
            Text(
                "Для новой фильтрации GPS нужна прошивка 0.1.25 или новее.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SensorReadouts(status: DeviceStatus, startPressure: Double?) {
    val env = status.env
    val gps = status.gps
    val pressure = Fmt.num(env.pressureHpa, 0)
    val trend = env.pressureTrend3h
    val humidity = Fmt.num(env.humidity, 0)
    val altitude = env.relativeAltitudeM ?: altitudeFromStart(env.pressureHpa, startPressure)
    val gpsAltitude = gps.altGps?.takeIf { it.isFinite() && !gps.spoof && !gps.uncertain }
    val speed = if (status.mode == PowerMode.MOVING) gps.speedKmh else 0.0
    Panel(title = "Датчики") {
        KeyValue("Давление", if (env.pressureHpa.isFinite()) "$pressure гПа" else "—")
        if (env.pressureHpa.isFinite() && trend.isFinite()) KeyValue("За 3 ч", "${Fmt.signed(trend)} гПа")
        KeyValue("Влажность", if (env.humidity.isFinite()) "$humidity %" else "—")
        KeyValue("Высота", if (altitude.isFinite()) "${Fmt.signed(altitude, 0)} м от старта" else "—")
        if (gpsAltitude != null) KeyValue("Высота по GPS", "≈${Fmt.num(gpsAltitude, 0)} м над морем")
        KeyValue("Скорость", if (speed.isFinite()) "${Fmt.num(speed)} км/ч" else "—")
        if (status.positionSource == PositionSource.GPS && gps.speedKmh >= 1) {
            KeyValue("Курс GPS", "${Fmt.compass(gps.courseDeg)} · ${gps.courseDeg.toInt()}°")
        }
    }
}

private fun paceDistance(meters: Double): String = when {
    meters >= 3000 -> "3 км"
    meters >= 2950 -> "${Fmt.num(minOf(meters / 1000, 2.99), 2)} км"
    meters >= 1000 -> "${Fmt.num(meters / 1000)} км"
    else -> "${Fmt.num(meters, 0)} м"
}

@Composable
internal fun HomeConnectionStatus(
    link: LinkState,
    statusTimeMs: Long?,
    hasGadget: Boolean,
    hardware: Boolean,
    scanError: String?,
    onOpenGadget: (() -> Unit)? = null,
) {
    val title = when {
        !hasGadget -> "Гаджет не выбран"
        link == LinkState.CONNECTED -> "Ожидаем свежие показания"
        else -> "Нет связи"
    }
    val detail = when {
        !hasGadget -> "Выберите прибор на вкладке «Гаджет»."
        link == LinkState.CONNECTED -> null
        scanError != null -> scanError
        else -> "Переподключаемся…"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            SignalLamp(Palette.Geo, lit = link == LinkState.CONNECTING, pulsing = link == LinkState.CONNECTING)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            if (statusTimeMs != null) {
                Text("Последние данные · ${Fmt.dateTime(statusTimeMs)}", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            if (detail != null) {
                val tone = if (scanError != null && hasGadget) Palette.Warn else Palette.Geo
                Text(detail, style = MaterialTheme.typography.labelMedium, color = tone)
            }
            if (hardware && hasGadget && link != LinkState.CONNECTED && scanError == null) {
                Text(
                    "Для быстрого подключения нажмите любую кнопку на гаджете.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
                )
            }
        }
        if (hardware && (scanError != null || !hasGadget) && onOpenGadget != null && link != LinkState.CONNECTED) {
            TextButton(onClick = onOpenGadget) { Text("Гаджет →") }
        }
    }
}
