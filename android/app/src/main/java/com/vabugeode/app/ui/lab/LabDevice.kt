package com.vabugeode.app.ui.lab

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.Satellite
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.Palette

private val deviceModes = mapOf(LabFeature.DEVICE_CHECK to "Готовность", LabFeature.DEVICE_SIGNAL to "Спутники",
    LabFeature.DEVICE_POWER to "Питание")

@Composable
internal fun LabDevice(st: DeviceStatus?, vm: AppViewModel) {
    val lab = LocalLab.current ?: return
    val choices = deviceModes.keys.filter { it in lab.enabled }
    val request = LocalLabRequest.current
    var choice by remember(request) { mutableStateOf(request?.feature) }
    val mode = choice?.takeIf { it in choices } ?: choices.firstOrNull()
    if (mode != null) Panel(Modifier.testTag("device-" + mode.name), fill = Palette.Surface) {
        LabModeRow(deviceModes, choices, mode) { choice = it }
        Spacer(Modifier.height(9.dp))
        when {
            mode == LabFeature.DEVICE_POWER -> {
                val track by vm.repo.track.collectAsStateWithLifecycle()
                PowerLog(track)
            }
            st == null -> SmallNote("Ждём свежие данные прибора")
            mode == LabFeature.DEVICE_SIGNAL -> SignalList(st.gps.satellites)
            else -> ReadyGrid(st)
        }
    }
    if (LabFeature.CAMP_CLOCK in lab.enabled) TextButton(
        onClick = { lab.overlay = LabFeature.CAMP_CLOCK },
        Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(6.dp)),
    ) { Text("Ночлег  ·  красные часы", color = Palette.Temp) }
}

@Composable
private fun ReadyGrid(st: DeviceStatus) {
    val gps = st.gps
    val power = st.power
    val fixed = gps.fix in listOf(GpsFix.FIX_2D, GpsFix.FIX_3D)
    val known = power.batteryKnown && power.percent in 0..100
    val reliable = !gps.spoof && !gps.recovering
    val states = listOf(
        Triple("Запись", if (st.recording) "Идёт" else "Остановлена", st.recording),
        Triple("SD-карта", when (st.sdOk) { true -> "В норме"; false -> "Ошибка"; null -> "Нет статуса" }, st.sdOk),
        Triple("Позиция", when { !reliable -> "Нет доверия"; fixed -> gps.fix.title + " · " + gps.satsUsed
            else -> gps.fix.title }, fixed && reliable),
        Triple("Аккумулятор", if (known) "${power.percent} %" + if (power.charging) " ↑" else "" else "Нет замера",
            if (known) !st.lowBattery else null),
    )
    states.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pair.forEach { (name, value, ok) ->
                val color = when (ok) { true -> Palette.Good; false -> Palette.Warn; null -> Palette.TextDim }
                Column(Modifier.weight(1f).background(color.copy(alpha=.07f), RoundedCornerShape(5.dp)).padding(12.dp)) {
                    SmallNote(name)
                    Text(value, style = MaterialTheme.typography.titleMedium, color = color)
                }
            }
        }
    }
    SmallNote("Статус прибора в " + Fmt.timeSec(st.timeUtcMs))
}

@Composable
private fun SignalList(satellites: List<Satellite>) {
    if (satellites.isEmpty()) {
        SmallNote("Нет сведений по спутникам. На стоянке приёмник может быть выключен.")
        return
    }
    val systems = satellites.map { it.system }.distinct().sorted()
    var filter by remember { mutableStateOf<String?>(null) }
    val system = filter?.takeIf { it in systems }
    val shown = satellites.filter { system == null || it.system == system }.sortedByDescending { it.snr }
    var selected by remember(system) { mutableStateOf<Pair<String, Int>?>(null) }
    val current = shown.find { it.system to it.prn == selected } ?: shown.first()
    Text("В расчёте ${shown.count { it.used }} из ${shown.size}", color = Palette.Text,
        style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LabChip("Все", system == null, Palette.Temp) { filter = null }
        systems.forEach { name -> LabChip(name, system == name, Palette.Temp) { filter = name } }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.Bottom) {
        shown.forEach { sat ->
            val ink = if (sat.used) Palette.Geo else Palette.TextFaint
            Column(Modifier.width(44.dp).clickable(onClickLabel = "${sat.system} ${sat.prn}") { selected = sat.system to sat.prn }
                .background(if (sat == current) Palette.SurfaceHigh else Palette.Bg)
                .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(80.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.width(16.dp).height((sat.snr / 60f * 80).coerceIn(1f, 80f).dp)
                        .background(ink, RoundedCornerShape(2.dp)))
                }
                SmallNote(sat.system)
                SmallNote(sat.prn.toString(), ink)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    SmallNote("${current.system} ${current.prn}  ·  ${current.snr} дБ-Гц  ·  " +
        if (current.used) "в расчёте" else "вне расчёта", Palette.Text)
}

@Composable
private fun PowerLog(track: List<TrackPoint>) {
    var voltage by remember { mutableStateOf(false) }
    var lastHour by remember { mutableStateOf(true) }
    var touched by remember { mutableStateOf<Long?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LabChip("Ток", !voltage, Palette.Temp) { voltage = false }
        LabChip("Напряжение", voltage, Palette.Temp) { voltage = true }
        LabChip(if (lastHour) "За час" else "Весь поход", true) { lastHour = !lastHour; touched = null }
    }
    if (track.size < 2) { SmallNote("Ждём точки с показаниями питания"); return }
    val trace = remember(track, voltage, lastHour) {
        val data = if (!lastHour) track else track.takeLastWhile { track.last().tsUtcMs - it.tsUtcMs <= 3600000L }
        LabTrace(data) { pt -> if (pt.battV !in .5..6.0) Double.NaN else if (voltage) pt.battV else pt.battMa }
    }
    if (trace.size < 2 || trace.link.none { it }) { SmallNote("Нет непрерывной записи питания за период"); return }
    val cursor = touched?.let { trace.nearest(it) } ?: trace.size-1
    val digits = if (voltage) 2 else 1
    val unit = if (voltage) " В" else " мА"
    fun format(v: Double) = if (v.isFinite()) Fmt.num(v, digits) + unit else "—"
    val mean = remember(trace) { trace.mean(Window(0, trace.size-1)) }
    Text(format(trace.y[cursor]) + "  ·  " + Fmt.timeSec(trace.t(cursor)), Modifier.padding(vertical = 6.dp),
        style = MaterialTheme.typography.titleMedium, color = Palette.Temp)
    TraceLine(trace, Palette.Temp, cursor = cursor) { touched = trace.t(it) }
    if (mean != null) SmallNote("Среднее за " + Fmt.activityDuration(mean.ms) + "  ·  " + format(mean.value))
    SmallNote("Коснись графика для просмотра замера")
}
