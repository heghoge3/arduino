package com.vabugeode.app.data

import com.vabugeode.app.model.TrackPoint

/**
 * Keep a single immutable session: an arriving fix must never move the slider.
 * Keep the unfiltered timeline too. Looking up a time in the filtered list would
 * silently bridge a pause, a bad fix or an interval covered only by steps.
 */
internal class TrackMarkPicker(track: List<TrackPoint>) {
    private val source = track.toList()
    private val ordered = (1 until source.size).all { source[it - 1].tsUtcMs <= source[it].tsUtcMs }
    val fixes: List<TrackPoint> = run {
        // A clock correction can put duplicates far apart. In that case the
        // slider still works in recording order but a clock search is unsafe.
        val collisions = if (ordered) null else source.groupingBy { it.tsUtcMs }.eachCount()
        source.filterIndexed { i, p ->
            p.validReplayFix() && if (collisions != null) collisions[p.tsUtcMs] == 1
            else source.getOrNull(i - 1)?.tsUtcMs != p.tsUtcMs && source.getOrNull(i + 1)?.tsUtcMs != p.tsUtcMs
        }
    }
    val canSeek = ordered && fixes.size > 1

    fun indexAt(timeMs: Long): Int? {
        if (!canSeek) return null
        val point = source.replayFix(timeMs, fixes.first().tsUtcMs, fixes.last().tsUtcMs) ?: return null
        return fixes.binarySearchBy(point.tsUtcMs) { it.tsUtcMs }.takeIf { it >= 0 }
    }
}
