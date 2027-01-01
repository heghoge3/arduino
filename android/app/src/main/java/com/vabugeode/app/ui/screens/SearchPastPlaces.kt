package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val tripDate = DateTimeFormatter.ofPattern("dd.MM.yyyy")

@Composable
internal fun SearchPastPlaces(
    hikes: List<PreviousHike>?, current: HikeGoalKey, edits: Int, fix: GoalFix?,
    load: suspend (HikeGoalKey) -> List<Mark>, onMark: (Mark) -> Unit,
) {
    var query by rememberSaveable(current.device, current.hike) { mutableStateOf("") }
    var attempt by remember(current) { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        query, { query = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Метка или поход") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        trailingIcon = if (query.isBlank()) null else ({
            IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Очистить поиск", tint = Palette.Geo) }
        }),
    )
    val reliable = fix.placeOrigin()
    var origin by remember(current, reliable != null) { mutableStateOf<GoalFix?>(null) }
    if (reliable != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (nearest in listOf(false, true)) {
                val selected = (origin != null) == nearest
                val color = if (selected) Palette.Geo else Palette.TextDim
                ConsoleKey(Palette.Geo, {
                    focus.clearFocus()
                    origin = if (nearest) reliable else null
                }, Modifier.weight(1f).heightIn(min = 48.dp)
                    .readingPanelSurface(if (selected) Palette.Geo else Palette.Outline), selected = selected) {
                    Text(if (nearest) "Ближе" else "По дате", color = color, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        origin?.let { Text("Позиция GPS · " + Fmt.time(it.timeMs), color = Palette.TextDim,
            style = MaterialTheme.typography.bodySmall) }
    }

    // Drop old rows immediately when the archive changes. Typing and GPS updates
    // must not reopen the database for every hike.
    key(current, hikes, edits, attempt) {
        val places by produceState<PastPlaces?>(null) {
            if (hikes != null) value = loadPastPlaces(current, hikes, load)
        }
        val index = places
        if (index == null) Text("Загружаем метки…", color = Palette.TextDim)
        else SearchResults(index, query, origin, { attempt++ }, onMark)
    }
}

@Composable
private fun SearchResults(
    index: PastPlaces, query: String, origin: GoalFix?, retry: () -> Unit, onMark: (Mark) -> Unit,
) {
    if (index.incomplete) {
        Text("Часть походов недоступна", color = Palette.Warn)
        TextButton(retry) { Text("Попробовать снова") }
    }
    // Keep the search field still while a changed query runs off the UI thread.
    // The old rows must not remain clickable even for a frame.
    var lastHeight by remember { mutableIntStateOf(0) }
    key(query, origin) {
        val matches by produceState<List<PastMatch>?>(null) {
            value = withContext(Dispatchers.Default) { index.matches(query, origin) }
        }
        val rows = matches
        when {
            rows == null -> Spacer(Modifier.height(with(LocalDensity.current) { lastHeight.toDp() }))
            rows.isEmpty() -> Text(if (index.incomplete) "В доступных походах меток не найдено"
                else "Метки не найдены", Modifier.onSizeChanged { lastHeight = it.height }, color = Palette.TextDim)
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)
                .onSizeChanged { lastHeight = it.height }.readingPanelSurface()) {
                items(rows) { match ->
                    val (hike, mark) = match.place
                    val distance = match.metres?.let {
                        if (it < 1000) it.roundToInt().toString() + " м" else Fmt.num(it / 1000.0, 2) + " км"
                    }
                    val date = tripDate.format(Instant.ofEpochSecond(hike.hike).atZone(ZoneId.systemDefault()))
                    val subtitle = listOfNotNull(distance, hike.title, date).joinToString(" ·\u00a0")
                    PlaceRow(mark.text.ifBlank { mark.type.title }, subtitle, mark) { onMark(mark) }
                }
            }
        }
    }
}
