package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.store.PastPinSource

internal fun reusableMarks(recorded: List<Mark>, planned: List<Mark>, hidden: Set<String>): List<Mark> =
    recorded.filter { it.canNavigate && it.recordKey !in hidden } + planned.filter { it.canNavigate }

internal data class PreviousHike(val hike: Long, val title: String, val contentRevision: Long)

internal fun previousHikes(
    rows: List<PastPinSource>, current: HikeGoalKey, hasPins: (HikeGoalKey) -> Boolean,
    number: (String, Long) -> Int?,
): List<PreviousHike> = rows.mapNotNull { row ->
    if (row.hike <= 0L || row.hike >= current.hike || row.hike > Long.MAX_VALUE / 1000L) return@mapNotNull null
    if (!row.recorded && !hasPins(HikeGoalKey(current.device, row.hike))) return@mapNotNull null
    // Older archives can predate HikeState. A malformed state is not a legacy archive.
    if (row.state != null) {
        val state = runCatching { Codec.decodeMsg(row.state) as? HikeStateMsg }.getOrNull()
        if (state?.phase != HikeStateMsg.ENDED || state.hike != row.hike) return@mapNotNull null
    }
    val title = row.name?.takeIf { it.isNotBlank() } ?: number(current.device, row.hike)?.let { "Поход $it" } ?: "Поход"
    PreviousHike(row.hike, title, row.revision)
}
