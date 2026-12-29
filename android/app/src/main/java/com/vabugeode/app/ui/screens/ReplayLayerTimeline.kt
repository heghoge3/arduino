package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.model.Mark

/** Geometry and pins do not necessarily change on every tick of the replay clock. */
internal data class ReplayChanges(val overflow: Boolean, val pins: Boolean, val marks: Boolean) {
    companion object {
        val ALL = ReplayChanges(true, true, true)
        val NONE = ReplayChanges(false, false, false)
    }
}

/** Built for one immutable archive, never shared between devices, styles or edits. */
internal class ReplayLayerTimeline(route: HikeReplay, marks: List<Mark>) {
    private val extras = route.gradientIndices.toHashSet().let { gradients ->
        route.lines.filterIndexed { index, _ -> index !in gradients }
    }
    private val pinTimes = buildList {
        route.startPoint?.let { add(it.tsMs) }
        route.endPoint?.let { add(it.tsMs) }
        for (stop in route.stops) if (stop.position != null) add(stop.startMs)
    }.toLongArray().apply { sort() }
    private val markTimes = LongArray(marks.size) { marks[it].tsUtcMs }.apply { sort() }

    // Pins appear at the exact recorded time, so moving in either direction
    // invalidates a source only for timestamps in (earlier, later].
    private fun LongArray.crosses(earlier: Long, later: Long): Boolean {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (this[mid] <= earlier) lo = mid + 1 else hi = mid
        }
        return lo < size && this[lo] <= later
    }

    fun changes(previous: Long?, current: Long): ReplayChanges {
        if (previous == null) return ReplayChanges.ALL
        if (previous == current) return ReplayChanges.NONE
        val earlier = minOf(previous, current)
        val later = maxOf(previous, current)
        val overflow = extras.any { earlier < it.points.last().tsMs && later > it.points.first().tsMs }
        return ReplayChanges(overflow, pinTimes.crosses(earlier, later), markTimes.crosses(earlier, later))
    }
}
