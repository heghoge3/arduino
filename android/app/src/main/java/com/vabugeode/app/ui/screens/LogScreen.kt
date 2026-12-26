package com.vabugeode.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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

    val filters = listOf("Всё", "Устройство", "Телефон")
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
        AlertDialog(
            onDismissRequest = { snapshot = null },
            title = { Text("Какие записи передать?") },
            text = {
                Column {
                    val mode = filters[source] + if (problems) " · Только проблемы" else ""
                    Text("Лента «$mode» содержит ${selected.size} строк. В ней до 3000 записей от каждого выбранного источника.")
                    Spacer(Modifier.height(8.dp))
                    Text("Полный журнал включает все сохранённые строки телефона и всех приборов, модель телефона, версии ПО и часовой пояс.")
                    Spacer(Modifier.height(8.dp))
                    Text("Записи могут содержать личные данные. Получателя вы выберете в следующем окне.")
                }
            },
            confirmButton = { TextButton(onClick = { share(selected) }, enabled = selected.isNotEmpty()) { Text("Только лента") } },
            dismissButton = {
                TextButton(onClick = { snapshot = null }) { Text("Отмена") }
                TextButton(onClick = { share(null) }) { Text("Полный журнал") }
            },
        )
    }
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TermButton("← Диагностика", Palette.TextDim, onClick = onClose)
                Spacer(Modifier.weight(1f))
                TermButton(if (sharing) "Готовим…" else "↗ Поделиться", Palette.Geo) {
                    if (!sharing) snapshot = lines
                }
            }
            if (failure) Text("Не удалось подготовить файл или открыть меню отправки. Попробуйте ещё раз.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Bad)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEachIndexed { i, t ->
                    TermButton(t, Palette.Geo, selected = source == i) { source = i }
                }
                TermButton("Только проблемы", Palette.Warn, selected = problems) { problems = !problems }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Подробный журнал (отладка)", style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                    Text(
                        "Устройство пишет снимок состояния раз в минуту вместо 10 и все команды. На батарею почти не влияет.",
                        style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint,
                    )
                }
                Switch(
                    checked = debug, onCheckedChange = vm::setDebugLog,
                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.Geo, checkedThumbColor = Palette.Bg),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
        if (lines.isEmpty()) {
            Text(
                "Пусто. Журнал устройства приходит при каждом подключении.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, modifier = Modifier.padding(16.dp),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        ) {
            items(lines, key = { it.key }) { l -> LogLineRow(l) }
        }
    }
}

@Composable
private fun LogLineRow(l: LogText.Line) {
    val color = levelColor(l.level)
    Row(Modifier.padding(vertical = 3.dp)) {
        Column(Modifier.width(78.dp)) {
            Text(
                if (l.timeMs > 0) Fmt.timeSec(l.timeMs) + (if (l.timeOk) "" else "?") else "+${l.uptimeSec ?: 0}с",
                style = MaterialTheme.typography.labelSmall, color = Palette.TextDim,
            )
            Text(
                (if (l.gadget) "УСТР " else "ТЕЛ ") + l.tag,
                style = MaterialTheme.typography.labelSmall,
                color = if (l.gadget) Palette.Geo else Palette.Pressure,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            (if (l.level <= 1) "${LogText.levelChar(l.level)} " else "") + l.text,
            style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f),
        )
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
