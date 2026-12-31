package com.vabugeode.app.ui.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette

private val curve = RoundedCornerShape(10.dp)
private val fire = Palette.Temp
private val labFilters = listOf("ALL" to "Все", "OPEN" to "Без оценки") +
    LabArea.entries.map { it.name to it.title } + listOf("KEEP" to "Оставить", "DROP" to "Убрать")

private fun LabState.matches(f: LabFeature): Boolean = when (filter) {
    "ALL" -> true
    "OPEN" -> f !in kept && f !in dropped
    "KEEP" -> f in kept
    "DROP" -> f in dropped
    else -> f.area.name == filter
}

@Composable
internal fun LabChip(label: String, on: Boolean, color: Color = Palette.Geo, action: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(7.dp))
        .semantics { selected = on }.clickable(onClick = action).padding(vertical = 5.dp),
        contentAlignment = Alignment.Center) {
        Text(label, Modifier.background(if (on) color.copy(alpha = .14f) else Palette.SurfaceHigh, RoundedCornerShape(7.dp))
            .border(1.dp, if (on) color.copy(alpha = .55f) else Palette.Outline, RoundedCornerShape(7.dp))
            .padding(11.dp, 8.dp), color = if (on) color else Palette.TextDim, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun LabRow(state: LabState, f: LabFeature) {
    val on = f in state.enabled
    val verdict = when(f) { in state.kept -> "Оставить"; in state.dropped -> "Убрать"; else -> null }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(curve)
        .background(if (on) Palette.SurfaceHigh else Palette.Surface)
        .border(1.dp, if (on) Palette.Outline else Palette.SurfaceHigh, curve),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).testTag("try-${f.name}").clickable(
            role = Role.Button, onClickLabel = "Открыть на экране") { state.tryIt(f) }.padding(13.dp, 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.Geo)
            }
            Spacer(Modifier.height(4.dp))
            Text(f.hint, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium, lineHeight = 17.sp)
            if (verdict != null) Text(verdict, Modifier.padding(top = 5.dp), color = if (f in state.kept) Palette.Good else Palette.BadText,
                style = MaterialTheme.typography.labelMedium)
        }
        Switch(on, { state.toggle(f) }, Modifier.padding(end = 9.dp).semantics { contentDescription = "Включить · " + f.title },
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Geo, checkedThumbColor = Palette.Surface,
                uncheckedTrackColor = Palette.Surface, uncheckedBorderColor = Palette.TextFaint, uncheckedThumbColor = Palette.TextFaint))
    }
}

@Composable
internal fun LabCatalog(state: LabState, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val all = LabFeature.entries
    val handled = state.kept.size + state.dropped.size
    val visible = all.filter { state.matches(it) }
    val next = visible.firstOrNull { it !in state.kept && it !in state.dropped } ?: visible.firstOrNull()
    val filters = rememberScrollState()
    fun close() { if (state.overview) state.overview = false else state.dismissCatalog() }
    BackHandler { close() }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(state.filter, state.overview) {
        val i = visible.indexOfFirst { it == state.lastTried }
        if (state.overview || i <= 0) list.scrollToItem(0)
        else {
            val sections = visible.take(i+1).map { it.area }.distinct().size
            list.scrollToItem(i + sections)
        }
    }
    Column(Modifier.fillMaxSize().background(Palette.Bg).safeDrawingPadding().testTag("lab-catalog")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ close() }) { Icon(Icons.Filled.Close, "Закрыть лабораторию", tint = Palette.Text) }
            Text(if (state.overview) "Мой выбор" else "Лаборатория", Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, color = Palette.Text)
            Text("$handled/${all.size}", color = fire, style = MaterialTheme.typography.labelLarge)
            IconButton(onSettings) { Icon(Icons.Filled.Settings, "Настройки", tint = Palette.TextDim) }
        }
        Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp)) {
            val w = size.width / all.size
            all.forEachIndexed { index, f ->
                val color = when (f) { in state.kept -> Palette.Good; in state.dropped -> Palette.Bad; else -> Palette.Outline }
                drawLine(color, Offset(index*w, center.y), Offset((index+1)*w - 2.dp.toPx(), center.y), size.height)
            }
        }
        if (!state.overview) {
            Row(Modifier.horizontalScroll(filters).padding(start = 16.dp, end = 16.dp, top = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                labFilters.forEach { (key,title) -> LabChip(title, state.filter == key, fire) { state.filter = key } }
            }
        }
        LazyColumn(Modifier.weight(1f).testTag("catalog-list"), state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            if (state.overview) {
                item {
                    Text("Оценки сохраняются отдельно от переключателей. В отчёте только названия и твои решения.",
                        Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                ClipData.newPlainText("ПОЛИМЕР · выбор", state.summary()))
                            Toast.makeText(ctx, "Выбор скопирован", Toast.LENGTH_SHORT).show()
                        }, Modifier.weight(1f), shape = curve) { Text("Копировать") }
                        Button({
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, state.summary())
                            try { ctx.startActivity(Intent.createChooser(send, "Мой выбор")) }
                            catch (_: android.content.ActivityNotFoundException) {
                                Toast.makeText(ctx, "Скопируй список вручную", Toast.LENGTH_SHORT).show()
                            }
                        }, Modifier.weight(1f), shape = curve) { Text("Поделиться") }
                    }
                }
                listOf("Оставить" to state.kept, "Убрать" to state.dropped,
                    "Без оценки" to (all.toSet() - state.kept - state.dropped)).forEach { (title, group) ->
                    item { LabSection("$title · ${group.size}") }
                    items(all.filter { it in group }, key = { "vote-" + it.name }) { f ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.title, Modifier.weight(1f).clickable { state.tryIt(f) }.padding(vertical = 12.dp),
                                color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                            VoteIcon(Icons.Filled.Check, "Оставить · " + f.title, f in state.kept, Palette.Good) {
                                state.vote(f, if (f in state.kept) null else Verdict.KEEP)
                            }
                            VoteIcon(Icons.Filled.Close, "Убрать · " + f.title, f in state.dropped, Palette.Bad) {
                                state.vote(f, if (f in state.dropped) null else Verdict.DROP)
                            }
                        }
                    }
                }
            } else {
                item {
                    Text("Демопоходы · без подключения к прибору", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
                    Text("Нажми на название, чтобы попробовать. Переключатель меняет вид без оценки.",
                        Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LabChip("Включить всё", state.enabled.size == all.size) { state.enableOnly(all.toSet()) }
                        LabChip("Исходный вид", state.enabled.isEmpty()) { state.enableOnly(emptySet()) }
                        LabChip("Подборка", state.enabled == labDefaults) { state.enableOnly(labDefaults) }
                    }
                }
                if (visible.isEmpty()) item {
                    Text(if (state.filter == "OPEN") "Все идеи оценены." else "Здесь появятся твои оценки.",
                        Modifier.padding(top = 24.dp), color = Palette.TextDim)
                }
                visible.groupBy { it.area }.forEach { (area, rows) ->
                    item { LabSection("${area.title} · ${rows.size}") }
                    items(rows, key = { it.name }) { f -> LabRow(state,f) }
                }
            }
        }
        HorizontalDivider(color = Palette.Outline)
        Row(Modifier.padding(12.dp, 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ state.overview = !state.overview }, Modifier.weight(1f).heightIn(min = 48.dp), shape = curve,
                contentPadding = PaddingValues(6.dp)) {
                Text(if (state.overview) "К идеям" else "Мой выбор")
            }
            Button({
                if (state.overview) { state.enableOnly(state.kept); state.closePreview(); state.overview = false; state.dismissCatalog() }
                else if (next != null) state.tryIt(next) else state.overview = true
            }, Modifier.weight(1.25f).heightIn(min = 48.dp), shape = curve, contentPadding = PaddingValues(6.dp),
                enabled = !state.overview || state.kept.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = fire, contentColor = Palette.Bg)
            ) { Text(if (state.overview) "Только мои" else if (next == null) "К оценкам" else "Попробовать") }
        }
    }
}

