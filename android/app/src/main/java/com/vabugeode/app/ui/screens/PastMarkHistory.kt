package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable
internal fun PastMarkHistory(
    vm: AppViewModel, current: HikeGoalKey, selected: Long?, choose: (Long?) -> Unit,
    search: Boolean, fix: GoalFix?, onMark: (Mark) -> Unit,
) {
    var retry by remember(current) { mutableIntStateOf(0) }
    key(current, retry) {
        val sources = remember(vm) {
            vm.pastMarkSources(current).map { Result.success(it) }.catch { emit(Result.failure(it)) }
        }
        val response by sources.collectAsStateWithLifecycle(initialValue = null)
        if (response?.isFailure == true) {
            Text("Не удалось открыть список походов.", color = Palette.TextDim)
            TextButton(onClick = { retry++ }) { Text("Попробовать снова") }
        } else {
            val edits = vm.hikeGoals.markEdits.collectAsStateWithLifecycle().value
            val select: (Mark) -> Unit = { mark ->
                if (edits == vm.hikeGoals.markEdits.value) onMark(mark)
            }
            val sourcesNow = response?.getOrNull()
            if (search) SearchPastPlaces(sourcesNow, current, edits, fix, vm::pastMarks, select)
            else PreviousPlaces(sourcesNow, current, selected, choose, edits, vm::pastMarks, select)
        }
    }
}

@Composable
internal fun PreviousPlaces(
    hikes: List<PreviousHike>?, current: HikeGoalKey, selected: Long?, choose: (Long?) -> Unit,
    edits: Int, load: suspend (HikeGoalKey) -> List<Mark>, onMark: (Mark) -> Unit,
) {
    val scroll = rememberLazyListState()
    if (hikes == null) {
        Text("Загружаем походы…", color = Palette.TextDim)
        return
    }
    val past = hikes
    val panel = Modifier.fillMaxWidth().heightIn(max = 320.dp).readingPanelSurface()
    if (selected == null) {
        if (past.isEmpty()) Text("В прошлых походах пока нет меток.", color = Palette.TextDim)
        else LazyColumn(panel, state = scroll) {
            items(past, key = { it.hike }) { hike ->
                PlaceRow(hike.title, Fmt.dateTime(hike.hike * 1000L), null) { choose(hike.hike) }
            }
        }
        return
    }
    val source = past.firstOrNull { it.hike == selected }
    if (source == null) {
        Text("Поход больше недоступен.", color = Palette.TextDim)
        return
    }
    val archive = HikeGoalKey(current.device, source.hike)
    var attempt by remember(archive) { mutableIntStateOf(0) }
    // Never leave an old row clickable while switching hikes or after a deletion.
    key(archive, source.contentRevision, edits, attempt) {
        val result by produceState<Result<List<Mark>>?>(null) {
            value = try {
                Result.success(load(archive))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
        val places = result?.getOrNull()
        when {
            result == null -> Text("Загружаем метки…", color = Palette.TextDim)
            places == null -> {
                Text("Не удалось открыть метки.", color = Palette.TextDim)
                TextButton(onClick = { attempt++ }) { Text("Попробовать снова") }
            }
            places.isEmpty() -> Text("В этом походе нет меток с координатами.", color = Palette.TextDim)
            else -> LazyColumn(panel) {
                items(places) { mark ->
                    PlaceRow(mark.text.ifBlank { mark.type.title }, Fmt.coord(mark.lat!!, mark.lon!!), mark) {
                        onMark(mark)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaceRow(title: String, subtitle: String, mark: Mark?, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().quietClick(onClick = click).heightIn(min = 60.dp)
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mark == null) Icon(Icons.Filled.Hiking, null, Modifier.size(22.dp), tint = Palette.Geo)
        else {
            val symbol = mark.pinIcon()
            Image(remember(symbol) { symbol.bitmap().asImageBitmap() }, null, Modifier.size(20.dp, 26.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Palette.Text)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.Geo)
    }
    HorizontalDivider(color = Palette.Outline)
}
