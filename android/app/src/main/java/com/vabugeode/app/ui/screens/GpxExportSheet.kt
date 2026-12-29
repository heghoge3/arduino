package com.vabugeode.app.ui.screens

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.GpxOptions
import com.vabugeode.app.data.GpxSummary
import com.vabugeode.app.data.GpxTrack
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class GpxRequest(val preview: GpxSummary, val copy: GpxTrack)

internal suspend fun saveGpxDocument(context: Context, uri: Uri, copy: GpxTrack, preview: GpxSummary) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
    // Android can prefix a provider with a profile id. Never write into our own FileProvider.
    val provider = requireNotNull(uri.authority).substringAfterLast('@')
    require(provider.isNotBlank() && !provider.equals("${context.packageName}.files", ignoreCase = true))
    require(!preview.empty)
    withContext(Dispatchers.IO) {
        val expected = if (copy.options.marks) preview else preview.copy(marks = 0)
        require(!expected.empty)
        ensureActive()
        val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
        output.use {
            val written = copy.writeTo(it) { ensureActive() }
            check(written == expected)
        }
    }
}

@Composable
internal fun GpxExportSheet(
    track: List<TrackPoint>,
    visibleMarks: List<Mark>,
    revision: Long?,
    edits: Int?,
    interval: LongRange,
    current: () -> Boolean,
    revisionMatches: suspend () -> Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var marks by rememberSaveable { mutableStateOf(false) }
    var hide by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<GpxRequest?>(null) }
    var writing by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val preview by key(revision, edits, interval, hide) {
        produceState<GpxSummary?>(null) {
            value = withContext(Dispatchers.Default) {
                GpxTrack(track, visibleMarks, GpxOptions(marks = true, hideEnds = hide), interval).summary { ensureActive() }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val request = pending
        pending = null
        if (uri == null) return@rememberLauncherForActivityResult
        // Never substitute another hike or another set of marks on return from Files.
        if (request == null || request.preview !== preview || !current()) {
            message = "Данные изменились. Выберите файл ещё раз."
            return@rememberLauncherForActivityResult
        }
        writing = true
        scope.launch {
            try {
                // The list flow can be paused while the system picker is in front.
                if (!revisionMatches() || request.preview !== preview || !current()) {
                    message = "Данные изменились. Выберите файл ещё раз."
                    return@launch
                }
                saveGpxDocument(context, uri, request.copy, request.preview)
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Не удалось записать GPX. Проверьте место и попробуйте ещё раз."
            } finally {
                writing = false
            }
        }
    }

    val busy = pending != null || writing
    val count = preview
    val allowed = count != null && (count.points > 0 || marks && count.marks > 0)
    HikeConfirmationSheet(onDismiss = { if (!busy) onClose() }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Map, null, tint = Palette.Geo)
            Text("Файл GPX", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onClose, enabled = !busy) {
                Icon(Icons.Default.Close, "Закрыть экспорт")
            }
        }
        if (saved) {
            Text("Файл GPX сохранён", color = Palette.Good, style = MaterialTheme.typography.titleMedium)
            return@HikeConfirmationSheet
        }
        if (count == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Geo)
        } else {
            Column(Modifier.fillMaxWidth().recessedDisplay().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Точки GPS · ${count.points}", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
                Text("Участки · ${count.segments}", color = Palette.TextDim)
            }
        }
        Column(Modifier.fillMaxWidth()) {
            GpxOption("Метки · ${count?.marks ?: "…"}", marks,
                !busy && (marks || (count?.marks ?: 0) > 0)) { marks = it; message = null }
            GpxOption("Скрыть по 300\u00a0м", hide, !busy && (hide || (count?.points ?: 0) > 0)) {
                hide = it
                message = null
            }
        }
        val hint = when {
            count == null -> "Сверяем трек и метки."
            count.empty == true && hide -> "Вне скрытой зоны точек нет."
            count.empty == true -> "В походе нет точек GPS и меток с координатами."
            count.points == 0 && !marks -> "Можно сохранить только метки."
            count.points == 0 -> "Только метки с координатами."
            hide -> "Без времени и точек в радиусе 300\u00a0м от начала и конца трека."
            else -> "В файле будут координаты и время."
        }
        val detail = if (marks && (count?.marks ?: 0) > 0) hint + " Метки — с названиями." else hint
        Text(message ?: detail, color = if (message != null) Palette.Warn else Palette.TextDim,
            style = MaterialTheme.typography.bodyMedium)
        HikeActionButton(if (writing) "Сохраняем…" else "Сохранить GPX", Icons.Default.SaveAlt,
            Palette.Good, allowed && !busy, Modifier.fillMaxWidth()) {
            if (pending == null && !writing && count != null && preview === count) {
                if (!current()) {
                    message = "Данные изменились. Откройте экспорт заново."
                    return@HikeActionButton
                }
                message = null
                pending = GpxRequest(count, GpxTrack(track, visibleMarks, GpxOptions(marks, hide), interval))
                try {
                    picker.launch("POLIMER.gpx")
                } catch (_: Exception) {
                    pending = null
                    message = "Не удалось открыть выбор файла."
                }
            }
        }
    }
}

@Composable
private fun GpxOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
        .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = Palette.Good, uncheckedColor = Palette.Geo,
                checkmarkColor = Palette.Bg))
        Text(label, Modifier.weight(1f), color = if (enabled) Palette.Text else Palette.TextDim,
            style = MaterialTheme.typography.titleMedium)
    }
}
