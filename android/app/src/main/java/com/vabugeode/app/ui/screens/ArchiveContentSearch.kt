package com.vabugeode.app.ui.screens

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.loadMarks
import com.vabugeode.app.store.StoreDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class ArchiveTextKey(val device: String, val hike: Long, val revision: Long, val marks: Int)
private fun HikeSummary.textKey() = ArchiveTextKey(device, hike, contentRevision, marks)

internal class ArchiveMatches(
    private val sources: Map<ArchiveTextKey, String> = emptyMap(),
    val incomplete: Boolean = false,
) {
    fun source(hike: HikeSummary) = if (sources.isEmpty()) null else sources[hike.textKey()]
}

/** Only keep a short reason for each hit. Never echo a private note in the list or log it on error. */
internal suspend fun searchArchiveContent(
    rows: List<HikeSummary>,
    query: String,
    note: (HikeSummary) -> String,
    labels: suspend (HikeSummary) -> List<String>,
): ArchiveMatches {
    val term = query.archiveText()
    if (term.isEmpty()) return ArchiveMatches()
    val matches = mutableMapOf<ArchiveTextKey, String>()
    var incomplete = false
    suspend fun containsText(block: suspend () -> Boolean) = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        incomplete = true
        false
    }

    for (row in rows) {
        currentCoroutineContext().ensureActive()
        val inNote = !row.demo && containsText { term in note(row).archiveText() }
        val inMark = row.marks > 0 && containsText { labels(row).any { term in it.archiveText() } }
        matches[row.textKey()] = when {
            inNote && inMark -> "В заметке и метке"
            inNote -> "В заметке"
            inMark -> "В метке"
            else -> continue
        }
    }
    return ArchiveMatches(matches, incomplete)
}

/** Null during lookup. The transient label cache is discarded when closing search or opening a hike. */
@Composable
internal fun archiveMatches(rows: List<HikeSummary>, query: String): ArchiveMatches? {
    if (query.isBlank()) return remember { ArchiveMatches() }
    val context = LocalContext.current.applicationContext
    val cache = remember(context) {
        object : LruCache<ArchiveTextKey, List<String>>(512 * 1024) {
            override fun sizeOf(key: ArchiveTextKey, value: List<String>) = 1 + value.sumOf { it.length + 16 }
        }
    }
    var hits by remember(query, rows, context) { mutableStateOf<ArchiveMatches?>(null) }
    LaunchedEffect(query, rows, context) {
        delay(150)
        hits = withContext(Dispatchers.IO) {
            searchArchiveContent(rows, query, note = { HikeNote(context, it).read() }) { row ->
                val id = row.textKey()
                cache.get(id) ?: StoreDb.get(context).dao().loadMarks(row.device, row.hike)
                    .flatMap { listOf(it.type.title, it.text) }
                    .also { cache.put(id, it) }
            }
        }
    }
    return hits
}
