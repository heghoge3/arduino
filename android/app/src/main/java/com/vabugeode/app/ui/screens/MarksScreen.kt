package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.theme.Palette

/** Метки текущего похода в панели карты. */
@Composable
fun MarksPanel(
    vm: AppViewModel,
    marks: List<Mark>,
    start: Long?,
    onAdded: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var textDialog by remember { mutableStateOf(false) }

    Column(modifier.background(Palette.Bg)) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Метки похода | ${marks.size}", Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть метки", tint = Palette.TextDim) }
        }
        // Быстрые метки — одной строкой, листаются вбок
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(MarkType.ENTER, MarkType.FOUND, MarkType.GUARD, MarkType.INTERESTING, MarkType.SYNC).forEach { t ->
                TermButton("${t.emoji} ${t.title}", markColor(t)) {
                    if (t == MarkType.SYNC) vm.repo.clap() else vm.repo.addMark(t)
                    onAdded("${t.emoji} ${t.title} — метка поставлена")
                }
            }
            TermButton("✏️ Свой текст", Palette.Text) { textDialog = true }
        }
        if (marks.isEmpty()) {
            Text(
                "Пока нет меток",
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextDim,
            )
        } else {
            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
            ) {
                items(marks.asReversed(), key = { it.id }) { mark -> MarkLine(mark, start, compact = true) }
            }
        }
    }

    if (textDialog) {
        MarkTextDialog(onDismiss = { textDialog = false }) { text ->
            vm.repo.addMark(MarkType.TEXT, text)
            textDialog = false
            onAdded("✏️ Метка отправлена")
        }
    }
}

@Composable
internal fun MarkTextDialog(onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val label = text.trim()
    val remaining = remember(label) { Codec.markTextBytes(label)?.let { Proto.MAX_TEXT - it } }
    val valid = remaining != null && remaining >= 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Метка с текстом") },
        text = {
            OutlinedTextField(
                text, { text = it }, placeholder = { Text("Что здесь?") }, singleLine = true,
                isError = !valid,
                supportingText = {
                    Text(when {
                        remaining == null -> "Исправьте некорректный символ"
                        remaining < 0 -> "Превышен лимит · ${Proto.MAX_TEXT - remaining}/${Proto.MAX_TEXT} байт"
                        else -> "Осталось $remaining из ${Proto.MAX_TEXT} байт"
                    })
                },
            )
        },
        confirmButton = {
            TextButton(enabled = valid && label.isNotEmpty(), onClick = { onSubmit(label) }) { Text("Поставить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Строка метки как в логе: «14:23:05  +01:23:05  НАШЛИ  текст» */
@Composable
fun MarkLine(m: Mark, start: Long?, compact: Boolean = false) {
    val color = markColor(m.type)
    Column {
        Row(Modifier.padding(vertical = if (compact) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(if (compact) 44.dp else 76.dp)) {
                Text(
                    if (compact) Fmt.time(m.tsUtcMs) else Fmt.timeSec(m.tsUtcMs),
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
                    color = if (compact) Palette.TextDim else Palette.Text,
                )
                if (!compact && start != null) {
                    Text("+" + Fmt.clock(m.tsUtcMs - start), style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(m.type.emoji)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(m.type.title.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
                if (m.text.isNotBlank()) {
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
    }
}
