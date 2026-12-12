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
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.R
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
import com.vabugeode.app.data.Source
import com.vabugeode.app.ui.components.PermissionWarning
import com.vabugeode.app.ui.components.Pill
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.SnrBars
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette

/** Отчёт о работе устройства: самопроверка, питание, GPS, SD (ТЗ, раздел 13). */
@Composable
internal fun DeviceScreen(vm: AppViewModel, contentPadding: PaddingValues, issues: List<GadgetIssue>) {
    val info by vm.repo.info.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val i = info
    val st = status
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
            DeviceDiagnostics(vm, contentPadding, onBack = { page = DevicePage.OVERVIEW }, onLog = { page = DevicePage.LOG })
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
        if (source == Source.GADGET) PermissionWarning()
        LinkPanel(vm, showIndicators = true)
        TextButton(onClick = { page = DevicePage.DIAGNOSTICS }) { Text("Диагностика →") }
        WherePanel(vm)
        if (i == null || st == null) return@Column
        Panel(title = "Об устройстве") {
            KeyValue("Контроллер", i.chipModel)
            KeyValue("Прошивка", i.firmware)
            KeyValue("Работает", Fmt.duration(i.uptimeSec * 1000))
            KeyValue("Режим", st.mode.title)
            KeyValue("Спутниковые системы", i.gnssSystems)
        }

        val errors = i.checks.count { it.level == CheckLevel.ERROR }
        val warns = i.checks.count { it.level == CheckLevel.WARN }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Самопроверка", Modifier.weight(1f))
                when {
                    errors > 0 -> Pill("ошибок: $errors", Palette.Bad)
                    warns > 0 -> Pill("внимание: $warns", Palette.Warn)
                    else -> Pill("всё в порядке", Palette.Good)
                }
            }
            Spacer(Modifier.height(6.dp))
            i.checks.forEachIndexed { idx, c ->
                if (idx > 0) HorizontalDivider(color = Palette.Outline)
                CheckRow(c)
            }
        }

        val pw = st.power
        Panel {
            SectionLabel("Питание | INA219")
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (pw.batteryKnown) "${pw.percent}%" else "—",
                    fontFamily = Fonts.Pixel, fontSize = 52.sp, lineHeight = 48.sp, color = Palette.Battery,
                )
                Text(Fmt.batteryRunTime(pw), color = Palette.TextDim)
            }
            Spacer(Modifier.height(8.dp))
            if (pw.batteryKnown) Meter(pw.percent / 100f, if (pw.percent < 20) Palette.Bad else Palette.Battery)
            Spacer(Modifier.height(8.dp))
            KeyValue("Напряжение", "${Fmt.num(pw.voltage, 2)} В")
            KeyValue("Ток сейчас", "${Fmt.num(pw.currentMa, 0)} мА")
            KeyValue("Израсходовано", "${Fmt.num(pw.usedMah, 0)} мА·ч")
            Text(
                "Время приблизительное: холод и работа GPS меняют расход.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            )
        }

        Panel {
            SectionLabel("Спутники | ${st.gps.satsUsed} в решении из ${st.gps.satsInView}")
            Spacer(Modifier.height(10.dp))
            if (st.gps.satellites.isEmpty()) {
                Text("GPS выключен или спутников не видно", color = Palette.TextDim)
            } else {
                SnrBars(st.gps.satellites, Modifier.fillMaxWidth().height(90.dp), showLabels = true)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Подозрительно, если у 5+ спутников почти одинаковый сигнал — так бывает при подмене.",
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
                )
            }
        }

        Panel {
            SectionLabel("Карта SD")
            Spacer(Modifier.height(10.dp))
            val used = 1f - i.sdFreeMb.toFloat() / i.sdTotalMb
            Meter(used, Palette.Humidity)
            Spacer(Modifier.height(8.dp))
            KeyValue("Свободно", "${Fmt.num(i.sdFreeMb / 1024.0)} из ${Fmt.num(i.sdTotalMb / 1024.0)} ГБ")
            KeyValue("Текущий файл", "/tracks/…csv", Palette.TextDim)
        }
        Spacer(Modifier.height(8.dp))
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

private enum class DevicePage { OVERVIEW, DIAGNOSTICS, LOG }

@Composable
private fun DeviceDiagnostics(vm: AppViewModel, contentPadding: PaddingValues, onBack: () -> Unit, onLog: () -> Unit) {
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
        LogEntryPanel(vm, onLog)
        Panel(title = "Обмен с устройством") {
            KeyValue("Принято пакетов", "${stats.packetsIn} | ${Fmt.num(stats.bytesIn / 1024.0)} КБ")
            KeyValue("Отправлено команд", "${stats.packetsOut}")
            KeyValue("Потеряно STATUS", "${stats.lostStatus}", if (stats.lostStatus > 0) Palette.Warn else Palette.Text)
            KeyValue("Ошибок разбора", "${stats.errors}", if (stats.errors > 0) Palette.Bad else Palette.Text)
        }
        ExchangeLog(vm)
    }
}

/** Журнал обмена: что ушло на устройство и что пришло, в байтах. */
@Composable
private fun ExchangeLog(vm: AppViewModel) {
    val log by vm.repo.log.collectAsStateWithLifecycle()
    Panel {
        SectionLabel("Журнал обмена | протокол v${Proto.VERSION}")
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
private fun CheckRow(c: SelfCheck) {
    val (icon, color) = when (c.level) {
        CheckLevel.OK -> Icons.Filled.CheckCircle to Palette.Good
        CheckLevel.WARN -> Icons.Filled.Warning to Palette.Warn
        CheckLevel.ERROR -> Icons.Filled.Error to Palette.Bad
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.name, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
            Text(c.detail, style = MaterialTheme.typography.labelMedium, color = if (c.level == CheckLevel.OK) Palette.TextDim else color)
        }
        if (c.address != null) {
            Text(c.address, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.TextFaint)
        }
    }
}

/** «Где гаджет»: время последнего маячка и где в этот момент был телефон (радиус приёма ~10–30 м). */
@Composable
private fun WherePanel(vm: AppViewModel) {
    val row by vm.where.collectAsStateWithLifecycle()
    val r = row ?: return
    if (r.beaconMs <= 0) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val beacon = r.beacon?.let { com.vabugeode.app.protocol.Codec.decodeBeacon(it) }
    Panel {
        SectionLabel("Где устройство")
        Spacer(Modifier.height(6.dp))
        KeyValue("Последний маячок", "${Fmt.time(r.beaconMs)} | ${Fmt.duration(System.currentTimeMillis() - r.beaconMs)} назад")
        beacon?.let { BeaconReadings(it) }
        val lat = r.phoneLat
        val lon = r.phoneLon
        if (lat != null && lon != null) {
            val label = Uri.encode(stringResource(R.string.app_name))
            KeyValue("Телефон был здесь", "${Fmt.coord(lat, lon)}${r.phoneAcc?.let { " ±$it м" } ?: ""}")
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
            ) { Text("Показать на карте") }
        } else {
            Text("Позиция телефона неизвестна (нет разрешения на геолокацию)", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
        }
        Text(
            "Маячок слышно в радиусе ~10–30 м — устройство было рядом с этой точкой.",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
        )
    }
}
