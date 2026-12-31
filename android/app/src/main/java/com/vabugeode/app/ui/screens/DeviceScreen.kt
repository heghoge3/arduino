package com.vabugeode.app.ui.screens

import android.net.Uri
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.model.DeviceInfo
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.GpsState
import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.model.SelfCheck
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.KeyValue
import com.vabugeode.app.ui.components.Meter
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.data.Source
import com.vabugeode.app.data.TransferStage
import com.vabugeode.app.ui.components.PermissionWarning
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SnrBars
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette

/** Отчёт о работе устройства: самопроверка, питание, GPS, SD (ТЗ, раздел 13). */
@Composable
internal fun DeviceScreen(vm: AppViewModel, contentPadding: PaddingValues, issues: List<GadgetIssue>, onHikes: () -> Unit) {
    val info by vm.repo.info.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val confirmed by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val live = link == LinkState.CONNECTED && fresh
    val st = status?.takeIf { live }
    val i = info?.takeIf { live && confirmed }?.withCardStatus(st?.sdOk)
    val pages = rememberSaveableStateHolder()
    var page by rememberSaveable { mutableStateOf(DevicePage.OVERVIEW) }
    BackHandler(enabled = page != DevicePage.OVERVIEW) {
        page = if (page == DevicePage.LOG) DevicePage.DIAGNOSTICS else DevicePage.OVERVIEW
    }
    when (page) {
        DevicePage.LOG -> {
            LogScreen(vm, contentPadding) { page = DevicePage.DIAGNOSTICS }
            return
        }
        DevicePage.DIAGNOSTICS -> {
            pages.SaveableStateProvider("diagnostics") {
                DeviceDiagnostics(vm, contentPadding, i, st, onBack = { page = DevicePage.OVERVIEW }, onLog = { page = DevicePage.LOG })
            }
            return
        }
        DevicePage.OVERVIEW -> Unit
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        if (issues.isNotEmpty()) GadgetIssuesPanel(issues)
        val source by vm.link.source.collectAsStateWithLifecycle()
        com.vabugeode.app.ui.lab.LabDevice(st, vm)
        LinkPanel(vm, showIndicators = true)
        if (link == LinkState.CONNECTED) TransferPanel(vm)
        if (source == Source.GADGET) PermissionWarning()
        val archive by vm.repo.archiveProgress.collectAsStateWithLifecycle()
        val cardReady = st?.sdOk == true && issues.none { it.key == "sd" }
        val showResult = !archive.complete || cardReady
        val lowSpace = cardReady && archive.lowSpace > 0
        if (link == LinkState.CONNECTED && (archive.active || lowSpace || showResult && archive.message.isNotBlank())) {
            Panel(fill = Palette.Surface) {
                if (archive.active) SectionLabel("Синхронизация походов")
                if (showResult && archive.message.isNotBlank() && (!archive.active || archive.message != "Синхронизация походов")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (archive.complete) Icon(Icons.Filled.CheckCircle, null, tint = Palette.Good, modifier = Modifier.size(18.dp))
                        Text(if (archive.complete) "Походы синхронизированы" else archive.message,
                            style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                    }
                }
                if (archive.active && archive.total > 0) {
                    Text("Сохранено ${archive.completed} из ${archive.total}", color = Palette.TextDim)
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { (archive.completed.toFloat() / archive.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        color = Palette.Geo,
                    )
                }
                if (lowSpace) {
                    val critical = archive.lowSpace >= 2
                    Text(if (critical) "На карте меньше 100 МБ" else "На карте осталось не больше 200 МБ",
                        color = if (critical) Palette.Bad else Palette.Warn)
                    Text("Перед очисткой SD проверьте копии походов на этом телефоне.", color = Palette.TextDim)
                    TextButton(onClick = onHikes) { Text("Проверить походы") }
                }
            }
        }
        if (st != null) DeviceSummary(st, i)
        val attention = i?.checks.orEmpty().needingAttention()
        if (attention.isNotEmpty() && issues.isEmpty()) {
            Panel(fill = Palette.Surface) {
                SectionLabel(if (attention.size == 1) "Самопроверка" else "Самопроверка · замечаний ${attention.size}")
                CheckRow(attention.first(), showAddress = false)
            }
        }
        OutlinedButton(
            onClick = { page = DevicePage.DIAGNOSTICS },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
        ) { Text("Диагностика →") }
        if (source == Source.GADGET) WherePanel(vm)
        Spacer(Modifier.height(8.dp))
    }
}

/** Статус и данные самопроверки относятся только к текущему подключению. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceSummary(st: DeviceStatus, info: DeviceInfo?) {
    val pw = st.power
    val batteryColor = when {
        !pw.batteryKnown -> Palette.TextDim
        pw.percent < 20 -> Palette.Bad
        else -> Palette.Battery
    }
    Panel(fill = Palette.Surface) {
        SectionLabel("Питание")
        Spacer(Modifier.height(4.dp))
        val numberSize = with(LocalDensity.current) { 46.dp.toSp() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (pw.batteryKnown) "${pw.percent}%" else "—",
                fontFamily = Fonts.Pixel, fontSize = numberSize, lineHeight = numberSize, color = batteryColor,
            )
            Text(Fmt.batteryRunTime(pw), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        }
        if (pw.batteryKnown) Meter(pw.percent / 100f, batteryColor, segments = 12)
        Spacer(Modifier.height(8.dp))
        if (pw.batteryKnown) pw.load?.averageMa?.let { KeyValue("Средний ток", "${Fmt.num(it)} мА") }
        KeyValue("Режим", st.mode.title)
        if (info != null) {
            if (st.sdOk == true && info.sdTotalMb > 0 && info.sdFreeMb in 0..info.sdTotalMb) {
                val free = if (info.sdFreeMb < 1024) "${info.sdFreeMb} МБ" else "${Fmt.num(info.sdFreeMb / 1024.0)} ГБ"
                KeyValue("Свободно на SD", free)
            }
            KeyValue("Прошивка", info.firmware)
            if (st.sdOk != false && info.checks.isNotEmpty() && info.checks.all { it.level == CheckLevel.OK }) {
                KeyValue("Самопроверка", "Пройдена", Palette.Good)
            }
        }
    }
}

private fun List<SelfCheck>.needingAttention() =
    filter { it.level == CheckLevel.WARN || it.level == CheckLevel.ERROR }.sortedBy { it.level != CheckLevel.ERROR }

@Composable
private fun DeviceChecks(i: DeviceInfo) {
    val attention = i.checks.needingAttention()
    val normal = i.checks.filter { it.level == CheckLevel.OK }
    val deferred = i.checks.filter { it.level == CheckLevel.DEFERRED }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Panel {
        when {
            i.checks.isEmpty() -> Text("Нет отчёта самопроверки", color = Palette.TextDim)
            attention.isEmpty() && deferred.isEmpty() -> Text("Самопроверка пройдена", color = Palette.Good)
            attention.isNotEmpty() -> {
                SectionLabel("Что требует внимания")
                attention.forEach { CheckRow(it) }
            }
        }
        deferred.forEach { CheckRow(it) }
        if (normal.isNotEmpty()) {
            PanelDisclosure(if (expanded) "Свернуть датчики" else "Все датчики · ${i.checks.size}",
                expanded, { expanded = !expanded })
            if (expanded) normal.forEach {
                HorizontalDivider(color = Palette.Outline)
                CheckRow(it)
            }
        }
    }
}

@Composable
private fun DeviceDetails(i: DeviceInfo, st: DeviceStatus) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(title = "Об устройстве") {
            KeyValue("Контроллер", i.chipModel)
            KeyValue("Прошивка", i.firmware)
            KeyValue("Работает", Fmt.duration(i.uptimeSec * 1000))
            KeyValue("Режим", st.mode.title)
            KeyValue("Спутниковые системы", i.gnssSystems)
        }

        val pw = st.power
        Panel {
            SectionLabel("Питание · INA219")
            Spacer(Modifier.height(6.dp))
            if (pw.batteryKnown) {
                KeyValue("Напряжение", "${Fmt.num(pw.voltage, 2)} В")
                KeyValue("Ток сейчас", "${Fmt.num(pw.currentMa, 0)} мА")
                pw.load?.let { load ->
                    fun current(ma: Double?) = ma?.let { "${Fmt.num(it)} мА" } ?: "Мало данных"
                    KeyValue("Средний ток", current(load.averageMa))
                    KeyValue("В пути", current(load.movingMa))
                    KeyValue("На стоянке", current(load.restingMa))
                    KeyValue("С Bluetooth", current(load.bluetoothMa))
                    KeyValue("Сон с включения", if (load.sleepSeconds < 60) "${load.sleepSeconds} с"
                        else Fmt.duration(load.sleepSeconds * 1000))
                }
                KeyValue("Потребление", "${Fmt.num(pw.usedMah, 0)} мА·ч")
            } else {
                Text("Нет замера батареи", color = Palette.TextDim)
            }
            Text(
                "Датчик показывает расход прибора даже при зарядке." +
                    if (pw.load != null) " Bluetooth учитывается и в пути, и на стоянке." else "",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        }

        SatelliteReadings(st.gps)

        Panel {
            SectionLabel("Карта SD")
            Spacer(Modifier.height(10.dp))
            if (st.sdOk == null) {
                Text("Состояние карты пока неизвестно", color = Palette.TextDim)
            } else if (st.sdOk == false) {
                Text("Карта недоступна", color = Palette.Bad)
            } else if (i.sdTotalMb > 0 && i.sdFreeMb in 0..i.sdTotalMb) {
                Meter(1f - i.sdFreeMb.toFloat() / i.sdTotalMb, Palette.Humidity)
                KeyValue("Свободно", "${i.sdFreeMb} из ${i.sdTotalMb} МБ")
                KeyValue("Папка треков", "/tracks", Palette.TextDim)
            } else {
                Text("Объём карты неизвестен", color = Palette.TextDim)
            }
        }
    }
}

/** GGA and the full GSV cycle arrive independently. Never infer a
 * denominator from a truncated signal chart or an older cycle. */
internal fun GpsState.solutionCount(): String = if (satsInView > 0 && satsInView >= satsUsed)
    "$satsUsed из $satsInView" else satsUsed.toString()

@Composable
internal fun SatelliteReadings(gps: GpsState) {
    Panel {
        SectionLabel("Спутники")
        Spacer(Modifier.height(6.dp))
        when {
            gps.fix == GpsFix.OFF -> Text("GPS выключен", color = Palette.TextDim)
            gps.satsUsed > 0 -> KeyValue("В решении", gps.solutionCount(), Palette.Geo)
            gps.satsInView > 0 -> KeyValue("Видно", gps.satsInView.toString(), Palette.Geo)
            else -> Text("Поиск спутников", color = Palette.TextDim)
        }
        if (gps.fix != GpsFix.OFF && gps.satellites.isNotEmpty()) {
            SnrBars(gps.satellites, Modifier.fillMaxWidth(), showLabels = true)
            Spacer(Modifier.height(6.dp))
            Text(
                "Похожий сигнал у пяти и более спутников может указывать на подмену GPS.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        }
    }
}

@Composable
private fun GadgetIssuesPanel(issues: List<GadgetIssue>) {
    val main = issues.first()
    Panel(accent = main.color, title = if (main.critical) "Критическая проблема" else "Требует внимания", fill = Palette.Surface) {
        issues.forEachIndexed { index, issue ->
            if (index > 0) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = Palette.Outline)
                Spacer(Modifier.height(8.dp))
            }
            Text(issue.title, style = MaterialTheme.typography.titleMedium, color = issue.color)
            Spacer(Modifier.height(4.dp))
            Text(issue.guidance, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        }
    }
}

@Composable
private fun TransferPanel(vm: AppViewModel) {
    val progress by vm.repo.transfer.collectAsStateWithLifecycle()
    val current = progress ?: return
    val archive by vm.repo.archiveProgress.collectAsStateWithLifecycle()
    if (archive.active && current.stage == TransferStage.LOG) return
    Panel(fill = Palette.Surface) {
        val label = when (current.stage) {
            TransferStage.TRACK -> "Получаем трек" to "Получено точек"
            TransferStage.MARKS -> "Получаем метки" to "Получено меток"
            TransferStage.LOG -> "Журнал прибора" to "Получено записей"
        }
        SectionLabel(label.first)
        KeyValue(label.second, current.received.toString())
        if (current.stage == TransferStage.LOG) {
            Text("Диагностика загружается в фоне.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private enum class DevicePage { OVERVIEW, DIAGNOSTICS, LOG }

@Composable
private fun DeviceDiagnostics(
    vm: AppViewModel,
    contentPadding: PaddingValues,
    info: DeviceInfo?,
    status: DeviceStatus?,
    onBack: () -> Unit,
    onLog: () -> Unit,
) {
    val stats by vm.repo.stats.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к устройству", tint = Palette.TextDim)
            }
            Text("Диагностика", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        }
        if (info == null || status == null) {
            Text("Для самопроверки нужны свежие данные прибора.", color = Palette.TextDim)
        } else {
            DeviceChecks(info)
        }
        LogEntryPanel(vm, onLog)
        if (info != null && status != null) DeviceDetails(info, status)
        TransferPanel(vm)
        Panel(title = "Обмен с устройством") {
            Text("Счётчик включает текущие показания и растёт, пока есть связь.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            KeyValue("Принято пакетов", "${stats.packetsIn} | ${Fmt.num(stats.bytesIn / 1024.0)} КБ")
            KeyValue("Отправлено команд", "${stats.packetsOut}")
            KeyValue("Потеряно STATUS", "${stats.lostStatus}", if (stats.lostStatus > 0) Palette.Warn else Palette.Text)
            KeyValue("Ошибок разбора", "${stats.errors}", if (stats.errors > 0) Palette.Bad else Palette.Text)
        }
        var expanded by rememberSaveable { mutableStateOf(false) }
        PanelDisclosure(if (expanded) "Скрыть журнал обмена" else "Показать журнал обмена",
            expanded, { expanded = !expanded })
        if (expanded) ExchangeLog(vm)
    }
}

/** Журнал обмена: что ушло на устройство и что пришло, в байтах. */
@Composable
private fun ExchangeLog(vm: AppViewModel) {
    val log by vm.repo.log.collectAsStateWithLifecycle()
    Panel {
        SectionLabel("Протокол v${Proto.VERSION}")
        Spacer(Modifier.height(4.dp))
        Text(
            "→ команда на устройство, ← ответ. STATUS показан каждый десятый, POINT — не показан.",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
        )
        Spacer(Modifier.height(6.dp))
        if (log.isEmpty()) Text("Пока пусто", color = Palette.TextDim)
        log.takeLast(25).asReversed().forEach { e ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Row {
                    Text(
                        (if (e.outgoing) "→ " else "← ") + e.name,
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                        color = when {
                            e.error -> Palette.Bad
                            e.outgoing -> Palette.Geo
                            else -> Palette.Humidity
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text("${e.size} Б | ${Fmt.timeSec(e.timeMs)}", fontSize = 11.sp, color = Palette.TextFaint)
                }
                Text(e.hex, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Palette.TextDim, maxLines = 2)
            }
        }
    }
}

@Composable
private fun CheckRow(c: SelfCheck, showAddress: Boolean = true) {
    val (icon, color) = when (c.level) {
        CheckLevel.OK -> Icons.Filled.CheckCircle to Palette.Good
        CheckLevel.WARN -> Icons.Filled.Warning to Palette.Warn
        CheckLevel.ERROR -> Icons.Filled.Error to Palette.Bad
        CheckLevel.DEFERRED -> Icons.Filled.Info to Palette.TextDim
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.name, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
            Text(c.detail, style = MaterialTheme.typography.labelMedium, color = if (c.level == CheckLevel.OK) Palette.TextDim else color)
        }
        if (showAddress && c.address != null) {
            Text(c.address, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.TextFaint)
        }
    }
}

/** «Где гаджет»: время последнего маячка и где в этот момент был телефон (радиус приёма ~10–30 м). */
@Composable
private fun WherePanel(vm: AppViewModel) {
    val row by vm.where.collectAsStateWithLifecycle()
    val r = row ?: return
    BeaconPanel(r)
}

@Composable
internal fun BeaconPanel(r: com.vabugeode.app.store.GadgetRow, now: () -> Long = System::currentTimeMillis) {
    if (r.beaconMs <= 0) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val beacon = r.beacon?.let { com.vabugeode.app.protocol.Codec.decodeBeacon(it) }
    Panel {
        SectionLabel("Телефон при последнем приёме")
        var age by remember(r.device, r.beaconMs) {
            mutableLongStateOf(now() - r.beaconMs)
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, r.device, r.beaconMs, now) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    // Align the label to the reception time, including on resume.
                    age = now() - r.beaconMs
                    delay(60_000L - Math.floorMod(age, 60_000L))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        KeyValue("Последний маячок", Fmt.dateTime(r.beaconMs))
        if (age >= 60_000) Text("${Fmt.duration(age)} назад", color = Palette.TextDim)
        beacon?.let { BeaconReadings(it) }
        val lat = r.phoneLat
        val lon = r.phoneLon
        if (lat != null && lon != null) {
            val label = Uri.encode("Телефон при последнем приёме")
            Text("Позиция телефона", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Text("${Fmt.coord(lat, lon)}${r.phoneAcc?.let { " ±$it м" } ?: ""}", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                },
                shape = RoundedCornerShape(6.dp),
            ) { Text("Где был телефон") }
            Text(
                "Координаты относятся к телефону в момент приёма сигнала.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        } else {
            Text("Позиция телефона не записана.", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
        }
    }
}
