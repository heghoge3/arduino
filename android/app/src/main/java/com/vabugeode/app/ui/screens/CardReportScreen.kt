package com.vabugeode.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.log.readCardInput
import com.vabugeode.app.log.BootChange
import com.vabugeode.app.log.BootCounters
import com.vabugeode.app.log.CardLog
import com.vabugeode.app.log.CardProbe
import com.vabugeode.app.log.CardPanel
import com.vabugeode.app.log.CardReport
import com.vabugeode.app.log.LoopDelay
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun CardReportScreen(
    uri: Uri?, padding: PaddingValues, choose: () -> Unit, close: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    // Retain the provider URI only for an unfinished read. Keep the
    // decoded numbers across recreation, never the raw log or its text.
    var pending by rememberSaveable { mutableStateOf(uri) }
    var report by rememberSaveable { mutableStateOf<CardReport?>(null) }
    var failure by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = close)
    LaunchedEffect(pending) {
        val source = pending ?: return@LaunchedEffect
        try {
            report = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                require(source.scheme == "content")
                readCardInput(resolver, source) { input ->
                    CardLog.read(input) { job.ensureActive() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: CardLog.Unknown) {
            failure = "Нужен файл all.bin, old.bin или дневной .log из папки logs."
        } catch (_: CardLog.TooLarge) {
            failure = "Файл больше 8 МБ. Выберите дневной журнал."
        } catch (_: Exception) {
            failure = "Не удалось прочитать файл. Проверьте доступ к копии журнала."
        }
        pending = null
    }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад в журнал", tint = Palette.TextDim)
            }
            Text("Журнал с карты", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            report?.let { CardSummary(it) }
            failure?.let { Text(it, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium) }
            if (report == null && failure == null) {
                CircularProgressIndicator(Modifier.size(24.dp), color = Palette.Geo)
            } else {
                ConsoleKey(Palette.Geo, choose, Modifier.fillMaxWidth().readingPanelSurface()) {
                    Text("Другой файл", color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun CardSummary(summary: CardReport) {
    val date = summary.lastUtc?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()) }
    Column(Modifier.fillMaxWidth().recessedDisplay().padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Последняя запись", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        if (date == null) {
            Text("Время неизвестно", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        } else {
            val day = date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT))
            val clock = date.format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT))
            val large = LocalDensity.current.fontScale > 1.15f
            if (large) {
                Text(day, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                Text(clock, fontFamily = Fonts.Pixel, fontSize = 30.sp, color = Palette.Geo)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(clock, fontFamily = Fonts.Pixel, fontSize = 32.sp, color = Palette.Geo)
                    Text(day, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                }
            }
        }
        if (!summary.clockTrusted && date != null)
            Text("Часы не проверены", color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
        HorizontalDivider(color = Palette.Outline)
        summary.recording?.let { Fact("Запись похода", if (it) "Включена" else "Выключена") }
        summary.voltageMv?.let { mv ->
            val volts = String.format(Locale.ROOT, "%.3f", mv / 1000.0).replace('.', ',')
            Fact("Батарея", listOfNotNull(summary.battery?.let { "$it%" }, "$volts В").joinToString(" · "))
        }
        when (summary.probe) {
            CardProbe.SKIPPED -> Fact("Карта SD", "Без опроса")
            CardProbe.MOUNT_FAILED -> Fact("Карта SD", "Нет доступа", true)
            CardProbe.READ_FAILED -> Fact("Карта SD", "Объём не прочитан", true)
            null -> Unit
        }
        // The SD failure counter covers only some operations. A zero value
        // does not contradict a separate mount or capacity error.
        summary.sdErrors?.takeIf { it > 0 || summary.probe == null }?.let {
            Fact("Ошибки SD", "$it", it > 0)
        }
        summary.wakes?.takeIf { it.total > 0 }?.let { wakes ->
            Fact("Выходы из сна", wakes.total.toString())
            val sources = listOfNotNull(
                "Таймер ${wakes.timer}".takeIf { wakes.timer > 0 },
                "Кнопки ${wakes.buttons}".takeIf { wakes.buttons > 0 },
                "Движение ${wakes.motion}".takeIf { wakes.motion > 0 },
            )
            val sep = if (LocalDensity.current.fontScale > 1.15f) "\n" else " · "
            Text(sources.joinToString(sep), color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Fact("Строк в файле", summary.rows.toString())
        if (summary.damaged > 0) Fact("Пропущено", summary.damaged.toString(), true)
    }
    if (summary.boot != null || summary.reset != null || summary.powerStarts != null) {
        Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Последний запуск в файле", color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
            if (summary.boot != null || summary.reset != null) {
                val label = when (summary.reset) {
                    0 -> when (summary.romCode) {
                        0x15, 0x16 -> "Сброс через USB"
                        0x17 -> "Сбой питания"
                        0x13 -> "Сбой тактового сигнала"
                        else -> "Причина неизвестна"
                    }
                    1 -> "Пуск чипа"
                    2 -> "Внешний сброс"
                    3 -> "Сброс программой"
                    4 -> "Сбой прошивки"
                    5, 6, 7 -> "Сторожевой таймер"
                    8 -> "Выход из сна"
                    9 -> "Просадка питания"
                    10 -> "Сброс SDIO"
                    else -> "Причина неизвестна"
                }
                Fact(label, summary.boot?.let { "№$it" } ?: "Без номера")
                summary.romCode?.let { Fact("Код чипа", String.format(Locale.ROOT,"0x%02X", it)) }
                summary.panel?.let {
                    Fact("Режим экрана", when (it) {
                        CardPanel.ACK_3E -> "Адрес 0x3E"
                        CardPanel.ACK_3F -> "Адрес 0x3F"
                        CardPanel.WRITE_ONLY -> "Без подтверждения"
                    })
                }
                if (summary.reset == 1) Text("Этот код не различает включение и резкую потерю питания.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            if (summary.powerStarts != null) {
                HorizontalDivider(color = Palette.Outline)
                Text("Счётчики за всё время", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                Fact("Пуски чипа", summary.powerStarts.toString())
                Fact("Сбои прошивки", summary.panics?.toString() ?: "—")
                Fact("Сторожевой таймер", summary.watchdogs?.toString() ?: "—")
                Fact("Просадки", summary.brownouts?.toString() ?: "Нет данных")
                summary.pairedCounters?.let { CompareBoots(it) }
            }
        }
    }
    summary.gaps?.let { gaps ->
        val numbers = if (gaps.lastStart == gaps.lastEnd) "№${gaps.lastStart}"
            else "№${gaps.lastStart}–${gaps.lastEnd}"
        Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Нумерация запусков", color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
            Fact("Нет в файле", gaps.missing.toString())
            Fact("Последний пропуск", numbers)
        }
    }
    DelayReport(summary)
    Text("Время местное. Показаны данные из файла на момент записи.",
        color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun CompareBoots(first: BootCounters) {
    val resolver = LocalContext.current.contentResolver
    var pending by rememberSaveable(first) { mutableStateOf<Uri?>(null) }
    var error by rememberSaveable(first) { mutableStateOf<String?>(null) }
    var change by rememberSaveable(first) { mutableStateOf<BootChange?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pending = uri
        change = null
        error = null
    }
    LaunchedEffect(pending) {
        val uri = pending ?: return@LaunchedEffect
        try {
            val newer = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                require(uri.scheme == "content")
                readCardInput(resolver, uri) { input -> BootCounters.read(input) { job.ensureActive() } }
            }
            if (newer == null) error = "Нет полных счётчиков запуска."
            else {
                change = first.until(newer)
                if (change == null) error = "Проверьте порядок файлов и прибор."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: CardLog.TooLarge) {
            error = "Выберите файл до 8 МБ."
        } catch (_: Exception) {
            error = "Нужен журнал с карты или POLIMER-reset.txt."
        }
        pending = null
    }
    HorizontalDivider(color = Palette.Outline)
    if (pending != null) {
        // Keep the first report available if a card reader stalls.
        ConsoleKey(Palette.Geo, { pending = null }, Modifier.fillMaxWidth().readingPanelSurface()) {
            CircularProgressIndicator(Modifier.size(17.dp), color = Palette.Geo, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Прервать", color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
        }
        return
    }
    val delta = change
    if (delta == null) {
        Text(error ?: "Нужен более свежий журнал или счётчики с того же прибора.",
            color = if (error == null) Palette.TextDim else Palette.Warn, style = MaterialTheme.typography.bodySmall)
    } else {
        Text("№${delta.before} → №${delta.after}", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
        fun increase(n: Long) = if (n == 0L) "0" else "+$n"
        Fact("Новых запусков", increase(delta.total))
        if (delta.total > 0 && delta.power == delta.total) {
            Text("Столько же прибавилось в «Пусках чипа». Учтены и ручные включения.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        } else if (delta.total > 0) {
            Fact("Пуски чипа", increase(delta.power))
            delta.crashes?.let { Fact("Сбои прошивки", increase(it), it > 0) }
            delta.watchdogs?.let { Fact("Сторожевой таймер", increase(it), it > 0) }
            delta.brownouts?.let { Fact("Просадки", increase(it), it > 0) }
            Text("Показаны счётчики, которые есть в обоих файлах.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
    ConsoleKey(Palette.Geo, {
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            change = null
            error = "Не удалось открыть выбор файлов."
        }
    }, Modifier.fillMaxWidth().readingPanelSurface()) {
        Text(if (delta == null) "Сравнить запуски" else "Сравнить ещё",
            color = Palette.Geo, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Fact(name: String, value: String, warn: Boolean = false) {
    val color = if (warn) Palette.Warn else Palette.Text
    if (LocalDensity.current.fontScale > 1.15f) {
        Column {
            Text(name, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            Text(value, color = color, style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f).padding(end = 8.dp), color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            Text(value, color = color, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DelayReport(summary: CardReport) {
    val last = summary.lastDelay ?: return
    val peak = summary.longestDelay
    Column(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Задержки > 2\u00a0с · ${summary.delayCount}", color = Palette.Geo,
            style = MaterialTheme.typography.labelMedium)
        DelayReading("Последняя", last)
        if (peak != null && peak.totalMs > last.totalMs) {
            HorizontalDivider(color = Palette.Outline)
            DelayReading("Самая долгая", peak)
        }
    }
}

private fun span(ms: Long): String {
    val seconds = ms / 1000
    return when {
        seconds >= 3600 -> "${seconds / 3600} ч ${seconds / 60 % 60} мин"
        seconds >= 60 -> "${seconds / 60} мин ${seconds % 60} с"
        seconds == 0L -> "$ms мс"
        ms % 1000 == 0L -> "$seconds с"
        else -> "$seconds," + (ms % 1000).toString().padStart(3, '0').trimEnd('0') + " с"
    }
}

@Composable
private fun DelayReading(title: String, delay: LoopDelay) {
    Fact(title, span(delay.totalMs))
    delay.utc?.let {
        val date = Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault())
        val stamp = date.format(DateTimeFormatter.ofPattern("dd.MM · HH:mm:ss", Locale.ROOT))
        Text(if (delay.trusted) stamp else "$stamp · часы не проверены",
            color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
    }
    val step = when (delay.stage) {
        "FRONT" -> "Управление"
        "SENSE" -> "Датчики и GPS"
        "TICK" -> "Обработка данных"
        "POINT" -> "Запись точки"
        "LOG" -> "Журнал"
        "LCD" -> "Экран"
        "CMD" -> "Команды"
        "SYNC" -> "Синхронизация"
        "CARD" -> "Обслуживание SD"
        "BLE" -> "Bluetooth"
        "USB" -> "Консоль USB"
        "IDLE" -> "Ожидание"
        else -> null
    }
    if (step != null && delay.stageMs != null) {
        val sep = if (LocalDensity.current.fontScale > 1.15f) "\n" else " · "
        Text("$step$sep${span(delay.stageMs)}", color = Palette.Geo, style = MaterialTheme.typography.bodyMedium)
    }
}
