package com.vabugeode.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.readingPanelSurface
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.R
import com.vabugeode.app.log.LogText
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private fun levelColor(level: Int): Color = when (level) {
    0 -> Palette.Bad
    1 -> Palette.Warn
    2 -> Palette.Text
    else -> Palette.TextFaint
}

/** Сводка ошибок и предупреждений за сутки в диагностике. */
@Composable
fun LogEntryPanel(vm: AppViewModel, onOpen: () -> Unit) {
    val counts by vm.logProblems.collectAsStateWithLifecycle(initialValue = null)
    val errors = counts?.errors ?: 0
    val warns = counts?.warnings ?: 0
    Panel(accent = if (errors > 0) Palette.Bad else if (warns > 0) Palette.Warn else null, title = "Журнал событий") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (counts == null) "Подсчёт…" else "Ошибки $errors · предупреждения $warns",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (errors > 0) Palette.Bad else if (warns > 0) Palette.Warn else Palette.Text,
                )
                Text("За сутки · по сохранённым записям", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
            }
            TermButton("Открыть", Palette.Geo, onClick = onOpen)
        }
    }
}

/** Журнал гаджета и телефона: фильтры, отладочный режим, «поделиться» файлом */
@Composable
fun LogScreen(vm: AppViewModel, contentPadding: PaddingValues, onClose: () -> Unit) {
    val device by vm.link.selectedId.collectAsStateWithLifecycle()
    val debug by vm.debugLog.collectAsStateWithLifecycle()
    var source by rememberSaveable { mutableStateOf(0) }      // 0 всё, 1 гаджет, 2 телефон
    var problems by rememberSaveable { mutableStateOf(false) } // только ошибки и внимание
    var sharing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var card by remember { mutableStateOf<Uri?>(null) }
    var cardRead by rememberSaveable { mutableStateOf(0) }
    var pickerFailed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            card = uri
            cardRead++
        }
    }
    fun chooseCard() {
        pickerFailed = false
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            card = null
            cardRead = 0
            pickerFailed = true
        }
    }
    if (cardRead != 0) {
        // A picker may return the same URI for a different file. Each
        // explicit selection opens a new snapshot, rotation keeps it.
        key(cardRead) {
            CardReportScreen(card, contentPadding, ::chooseCard) {
                card = null
                cardRead = 0
            }
        }
        return
    }

    val filters = listOf("Все", "Прибор", "Телефон")
    val lines = key(device, source, problems) {
        val feed = remember { vm.logLines(device, source, problems) }
        val items by feed.collectAsStateWithLifecycle(initialValue = emptyList())
        items
    }
    var snapshot by remember(device, source, problems) { mutableStateOf<List<LogText.Line>?>(null) }
    var failure by remember { mutableStateOf(false) }

    fun share(visible: List<LogText.Line>?) {
        if (sharing) return
        snapshot = null
        failure = false
        sharing = true
        scope.launch {
            try {
                shareLog(context, vm.exportLogs(visible))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = true
            } finally {
                sharing = false
            }
        }
    }

    snapshot?.let { selected ->
        val close = { snapshot = null }
        Dialog(onDismissRequest = close) {
            Surface(shape = RoundedCornerShape(12.dp), color = Palette.Surface) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Поделиться", Modifier.weight(1f), color = Palette.Text,
                            style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = close) {
                            Icon(Icons.Default.Close, "Закрыть", tint = Palette.TextDim)
                        }
                    }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("В записях могут быть личные данные.", color = Palette.Warn,
                            style = MaterialTheme.typography.bodyMedium)
                        val mode = filters[source] + if (problems) " · Только проблемы" else ""
                        val limit = if (selected.size >= 3_000) "\nДо 3 000 от каждого источника." else ""
                        Text("$mode\nСтрок в ленте · ${selected.size}$limit",
                            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        HikeActionButton("Только лента", Icons.AutoMirrored.Filled.List, Palette.Geo,
                            selected.isNotEmpty(), Modifier.fillMaxWidth()) { share(selected) }
                        Text("Все записи со всех приборов и телефона, его модель, версии ПО и часовой пояс.",
                            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        HikeActionButton("Полный журнал", Icons.Default.Description, Palette.TextDim,
                            true, Modifier.fillMaxWidth()) { share(null) }
                        Text("Получателя выберете на следующем шаге.",
                            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    }
                }
            }
        }
    }
    val options by vm.repo.deviceOptions.collectAsStateWithLifecycle()
    val busy by vm.repo.settingBusy.collectAsStateWithLifecycle()
    val connected by vm.repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val differs = options?.debug?.let { it != debug } == true
    val scaled = LocalDensity.current.fontScale > 1.3f

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к диагностике", tint = Palette.TextDim)
            }
            Text("Журнал", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            IconToggleButton(checked = problems, onCheckedChange = { problems = it }) {
                Icon(Icons.Default.Warning, "Только проблемы", tint = if (problems) Palette.Warn else Palette.TextDim)
            }
            IconButton(onClick = { snapshot = lines }, enabled = !sharing) {
                if (sharing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Share, "Поделиться журналом", tint = Palette.Geo)
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline).padding(2.dp)) {
                    filters.forEachIndexed { index, text ->
                        val active = source == index
                        val weight = if (scaled) listOf(1f, 1.8f, 2f)[index] else 1f
                        ConsoleKey(Palette.Geo, { source = index }, Modifier.weight(weight), selected = active) {
                            Text(text, style = MaterialTheme.typography.labelMedium,
                                color = if (active) Palette.Geo else Palette.TextDim)
                        }
                    }
                }
                if (source == 1) {
                    Spacer(Modifier.height(8.dp))
                    ConsoleKey(Palette.Geo, ::chooseCard, Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline)) {
                        Text("Журнал с карты", Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = Palette.Geo,
                            style = MaterialTheme.typography.labelMedium)
                    }
                    if (pickerFailed) Text("Нет приложения для выбора файла.", color = Palette.Warn,
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (failure) Text("Не удалось подготовить файл или открыть меню отправки. Попробуйте ещё раз.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Bad)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Подробный журнал", style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                        val mode = when {
                            !connected -> "Прибор не подключён"
                            options == null -> "Режим прибора неизвестен"
                            busy && differs -> "Проверяем настройку…"
                            differs -> if (debug) "Только на телефоне" else "Только на приборе"
                            debug -> "В пути · 1 мин, стоянка · 5 мин"
                            else -> "Снимки прибора · 10 мин"
                        }
                        Text(mode, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    }
                    Switch(
                        checked = debug, onCheckedChange = vm::setDebugLog, enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = "Подробный журнал" },
                        colors = SwitchDefaults.colors(checkedTrackColor = Palette.Geo, checkedThumbColor = Palette.Bg),
                    )
                }
                if (differs && !busy) {
                    ConsoleKey(Palette.Geo, { vm.setDebugLog(debug) },
                        Modifier.fillMaxWidth().readingPanelSurface(Palette.Outline)) {
                        Text(if (debug) "Включить на приборе" else "Выключить на приборе",
                            style = MaterialTheme.typography.labelMedium, color = Palette.Geo)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
                Spacer(Modifier.height(8.dp))
                if (problems) Text("Только проблемы", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
            }
            if (lines.isEmpty()) item {
                Text(
                    if (problems) "Проблем не найдено" else "Нет записей по этому фильтру",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            items(lines, key = { it.key }) { l -> LogLineRow(l, scaled) }
        }
    }
}

@Composable
private fun LogLineRow(l: LogText.Line, scaled: Boolean) {
    val time = if (l.timeMs > 0) Fmt.timeSec(l.timeMs) + (if (l.timeOk) "" else "?") else "+${l.uptimeSec ?: 0}с"
    val tag = (if (l.gadget) "УСТР " else "ТЕЛ ") + l.tag
    val tint = if (l.gadget) Palette.Geo else Palette.Pressure
    val message = (if (l.level <= 1) "${LogText.levelChar(l.level)} " else "") + l.text
    if (scaled) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text("$time · $tag", style = MaterialTheme.typography.labelSmall, color = tint)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = levelColor(l.level))
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Column(Modifier.width(78.dp)) {
                Text(time, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
                Text(tag, style = MaterialTheme.typography.labelSmall, color = tint)
            }
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = levelColor(l.level),
                modifier = Modifier.weight(1f))
        }
    }
}

/** Журнал — файлом через «Поделиться» (Telegram, почта…): текст бывает длинным для обычной отправки */
private fun shareLog(context: Context, file: File) {
    val title = "Журнал «${context.getString(R.string.app_name)}»"
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}
