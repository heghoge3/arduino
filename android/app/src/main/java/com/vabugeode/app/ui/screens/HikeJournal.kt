package com.vabugeode.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The same identity as the local hike, independent of title, list order and the active device. */
internal class HikeNote(context: Context, device: String, hike: Long) {
    constructor(context: Context, h: HikeSummary) : this(context, h.device, h.hike) { require(!h.demo) }
    private val prefs = context.getSharedPreferences("hike-notes", Context.MODE_PRIVATE)
    private val key = "$device/$hike"

    fun read() = prefs.getString(key, null).orEmpty()
    fun save(text: String) {
        check(change(read(), text))
    }
    fun change(expected: String, text: String?): Boolean {
        require(text == null || text.isNotBlank() && text.length <= LIMIT)
        val current = prefs.getString(key, null)
        if (current.orEmpty() != expected) return false
        return prefs.commitJournalValue(key, current, text)
    }

    // Cleanup after deletion of the entire hike is separate from the editor.
    fun remove() = prefs.edit().remove(key).apply()

    companion object { const val LIMIT = 4000 }
}

@Composable
internal fun JournalNoteButton(store: HikeNote, saved: String, modifier: Modifier, onChanged: (String) -> Unit) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.heightIn(min = 48.dp).quietClick("Открыть заметку") {
            editing = true
        }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.EditNote, null, tint = Palette.Geo, modifier = Modifier.size(22.dp))
        Text(
            saved, style = MaterialTheme.typography.bodyMedium, color = Palette.Text,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
    if (!editing) return
    val initial = rememberSaveable { saved }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial))
    }
    val draft = input.text
    var discard by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun close() {
        editing = false
        val latest = store.read()
        if (latest != saved) onChanged(latest)
    }
    fun update(value: String?) {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                val success = withContext(Dispatchers.IO) {
                    store.change(initial, value).also { changed ->
                        if (changed) com.vabugeode.app.backup.HikeBackups.schedule(context)
                    }
                }
                if (success) {
                    onChanged(value.orEmpty())
                    editing = false
                } else {
                    error = if (store.read() != initial) "Заметка изменилась. Скопируйте свой текст и откройте её снова."
                        else "Не удалось записать заметку. Проверьте свободное место."
                }
            } finally {
                saving = false
            }
        }
    }
    val cancel: () -> Unit = {
        if (!saving) {
            if (draft != initial && draft != store.read()) discard = true else close()
        }
    }
    if (discard || remove) {
        val back: () -> Unit = { remove = false; discard = false }
        AlertDialog(
            onDismissRequest = back,
            title = { Text(if (remove) "Удалить заметку?" else "Закрыть без сохранения?") },
            confirmButton = {
                TextButton(onClick = {
                    if (remove) {
                        remove = false
                        update(null)
                    } else close()
                }) { Text(if (remove) "Удалить" else "Не сохранять", color = Palette.Bad) }
            },
            dismissButton = { TextButton(onClick = back) { Text("Вернуться") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = cancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 480.dp).fillMaxWidth(),
        title = { Text("Полевая заметка") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                error?.let {
                    Text(it, color = Palette.BadText, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                OutlinedTextField(
                    value = input, readOnly = saving, onValueChange = {
                        if (it.text.length <= HikeNote.LIMIT) {
                            input = it
                            error = null
                        } else error = "Максимум ${HikeNote.LIMIT} символов"
                    },
                    maxLines = 9, modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                    placeholder = { Text("Что запомнилось в пути?") },
                )
                Text("На этом телефоне · ${draft.length}/${HikeNote.LIMIT}", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                TextButton(enabled = !saving, onClick = { remove = true }) { Text("Удалить заметку", color = Palette.BadText) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && draft.isNotBlank() && draft != initial,
                onClick = { update(draft) },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = cancel) { Text("Отмена") } },
    )
}