@Composable private fun LabSection(title: String) {
    Text(title.uppercase(), Modifier.padding(top = 16.dp, bottom = 5.dp), color = Palette.Geo,
        style = MaterialTheme.typography.labelLarge, letterSpacing = 1.sp)
}

@Composable private fun VoteIcon(icon: ImageVector, label: String, checked: Boolean, color: Color, action: () -> Unit) {
    IconButton(action, Modifier.semantics { selected = checked }) {
        Icon(icon, label, tint = if (checked) color else Palette.TextFaint)
    }
}

@Composable
internal fun GuideBar(s: LabState, withNav: Boolean = false) {
    val f = s.request?.feature ?: return
    var more by remember(f) { mutableStateOf(false) }
    val all = LabFeature.entries
    val index = all.indexOf(f)
    val color = if (f in s.enabled) Palette.Geo else Palette.TextFaint
    fun move(dir: Int, unvoted: Boolean) {
        val matches = all.filter { s.matches(it) }
        val candidates = if (dir == 1) matches.filter { it.ordinal > index } + matches.filter { it.ordinal < index }
            else matches.reversed().filter { it.ordinal < index } + matches.reversed().filter { it.ordinal > index }
        val next = candidates.firstOrNull { !unvoted || it !in s.kept && it !in s.dropped }
        if (next != null) s.tryIt(next)
        else { s.closePreview(); s.catalog = true; s.overview = unvoted }
    }
    Column(Modifier.fillMaxWidth().background(Palette.SurfaceHigh).then(if (withNav) Modifier else Modifier.navigationBarsPadding()).testTag("lab-guide")) {
        HorizontalDivider(color = Palette.Outline)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ s.closePreview(); s.catalog = true }) { Icon(Icons.Filled.Science, "К списку идей", tint = fire) }
            Column(Modifier.weight(1f).clickable { more = !more }.padding(vertical = 6.dp)) {
                Text("${index + 1} · ${f.title}", style = MaterialTheme.typography.labelLarge, color = color)
                if (more) Text(f.hint, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            }
            IconButton({ s.toggle(f) }) { Icon(if (f in s.enabled) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                if (f in s.enabled) "Скрыть изменение" else "Показать изменение", tint = color) }
            IconButton({ s.closePreview() }) { Icon(Icons.Filled.Close, "Закрыть просмотр", tint = Palette.TextDim) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton({ move(-1,false) }) { Icon(Icons.Filled.ChevronLeft, "Предыдущая идея", tint = Palette.TextDim) }
            listOf(Verdict.DROP, Verdict.KEEP).forEach { vote ->
                val positive = vote == Verdict.KEEP
                val ink = if (positive) Palette.Good else Palette.BadText
                TextButton({ s.vote(f, vote); move(1,true) }, Modifier.weight(1f).heightIn(min = 44.dp),
                    shape = curve, contentPadding = PaddingValues(3.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = ink.copy(alpha = .1f), contentColor = ink)) {
                    Text(if (positive) "Оставить" else "Убрать", style = MaterialTheme.typography.labelLarge)
                }
            }
            IconButton({ move(1,false) }) { Icon(Icons.Filled.ChevronRight, "Следующая идея", tint = Palette.TextDim) }
        }
    }
}
