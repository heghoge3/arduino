package com.vabugeode.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.backup.HikeBackups
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.Palette
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun BackupPanel(localArchive: Boolean = false, initiallyExpanded: Boolean = false) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var enabled by remember { mutableStateOf(HikeBackups.enabled(context)) }
    var file by rememberSaveable { mutableStateOf<File?>(null) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var deleted by rememberSaveable { mutableStateOf(false) }
    val busy by HikeBackups.busy.collectAsStateWithLifecycle()
    val copies by HikeBackups.copies.collectAsStateWithLifecycle()
    val message by HikeBackups.message.collectAsStateWithLifecycle()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) HikeBackups.export(context, it)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri = it }
    var pickerError by remember { mutableStateOf<String?>(null) }
    fun launchPicker(action: () -> Unit) {
        pickerError = null
        try {
            action()
        } catch (_: android.content.ActivityNotFoundException) {
            pickerError = "Не удалось открыть выбор файла. Проверьте системное приложение «Файлы»."
        } catch (_: SecurityException) {
            pickerError = "Android запретил доступ к выбору файла."
        }
    }
    fun close() { uri = null; file = null; deleted = false }
    if (file != null || uri != null) {
        AlertDialog(
            onDismissRequest = ::close,
            title = { Text("Восстановить походы?") },
            text = {
                Column {
                    Text("Добавим недостающие походы и дополним неполные копии на телефоне. Записи прибора не изменятся.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = deleted, onCheckedChange = { deleted = it })
                        Text("Вернуть и ранее удалённые походы")
                    }
                    Text("После переустановки телефон может не помнить удаления. Открывайте только свои файлы.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    HikeBackups.restore(context, file, uri, deleted)
                    close()
                }) { Text("Восстановить") }
            },
            dismissButton = { TextButton(onClick = ::close) { Text("Отмена") } },
        )
    }

    Panel {
        Disclosure("Резервные копии", expanded) { expanded = !expanded }
        if (expanded) {
            LaunchedEffect(Unit) { HikeBackups.refresh(context) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Автокопии на телефоне", Modifier.weight(1f), color = Palette.Text)
                Switch(checked = enabled, onCheckedChange = { enabled = it; HikeBackups.enable(context, it) })
            }
            Text("Три последние копии после синхронизации и правок дневника. При удалении приложения они исчезнут.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            val format = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm:ss").withZone(ZoneId.systemDefault()) }
            copies.forEach { copy ->
                val stamp = Instant.ofEpochMilli(copy.nameWithoutExtension.toLong())
                TextButton(onClick = { file = copy }, enabled = !busy) {
                    Text("Вернуть · ${format.format(stamp)}")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Файл содержит маршруты, метки, заметки, фото и достижения без шифрования. Храните его в надёжном месте.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy,
                onClick = { launchPicker { create.launch("Polymer-${System.currentTimeMillis()}.polymer") } }) { Text("Сохранить в файл") }
        }
        if (expanded || localArchive) {
            TextButton(modifier = Modifier.fillMaxWidth(), enabled = !busy,
                onClick = { launchPicker { open.launch(arrayOf("*/*")) } }) { Text("Восстановить из файла") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (pickerError != null || message.isNotBlank()) {
                Text(pickerError ?: message, color = if (pickerError != null) Palette.Warn else Palette.TextDim,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
