package com.vabugeode.app.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.theme.Palette

/** The same identity as the local hike, independent of title, list order and the active device. */
internal class HikeNote(context: Context, device: String, hike: Long) {
    constructor(context: Context, h: HikeSummary) : this(context, h.device, h.hike) { require(!h.demo) }
    private val prefs = context.getSharedPreferences("hike-notes", Context.MODE_PRIVATE)
    private val key = "$device/$hike"

    fun read() = prefs.getString(key, null).orEmpty()
    fun save(text: String) {
        require(text.isNotBlank() && text.length <= LIMIT)
        prefs.edit().putString(key, text).apply()
    }
    fun remove() = prefs.edit().remove(key).apply()

    companion object { const val LIMIT = 4000 }
}

@Composable
internal fun JournalNoteButton(store: HikeNote, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var saved by remember(store) { mutableStateOf(store.read()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Открыть заметку") {
            editing = true
        }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.EditNote, null, tint = Palette.Geo, modifier = Modifier.size(22.dp))
        Text(
            saved.ifEmpty { "Добавить заметку" },
            style = MaterialTheme.typography.bodyMedium, color = if (saved.isEmpty()) Palette.Geo else Palette.Text,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
    if (!editing) return
    var draft by rememberSaveable { mutableStateOf(saved) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(false) }
    val cancel: () -> Unit = {
        if (draft != saved) discard = true else editing = false
    }
    if (discard || remove) {
        val back: () -> Unit = { remove = false; discard = false }
        AlertDialog(
            onDismissRequest = back,
            title = { Text(if (remove) "Удалить заметку?" else "Закрыть без сохранения?") },
            confirmButton = {
                TextButton(onClick = {
                    if (remove) {
                        store.remove()
                        com.vabugeode.app.backup.HikeBackups.schedule(context)
                        saved = ""
                    }
                    editing = false
                }) { Text(if (remove) "Удалить" else "Не сохранять", color = Palette.Bad) }
            },
            dismissButton = { TextButton(onClick = back) { Text("Вернуться") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Полевая заметка") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = draft, onValueChange = { if (it.length <= HikeNote.LIMIT) draft = it },
                    minLines = 4, maxLines = 9, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Что запомнилось в пути?") },
                    supportingText = { Text("На этом телефоне · ${draft.length}/${HikeNote.LIMIT}") },
                )
                if (saved.isNotEmpty()) {
                    TextButton(onClick = { remove = true }) { Text("Удалить заметку", color = Palette.BadText) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.isNotBlank() && draft != saved,
                onClick = {
                    store.save(draft)
                    com.vabugeode.app.backup.HikeBackups.schedule(context)
                    saved = draft
                    editing = false
                },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Отмена") } },
    )
}
