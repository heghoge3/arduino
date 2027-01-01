package com.vabugeode.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.*

@Composable
internal fun PhotoPinLink(draft: (Double, Double) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(draft)
    val scope = rememberCoroutineScope()
    var waiting by rememberSaveable { mutableStateOf(false) }
    var reading by remember { mutableStateOf<Job?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (!waiting) return@rememberLauncherForActivityResult
        waiting = false
        if (uri == null) return@rememberLauncherForActivityResult
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val point = withContext(Dispatchers.IO) { context.contentResolver.photoPin(uri) }
                if (reading !== coroutineContext.job) return@launch
                if (point == null) issue = "В снимке нет координат"
                else current(point.first, point.second)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (reading === coroutineContext.job) issue = "Не удалось прочитать снимок"
            } finally {
                if (reading === coroutineContext.job) reading = null
            }
        }
        reading = task
        task.start()
    }
    val pending = reading
    if (pending != null) {
        GoalLink("Прервать чтение", Icons.Filled.Close) {
            // An old accessibility action must not cancel a replacement.
            if (reading === pending) {
                reading = null
                pending.cancel()
            }
        }
    } else GoalLink("Место съёмки", Icons.Filled.PhotoCamera) {
        if (scope.isActive && !waiting && reading == null) {
            issue = null
            waiting = true
            try {
                picker.launch(arrayOf("image/*"))
            } catch (_: RuntimeException) {
                waiting = false
                issue = "Не удалось открыть список файлов"
            }
        }
    }
    issue?.let {
        Text(it, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
    }
}
